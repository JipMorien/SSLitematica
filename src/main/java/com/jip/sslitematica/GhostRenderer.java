package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Brightness;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shows the current layer of a placement to one player: a ghost where a block is missing,
 * a red marker around a wrong block, an orange one around a block that shouldn't be there,
 * and nothing where the block is correct.
 * These are block displays that only exist as packets, so nothing ends up in the world save.
 */
public final class GhostRenderer {
    private static final float GHOST_SCALE = 0.6f;
    /** Slightly bigger than a block, so the marker is visible around it. */
    private static final float MARKER_SCALE = 1.02f;
    private static final BlockState WRONG_MARKER = Blocks.STAINED_GLASS.red().defaultBlockState();
    private static final BlockState EXTRA_MARKER = Blocks.STAINED_GLASS.orange().defaultBlockState();
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** Only chunks this close to the player get ghosts, so big builds don't flood the client. */
    private static final int CHUNK_RADIUS = 2;

    private final Placement placement;
    private final ServerLevel level;
    private final Map<ChunkPos, Map<BlockPos, BlockState>> blocksByChunk = new HashMap<>();
    /** All positions of the layer, also where the build has air. Only filled in for chunks the player came near. */
    private final Map<ChunkPos, List<BlockPos>> areaByChunk = new HashMap<>();
    private final Map<ChunkPos, ShownChunk> shown = new HashMap<>();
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
        areaByChunk.clear();
        placement.layerBlocks().forEach((pos, state) ->
                blocksByChunk.computeIfAbsent(ChunkPos.containing(pos), chunk -> new HashMap<>()).put(pos, state));
    }

    /** Compares nearby blocks with the world, updates what is shown and removes far ghosts. Call this about twice a second. */
    public void update(ServerPlayer player) {
        // After dying (a new player object) or changing dimension, the client has forgotten its ghosts.
        boolean canSee = player.level() == level && !player.isDeadOrDying();
        if (player != viewer || !canSee) hide();
        if (!canSee) return;
        viewer = player;

        ChunkPos center = player.chunkPosition();
        shown.entrySet().removeIf(entry -> {
            if (isNear(center, entry.getKey())) return false;
            entry.getValue().holder.destroy();
            return true;
        });

        for (int x = center.x() - CHUNK_RADIUS; x <= center.x() + CHUNK_RADIUS; x++) {
            for (int z = center.z() - CHUNK_RADIUS; z <= center.z() + CHUNK_RADIUS; z++) {
                ChunkPos chunkPos = new ChunkPos(x, z);
                List<BlockPos> area = areaByChunk.computeIfAbsent(chunkPos, placement::layerArea);
                // Never loads chunks: one that isn't there yet is picked up by a later update.
                LevelChunk chunk = area.isEmpty() ? null : level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                Map<BlockPos, BlockState> blocks = blocksByChunk.getOrDefault(chunkPos, Map.of());
                ShownChunk shownChunk = shown.computeIfAbsent(chunkPos, pos -> new ShownChunk(level));
                for (BlockPos pos : area) {
                    BlockState state = blocks.getOrDefault(pos, AIR);
                    shownChunk.show(pos, state, BuildChecker.check(state, chunk.getBlockState(pos)));
                }
                // Does nothing if the player is already watching.
                shownChunk.holder.startWatching(player);
            }
        }
    }

    /** Removes all ghosts and markers from the player's screen. */
    public void hide() {
        shown.values().forEach(chunk -> chunk.holder.destroy());
        shown.clear();
        viewer = null;
    }

    private static BlockDisplayElement createDisplay(BlockPos pos, BlockState state, float scale) {
        BlockDisplayElement display = new BlockDisplayElement(state);
        display.setOverridePos(Vec3.atBottomCenterOf(pos));
        display.setScale(new Vector3f(scale));
        // A display draws from its corner, so move it back to get it in the middle of the block.
        display.setTranslation(new Vector3f(-scale / 2, (1 - scale) / 2, -scale / 2));
        display.setBrightness(Brightness.FULL_BRIGHT);
        // Lets the client skip displays that are off screen.
        display.setDisplaySize(1, 1);
        return display;
    }

    private static boolean isNear(ChunkPos a, ChunkPos b) {
        return Math.abs(a.x() - b.x()) <= CHUNK_RADIUS && Math.abs(a.z() - b.z()) <= CHUNK_RADIUS;
    }

    /** What the player sees in one chunk. Only sends packets for blocks whose result changed. */
    private static final class ShownChunk {
        private final ElementHolder holder = new ElementHolder();
        private final Map<BlockPos, BuildChecker.Result> results = new HashMap<>();
        private final Map<BlockPos, BlockDisplayElement> displays = new HashMap<>();

        private ShownChunk(ServerLevel level) {
            // Polymer drops holders without an attachment. The displays have their own positions, so this one isn't used.
            new ManualAttachment(holder, level, () -> Vec3.ZERO);
        }

        private void show(BlockPos pos, BlockState state, BuildChecker.Result result) {
            if (results.put(pos, result) == result) return;
            BlockDisplayElement old = displays.remove(pos);
            if (old != null) holder.removeElement(old);
            if (result == BuildChecker.Result.CORRECT) return;

            BlockDisplayElement display = switch (result) {
                case WRONG -> createDisplay(pos, WRONG_MARKER, MARKER_SCALE);
                case EXTRA -> createDisplay(pos, EXTRA_MARKER, MARKER_SCALE);
                default -> createDisplay(pos, state, GHOST_SCALE);
            };
            displays.put(pos, display);
            holder.addElement(display);
        }
    }
}
