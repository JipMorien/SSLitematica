package com.jip.sslitematica;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.ChatFormatting;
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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** The commands players use. Every player has at most one blueprint, and only they see it. */
public final class BlueprintCommand {
    private static final String NAME = "blueprint";
    /** Ticks between comparing the world with the blueprint: 10 is twice a second. */
    private static final int UPDATE_INTERVAL = 10;

    private static final SimpleCommandExceptionType NOTHING_LOADED = new SimpleCommandExceptionType(
            Component.literal("Load a file first with /" + NAME + " load"));
    private static final SimpleCommandExceptionType NOT_PLACED = new SimpleCommandExceptionType(
            Component.literal("Place it first with /" + NAME + " place"));

    private static final Map<UUID, Blueprint> BLUEPRINTS = new HashMap<>();
    /** How much each player wants to see. One layer if they haven't chosen. */
    private static final Map<UUID, View> VIEWS = new HashMap<>();
    /** Players who want to see the edges of the whole build. */
    private static final Set<UUID> OUTLINES = new HashSet<>();

    private BlueprintCommand() {
    }

    /** The player's blueprint, or null if they haven't loaded one. */
    static Blueprint get(ServerPlayer player) {
        return BLUEPRINTS.get(player.getUUID());
    }

    /** Called when a player gets a chunk of the world they are in. */
    public static void chunkSent(ServerPlayer player, ChunkPos pos) {
        Blueprint blueprint = BLUEPRINTS.get(player.getUUID());
        if (blueprint != null) blueprint.chunkSent(pos);
    }

    /** Called for every block that changes in any world. */
    public static void blockChanged(ServerLevel level, BlockPos pos) {
        BLUEPRINTS.values().forEach(blueprint -> blueprint.blockChanged(level, pos));
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                Commands.literal(NAME)
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(BlueprintCommand::openMenu)
                        .then(Commands.literal("load")
                                .then(Commands.argument("file", StringArgumentType.greedyString())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(BlueprintLibrary.files(), builder))
                                        .executes(BlueprintCommand::load)))
                        .then(Commands.literal("place").executes(BlueprintCommand::place))
                        .then(Commands.literal("stick").executes(BlueprintCommand::giveStick))
                        .then(moveCommand())
                        .then(Commands.literal("rotate")
                                .executes(context -> change(context,
                                        placement -> placement.rotate(Rotation.CLOCKWISE_90))))
                        .then(Commands.literal("layer")
                                .then(Commands.argument("number", IntegerArgumentType.integer(0))
                                        .executes(BlueprintCommand::goToLayer)))
                        .then(viewCommand())
                        .then(Commands.literal("outline").executes(BlueprintCommand::toggleOutline))
                        .then(Commands.literal("materials")
                                .executes(BlueprintCommand::openMaterials)
                                .then(Commands.literal("chat").executes(BlueprintCommand::listMaterials)))
                        .then(Commands.literal("clear").executes(BlueprintCommand::clear))));

        PlacementStick.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            BlueprintLibrary.createFolder();
            UploadServer.start(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> UploadServer.stop());
        ServerTickEvents.END_SERVER_TICK.register(BlueprintCommand::updateAll);
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
            remove(listener.player);
            PlacementStick.forget(listener.player);
            BlueprintMenu.forget(listener.player);
            UploadServer.forget(listener.player);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            BLUEPRINTS.clear();
            VIEWS.clear();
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

    private static int openMenu(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        BlueprintMenu.open(context.getSource().getPlayerOrException());
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> viewCommand() {
        LiteralArgumentBuilder<CommandSourceStack> command = Commands.literal("view");
        for (View view : View.values()) {
            command.then(Commands.literal(view.id).executes(context -> {
                setView(context.getSource().getPlayerOrException(), view);
                reply(context, "Now showing: " + view.label);
                return 1;
            }));
        }
        return command;
    }

    /** Also goes back to showing one layer, because you wouldn't see a difference otherwise. */
    private static int goToLayer(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        placed(player);
        setView(player, View.LAYER);
        return change(context, placement -> placement.setLayer(IntegerArgumentType.getInteger(context, "number")));
    }

    static View view(ServerPlayer player) {
        return VIEWS.getOrDefault(player.getUUID(), View.LAYER);
    }

    /** The choice also counts for blueprints they load later. */
    static void setView(ServerPlayer player, View view) {
        VIEWS.put(player.getUUID(), view);
        Blueprint blueprint = get(player);
        if (blueprint != null) blueprint.setView(player, view);
    }

    private static int load(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        load(context.getSource().getPlayerOrException(), StringArgumentType.getString(context, "file"));
        return 1;
    }

    static void load(ServerPlayer player, String file) {
        UUID playerId = player.getUUID();
        MinecraftServer server = player.level().getServer();
        // Big files take a while to read, so do that beside the game and come back when it's done.
        Util.ioPool().execute(() -> {
            try {
                Schematic schematic = LitematicReader.read(BlueprintLibrary.FOLDER, file);
                server.execute(() -> finishLoading(server, playerId, schematic));
            } catch (IOException e) {
                server.execute(() -> tell(server, playerId, Component.literal(e.getMessage()).withStyle(ChatFormatting.RED)));
            } catch (RuntimeException e) {
                SSLitematica.LOGGER.error("Could not load {}", file, e);
                server.execute(() -> tell(server, playerId, Component.literal(
                        "Something went wrong while loading this file. See the server log.").withStyle(ChatFormatting.RED)));
            }
        });
    }

    private static void finishLoading(MinecraftServer server, UUID playerId, Schematic schematic) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null) return; // Left while the file was loading.
        remove(player);
        BLUEPRINTS.put(playerId, new Blueprint(schematic, view(player), wantsOutline(player)));
        tell(server, playerId, Component.literal("Loaded " + schematic.name() + " (" + schematic.size().toShortString() + ", "
                + schematic.blocks().size() + " blocks). Use /" + NAME + " stick to place it by looking, or /" + NAME
                + " place to put it where you stand"));
    }

    private static void tell(MinecraftServer server, UUID playerId, Component message) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) player.sendSystemMessage(message);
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

    static boolean wantsOutline(ServerPlayer player) {
        return OUTLINES.contains(player.getUUID());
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

    private static void replyWithPlacement(CommandContext<CommandSourceStack> context, Placement placement) {
        reply(context, "At " + placement.origin().toShortString()
                + ", layer " + placement.layer() + " of " + (placement.schematic().size().getY() - 1)
                + ", rotation " + placement.rotation().getSerializedName());
    }

    private static void reply(CommandContext<CommandSourceStack> context, String message) {
        context.getSource().sendSuccess(() -> Component.literal(message), false);
    }
}
