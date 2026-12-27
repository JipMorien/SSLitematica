package com.jip.sslitematica;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Rotation;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** TEMPORARY: only here to try out GhostRenderer. BlueprintCommand replaces this. */
final class GhostTestCommand {
    private record Active(Placement placement, GhostRenderer renderer) {
    }

    private static final Map<UUID, Active> ACTIVE = new HashMap<>();

    private GhostTestCommand() {
    }

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                Commands.literal("ghosttest")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("show")
                                .then(Commands.argument("file", StringArgumentType.greedyString())
                                        .executes(GhostTestCommand::show)))
                        .then(Commands.literal("layer")
                                .then(Commands.argument("number", IntegerArgumentType.integer())
                                        .executes(context -> change(context, active -> active.placement.setLayer(
                                                IntegerArgumentType.getInteger(context, "number"))))))
                        .then(Commands.literal("rotate")
                                .executes(context -> change(context,
                                        active -> active.placement.rotate(Rotation.CLOCKWISE_90))))
                        .then(Commands.literal("hide")
                                .executes(GhostTestCommand::hide))));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 10 != 0) return;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                Active active = ACTIVE.get(player.getUUID());
                if (active != null) active.renderer.update(player);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> remove(listener.player));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTIVE.clear());
    }

    private static int show(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        Path folder = FabricLoader.getInstance().getConfigDir().resolve("sslitematica/schematics");
        Schematic schematic;
        try {
            schematic = LitematicReader.read(folder, StringArgumentType.getString(context, "file"));
        } catch (IOException e) {
            context.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }

        remove(player);
        Placement placement = new Placement(schematic, player.blockPosition());
        ACTIVE.put(player.getUUID(), new Active(placement, new GhostRenderer(placement, player.level())));
        reply(context, "Showing " + schematic.name() + ", layer 0 of " + (schematic.size().getY() - 1));
        return 1;
    }

    private static int change(CommandContext<CommandSourceStack> context, Consumer<Active> change)
            throws CommandSyntaxException {
        Active active = ACTIVE.get(context.getSource().getPlayerOrException().getUUID());
        if (active == null) {
            context.getSource().sendFailure(Component.literal("Use /ghosttest show first"));
            return 0;
        }
        change.accept(active);
        active.renderer.refresh();
        reply(context, "Layer " + active.placement.layer() + ", rotation " + active.placement.rotation());
        return 1;
    }

    private static int hide(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        remove(context.getSource().getPlayerOrException());
        reply(context, "Ghosts hidden");
        return 1;
    }

    private static void remove(ServerPlayer player) {
        Active active = ACTIVE.remove(player.getUUID());
        if (active != null) active.renderer.hide();
    }

    private static void reply(CommandContext<CommandSourceStack> context, String message) {
        context.getSource().sendSuccess(() -> Component.literal(message), false);
    }
}
