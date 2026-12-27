package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.VirtualEntityUtils;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Brightness;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.function.Consumer;

/**
 * Shows the current layer while a player carries the build around.
 * All ghosts ride on one invisible display, so moving the build only takes one packet, however big it is.
 * It doesn't look at the world, so nothing turns red until the build is put down.
 */
final class PlacementPreview {
    private static final float SCALE = 0.6f;
    /** Ghosts further than this from the middle of the build are left out, to not flood the client. */
    private static final int RADIUS = 40;

    /** Moving things glide to the next position in this many ticks instead of jumping. */
    static final int GLIDE_TICKS = 2;

    private final Placement placement;
    private final ServerLevel level;
    private final ServerPlayer viewer;
    private final BlockDisplayElement anchor = new BlockDisplayElement(Blocks.AIR.defaultBlockState());
    private final IntArrayList ghostIds = new IntArrayList();
    private final ElementHolder holder = new ElementHolder() {
        @Override
        protected void startWatchingExtraPackets(ServerGamePacketListenerImpl player,
                                                 Consumer<Packet<ClientGamePacketListener>> packets) {
            packets.accept(VirtualEntityUtils.createClientboundSetPassengersPacket(anchor.getEntityId(), ghostIds));
        }
    };

    PlacementPreview(Placement placement, ServerLevel level, ServerPlayer viewer) {
        this.placement = placement;
        this.level = level;
        this.viewer = viewer;

        anchor.setOverridePos(Vec3.atLowerCornerOf(placement.origin()));
        anchor.setTeleportDuration(GLIDE_TICKS);
        holder.addElement(anchor);
        Vec3i size = placement.size();
        placement.layerBlocks().forEach((pos, state) -> {
            BlockPos offset = pos.subtract(placement.origin());
            if (Math.abs(offset.getX() - size.getX() / 2) > RADIUS || Math.abs(offset.getZ() - size.getZ() / 2) > RADIUS) return;
            BlockDisplayElement ghost = new BlockDisplayElement(state);
            ghost.ignorePositionUpdates();
            ghost.setScale(new Vector3f(SCALE));
            float margin = (1 - SCALE) / 2;
            ghost.setTranslation(new Vector3f(offset.getX() + margin, offset.getY() + margin, offset.getZ() + margin));
            ghost.setBrightness(Brightness.FULL_BRIGHT);
            ghostIds.add(ghost.getEntityId());
            holder.addElement(ghost);
        });
        // Polymer drops holders without an attachment.
        new ManualAttachment(holder, level, () -> Vec3.atLowerCornerOf(placement.origin()));
        holder.startWatching(viewer);
    }

    /** Moves the ghosts to where the placement is now. */
    void update() {
        anchor.setOverridePos(Vec3.atLowerCornerOf(placement.origin()));
        // Polymer doesn't do this itself for a manual attachment. Sends nothing if the position is the same.
        anchor.tick();
    }

    boolean isFor(ServerPlayer player) {
        return viewer == player && level == player.level();
    }

    void hide() {
        holder.destroy();
    }
}
