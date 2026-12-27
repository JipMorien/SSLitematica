package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Brightness;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/**
 * Shows the current layer of a placement to one player.
 * Ghosts are block displays that only exist as packets, so nothing ends up in the world save.
 */
public final class GhostRenderer {
    private static final float SCALE = 0.6f;
    /** Only chunks this close to the player get ghosts, so big builds don't flood the client. */
    private static final int CHUNK_RADIUS = 2;

    private final Placement placement;
    private final ServerLevel level;
    private final Map<ChunkPos, Map<BlockPos, BlockState>> blocksByChunk = new HashMap<>();
    private final Map<ChunkPos, ElementHolder> shown = new HashMap<>();
    private ServerPlayer viewer;

    public GhostRenderer(Placement placement, ServerLevel level) {
        this.placement = placement;
        this.level = level;
        refresh();
    }

    /** Call this after moving, rotating or changing the layer. The next update shows the new ghosts. */
    public void refresh() {
        hide();
        blocksByChunk.clear();
        placement.layerBlocks().forEach((pos, state) ->
                blocksByChunk.computeIfAbsent(ChunkPos.containing(pos), chunk -> new HashMap<>()).put(pos, state));
    }

    /** Shows nearby ghosts and removes far ones. Call this about twice a second. */
    public void update(ServerPlayer player) {
        // After dying (a new player object) or changing dimension, the client has forgotten its ghosts.
        boolean canSee = player.level() == level && !player.isDeadOrDying();
        if (player != viewer || !canSee) hide();
        if (!canSee) return;
        viewer = player;

        ChunkPos center = player.chunkPosition();
        shown.entrySet().removeIf(entry -> {
            if (isNear(center, entry.getKey())) return false;
            entry.getValue().destroy();
            return true;
        });

        for (int x = center.x() - CHUNK_RADIUS; x <= center.x() + CHUNK_RADIUS; x++) {
            for (int z = center.z() - CHUNK_RADIUS; z <= center.z() + CHUNK_RADIUS; z++) {
                ChunkPos chunk = new ChunkPos(x, z);
                if (blocksByChunk.containsKey(chunk) && !shown.containsKey(chunk)) {
                    shown.put(chunk, show(blocksByChunk.get(chunk), player));
                }
            }
        }
    }

    /** Removes all ghosts from the player's screen. */
    public void hide() {
        shown.values().forEach(ElementHolder::destroy);
        shown.clear();
        viewer = null;
    }

    private ElementHolder show(Map<BlockPos, BlockState> blocks, ServerPlayer player) {
        ElementHolder holder = new ElementHolder();
        blocks.forEach((pos, state) -> holder.addElement(createGhost(pos, state)));
        // Polymer drops holders without an attachment. The ghosts have their own positions, so this one isn't used.
        new ManualAttachment(holder, level, () -> Vec3.ZERO);
        holder.startWatching(player);
        return holder;
    }

    private static BlockDisplayElement createGhost(BlockPos pos, BlockState state) {
        BlockDisplayElement ghost = new BlockDisplayElement(state);
        ghost.setOverridePos(Vec3.atBottomCenterOf(pos));
        ghost.setScale(new Vector3f(SCALE));
        // A display draws from its corner, so move it back to get it in the middle of the block.
        ghost.setTranslation(new Vector3f(-SCALE / 2, (1 - SCALE) / 2, -SCALE / 2));
        ghost.setBrightness(Brightness.FULL_BRIGHT);
        // Lets the client skip ghosts that are off screen.
        ghost.setDisplaySize(1, 1);
        return ghost;
    }

    private static boolean isNear(ChunkPos a, ChunkPos b) {
        return Math.abs(a.x() - b.x()) <= CHUNK_RADIUS && Math.abs(a.z() - b.z()) <= CHUNK_RADIUS;
    }
}
