package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.VirtualEntityUtils;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Shows the current layer or the whole build while a player carries it around.
 * All ghosts ride on one invisible display, so moving the build only takes one packet, however big it is.
 * It doesn't look at the world, so nothing turns red until the build is put down.
 */
final class PlacementPreview {
    /** Moving things glide to the next position in this many ticks instead of jumping. */
    static final int GLIDE_TICKS = 2;

    private final Placement placement;
    private final ServerLevel level;
    private final ServerPlayer viewer;
    /** Not finished yet if the build is big. */
    private final CompletableFuture<List<GhostBox>> ghosts;
    private ElementHolder holder;
    private BlockDisplayElement anchor;

    PlacementPreview(Placement placement, ServerLevel level, ServerPlayer viewer, CompletableFuture<List<GhostBox>> ghosts) {
        this.placement = placement;
        this.level = level;
        this.viewer = viewer;
        this.ghosts = ghosts;
        update();
    }

    /** Moves the ghosts to where the placement is now. */
    void update() {
        if (holder == null) {
            if (ghosts.isDone()) show(ghosts.join());
            return;
        }
        anchor.setOverridePos(corner());
        // Polymer doesn't do this itself for a manual attachment. Sends nothing if the position is the same.
        anchor.tick();
    }

    boolean isFor(ServerPlayer player) {
        return viewer == player && level == player.level();
    }

    void hide() {
        if (holder != null) holder.destroy();
    }

    private void show(List<GhostBox> boxes) {
        IntArrayList ghostIds = new IntArrayList();
        anchor = new BlockDisplayElement(Blocks.AIR.defaultBlockState());
        anchor.setOverridePos(corner());
        anchor.setTeleportDuration(GLIDE_TICKS);
        holder = new ElementHolder() {
            @Override
            protected void startWatchingExtraPackets(ServerGamePacketListenerImpl player,
                                                     Consumer<Packet<ClientGamePacketListener>> packets) {
                packets.accept(VirtualEntityUtils.createClientboundSetPassengersPacket(anchor.getEntityId(), ghostIds));
            }
        };
        holder.addElement(anchor);
        for (GhostBox box : boxes) {
            GhostBox turned = turn(box);
            BlockDisplayElement ghost = turned.createDisplay();
            ghost.ignorePositionUpdates();
            // It rides on the anchor, so its place in the build has to be part of the translation.
            ghost.setTranslation(new Vector3f(ghost.getTranslation()).add(
                    (turned.from().getX() + turned.to().getX() + 1) / 2f, turned.from().getY(),
                    (turned.from().getZ() + turned.to().getZ() + 1) / 2f));
            // The game would look for it around the anchor, so don't let it skip anything.
            ghost.setDisplaySize(0, 0);
            ghostIds.add(ghost.getEntityId());
            holder.addElement(ghost);
        }
        // Polymer drops holders without an attachment.
        new ManualAttachment(holder, level, this::corner);
        holder.startWatching(viewer);
    }

    /** Turns a box along with the build. The result is relative to the origin. */
    private GhostBox turn(GhostBox box) {
        BlockPos a = placement.toWorld(box.from()).subtract(placement.origin());
        BlockPos b = placement.toWorld(box.to()).subtract(placement.origin());
        return new GhostBox(BlockPos.min(a, b), BlockPos.max(a, b), box.state().rotate(placement.rotation()), false);
    }

    private Vec3 corner() {
        return Vec3.atLowerCornerOf(placement.origin());
    }
}
