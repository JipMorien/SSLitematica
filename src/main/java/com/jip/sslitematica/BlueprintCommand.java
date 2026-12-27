package com.jip.sslitematica;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Rotation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** The commands players use. Every player has at most one blueprint, and only they see it. */
public final class BlueprintCommand {
    private static final String NAME = "blueprint";
    private static final String EXTENSION = ".litematic";
    private static final Path FOLDER = FabricLoader.getInstance().getConfigDir().resolve("sslitematica/schematics");
    /** Ticks between comparing the world with the blueprint: 10 is twice a second. */
    private static final int UPDATE_INTERVAL = 10;

    private static final SimpleCommandExceptionType NOTHING_LOADED = new SimpleCommandExceptionType(
            Component.literal("Load a file first with /" + NAME + " load"));
    private static final SimpleCommandExceptionType NOT_PLACED = new SimpleCommandExceptionType(
            Component.literal("Place it first with /" + NAME + " place"));

    private static final Map<UUID, Blueprint> BLUEPRINTS = new HashMap<>();
    /** Players who want to see the edges of the whole build. */
    private static final Set<UUID> OUTLINES = new HashSet<>();

    private BlueprintCommand() {
    }

    /** The player's blueprint, or null if they haven't loaded one. */
    static Blueprint get(ServerPlayer player) {
        return BLUEPRINTS.get(player.getUUID());
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                Commands.literal(NAME)
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("load")
                                .then(Commands.argument("file", StringArgumentType.greedyString())
                                        .suggests((context, builder) -> suggestFiles(builder))
                                        .executes(BlueprintCommand::load)))
                        .then(Commands.literal("place").executes(BlueprintCommand::place))
                        .then(Commands.literal("stick").executes(BlueprintCommand::giveStick))
                        .then(moveCommand())
                        .then(Commands.literal("rotate")
                                .executes(context -> change(context,
                                        placement -> placement.rotate(Rotation.CLOCKWISE_90))))
                        .then(Commands.literal("layer")
                                .then(Commands.argument("number", IntegerArgumentType.integer(0))
                                        .executes(context -> change(context, placement -> placement.setLayer(
                                                IntegerArgumentType.getInteger(context, "number"))))))
                        .then(Commands.literal("outline").executes(BlueprintCommand::toggleOutline))
                        .then(Commands.literal("materials")
                                .executes(BlueprintCommand::openMaterials)
                                .then(Commands.literal("chat").executes(BlueprintCommand::listMaterials)))
                        .then(Commands.literal("clear").executes(BlueprintCommand::clear))));

        PlacementStick.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> createFolder());
        ServerTickEvents.END_SERVER_TICK.register(BlueprintCommand::updateAll);
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
            remove(listener.player);
            PlacementStick.forget(listener.player);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            BLUEPRINTS.clear();
            OUTLINES.clear();
        });
    }

    /** "move 3" goes the way the player faces, "move 3 up" goes in a fixed direction. */
    private static LiteralArgumentBuilder<CommandSourceStack> moveCommand() {
        var blocks = Commands.argument("blocks", IntegerArgumentType.integer(-1000, 1000))
                .executes(context -> move(context, context.getSource().getPlayerOrException().getDirection()));
        for (Direction direction : Direction.values()) {
            blocks.then(Commands.literal(direction.getSerializedName()).executes(context -> move(context, direction)));
        }
        return Commands.literal("move").then(blocks);
    }

    private static int load(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        UUID playerId = context.getSource().getPlayerOrException().getUUID();
        MinecraftServer server = context.getSource().getServer();
        String file = StringArgumentType.getString(context, "file");
        // Big files take a while to read, so do that beside the game and come back when it's done.
        Util.ioPool().execute(() -> {
            try {
                Schematic schematic = LitematicReader.read(FOLDER, file);
                server.execute(() -> finishLoading(context, playerId, schematic));
            } catch (IOException e) {
                server.execute(() -> context.getSource().sendFailure(Component.literal(e.getMessage())));
            } catch (RuntimeException e) {
                SSLitematica.LOGGER.error("Could not load {}", file, e);
                server.execute(() -> context.getSource().sendFailure(
                        Component.literal("Something went wrong while loading this file. See the server log.")));
            }
        });
        return 1;
    }

    private static void finishLoading(CommandContext<CommandSourceStack> context, UUID playerId, Schematic schematic) {
        ServerPlayer player = context.getSource().getServer().getPlayerList().getPlayer(playerId);
        if (player == null) return; // Left while the file was loading.
        remove(player);
        BLUEPRINTS.put(playerId, new Blueprint(schematic, OUTLINES.contains(playerId)));
        reply(context, "Loaded " + schematic.name() + " (" + schematic.size().toShortString() + ", "
                + schematic.blocks().size() + " blocks). Use /" + NAME + " stick to place it by looking, or /" + NAME + " place to put it where you stand");
    }

    /** Puts the lowest corner where the player stands. Placing again moves it, but keeps the rotation and layer. */
    private static int place(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        Blueprint blueprint = loaded(player);
        blueprint.placeAt(player, player.blockPosition());
        replyWithPlacement(context, blueprint.placement());
        return 1;
    }

    private static int giveStick(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        if (!player.getInventory().add(PlacementStick.create())) {
            context.getSource().sendFailure(Component.literal("Your inventory is full"));
            return 0;
        }
        reply(context, "Hold the stick and look where you want the build. Right-click to put it down or pick it up");
        return 1;
    }

    private static int move(CommandContext<CommandSourceStack> context, Direction direction) throws CommandSyntaxException {
        int blocks = IntegerArgumentType.getInteger(context, "blocks");
        ServerPlayer player = context.getSource().getPlayerOrException();
        Blueprint blueprint = placed(player);
        // Also puts it down, or the stick would move it straight back.
        blueprint.placeAt(player, blueprint.placement().origin().relative(direction, blocks));
        replyWithPlacement(context, blueprint.placement());
        return 1;
    }

    private static int change(CommandContext<CommandSourceStack> context, Consumer<Placement> change)
            throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        Blueprint blueprint = placed(player);
        blueprint.change(player, change);
        replyWithPlacement(context, blueprint.placement());
        return 1;
    }

    private static int toggleOutline(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        boolean on = toggleOutline(context.getSource().getPlayerOrException());
        reply(context, "Outline around the whole build: " + (on ? "on" : "off"));
        return 1;
    }

    /** Returns whether the outline is on now. The choice also counts for blueprints they load later. */
    static boolean toggleOutline(ServerPlayer player) {
        boolean on = OUTLINES.add(player.getUUID());
        if (!on) OUTLINES.remove(player.getUUID());
        Blueprint blueprint = get(player);
        if (blueprint != null) blueprint.setOutlineWanted(player, on);
        return on;
    }

    private static int openMaterials(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        MaterialList.open(player, loaded(player));
        return 1;
    }

    private static int listMaterials(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Schematic schematic = loaded(context.getSource().getPlayerOrException()).schematic();
        MutableComponent message = Component.literal("Materials for " + schematic.name() + ":");
        schematic.materials().entrySet().stream()
                .sorted(Map.Entry.<Item, Integer>comparingByValue().reversed())
                .forEach(entry -> message.append("\n" + entry.getValue() + "x ")
                        .append(entry.getKey().getName(entry.getKey().getDefaultInstance())));
        context.getSource().sendSuccess(() -> message, false);
        return 1;
    }

    private static int clear(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        loaded(player);
        remove(player);
        reply(context, "Blueprint cleared");
        return 1;
    }

    private static Blueprint loaded(ServerPlayer player) throws CommandSyntaxException {
        Blueprint blueprint = BLUEPRINTS.get(player.getUUID());
        if (blueprint == null) throw NOTHING_LOADED.create();
        return blueprint;
    }

    private static Blueprint placed(ServerPlayer player) throws CommandSyntaxException {
        Blueprint blueprint = loaded(player);
        if (blueprint.placement() == null) throw NOT_PLACED.create();
        return blueprint;
    }

    private static void updateAll(MinecraftServer server) {
        boolean compare = server.getTickCount() % UPDATE_INTERVAL == 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Blueprint blueprint = BLUEPRINTS.get(player.getUUID());
            if (blueprint != null) blueprint.tick(player, PlacementStick.isHeldBy(player), compare);
        }
    }

    private static void remove(ServerPlayer player) {
        Blueprint blueprint = BLUEPRINTS.remove(player.getUUID());
        if (blueprint != null) blueprint.hide();
    }

    private static void createFolder() {
        try {
            Files.createDirectories(FOLDER);
        } catch (IOException e) {
            SSLitematica.LOGGER.warn("Could not create {}", FOLDER, e);
        }
    }

    private static CompletableFuture<Suggestions> suggestFiles(SuggestionsBuilder builder) {
        List<String> names = List.of();
        try (Stream<Path> files = Files.list(FOLDER)) {
            names = files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(EXTENSION))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            // No folder means no suggestions.
        }
        return SharedSuggestionProvider.suggest(names, builder);
    }

    private static void replyWithPlacement(CommandContext<CommandSourceStack> context, Placement placement) {
        reply(context, "At " + placement.origin().toShortString()
                + ", layer " + placement.layer() + " of " + (placement.schematic().size().getY() - 1)
                + ", rotation " + placement.rotation().getSerializedName());
    }

    private static void reply(CommandContext<CommandSourceStack> context, String message) {
        context.getSource().sendSuccess(() -> Component.literal(message), false);
    }
}
