package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shows the distant part of a big layer. There are too many blocks for ghosts, so the player's game is told that
 * the missing blocks exist, like in {@link WholeView}. It stays away from the player, so they never bump into them.
 */
final class FarLayer implements WorldView {
    /** Someone who clicks quickly through the layers only needs to see what is nearby. */
    private static final int TICKS_BEFORE_START = 5;
    private static final int CHUNKS_PER_TICK = 48;
    private static final long SEND_NANOS = 3_000_000;

    private final Placement placement;
    private final ServerLevel level;
    /** The chunks that are shown, with every block the player's game was told about. */
    private final Map<ChunkPos, Set<BlockPos>> shown = new HashMap<>();
    /** The game sends changes at the end of the next tick at the latest. Ours have to come after that. */
    private Set<BlockPos> changedThisTick = new HashSet<>();
    private Set<BlockPos> changedBefore = new HashSet<>();
    private ServerPlayer viewer;
    private int ticks;

    FarLayer(Placement placement, ServerLevel level) {
        this.placement = placement;
        this.level = level;
    }

    @Override
    public void tick(ServerPlayer player, boolean compare) {
        viewer = player;
        if (ticks++ < TICKS_BEFORE_START) return;
        shown.keySet().removeIf(pos -> !isOnScreen(pos));
        BlockUpdates updates = new BlockUpdates(level);
        for (ChunkPos pos : List.copyOf(shown.keySet())) {
            // Ghosts take over here.
            if (distance(pos) <= GhostRenderer.NEAR) restore(shown.remove(pos), updates);
        }
        handleChanges(updates);
        showMore(updates);
        updates.send(player);
    }

    @Override
    public void hide() {
        if (viewer != null && viewer.level() == level) {
            BlockUpdates updates = new BlockUpdates(level);
            shown.forEach((pos, blocks) -> {
                if (isOnScreen(pos)) restore(blocks, updates);
            });
            updates.send(viewer);
        }
        shown.clear();
        changedThisTick.clear();
        changedBefore.clear();
        viewer = null;
        ticks = 0;
    }

    @Override
    public void blockChanged(BlockPos pos) {
        if (shown.containsKey(ChunkPos.containing(pos)) && expected(pos) != null) changedThisTick.add(pos.immutable());
    }

    @Override
    public void chunkSent(ChunkPos pos) {
        shown.remove(pos);
    }

    private boolean isOnScreen(ChunkPos pos) {
        return level.getChunkSource().chunkMap.isChunkTracked(viewer, pos.x(), pos.z());
    }

    private int distance(ChunkPos pos) {
        ChunkPos center = viewer.chunkPosition();
        return Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z()));
    }

    /** Null if the current layer has no block there. */
    private BlockState expected(BlockPos pos) {
        if (pos.getY() != placement.origin().getY() + placement.layer()) return null;
        return placement.blockAt(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Makes the player see the real blocks again. */
    private void restore(Set<BlockPos> blocks, BlockUpdates updates) {
        for (BlockPos pos : blocks) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null) updates.set(pos, chunk.getBlockState(pos));
        }
    }

    private void handleChanges(BlockUpdates updates) {
        for (BlockPos pos : changedBefore) {
            Set<BlockPos> blocks = shown.get(ChunkPos.containing(pos));
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (blocks == null || chunk == null) continue;
            BlockState expected = expected(pos);
            BlockState real = chunk.getBlockState(pos);
            boolean missing = BuildChecker.check(expected, real) == BuildChecker.Result.MISSING;
            if (missing) blocks.add(pos);
            else blocks.remove(pos);
            updates.set(pos, missing ? expected : real);
        }
        changedBefore = changedThisTick;
        changedThisTick = new HashSet<>();
    }

    private void showMore(BlockUpdates updates) {
        int y = placement.origin().getY() + placement.layer();
        if (level.isOutsideBuildHeight(y)) return;
        BlockPos from = placement.origin();
        BlockPos to = from.offset(placement.size()).offset(-1, -1, -1);
        ChunkPos center = viewer.chunkPosition();
        int radius = level.getServer().getPlayerList().getViewDistance() + 1;
        List<ChunkPos> next = new ArrayList<>();
        for (int x = Math.max(center.x() - radius, from.getX() >> 4); x <= Math.min(center.x() + radius, to.getX() >> 4); x++) {
            for (int z = Math.max(center.z() - radius, from.getZ() >> 4); z <= Math.min(center.z() + radius, to.getZ() >> 4); z++) {
                ChunkPos pos = new ChunkPos(x, z);
                if (!shown.containsKey(pos) && distance(pos) > GhostRenderer.NEAR && isOnScreen(pos)) next.add(pos);
            }
        }
        next.sort(Comparator.comparingInt(this::distance));

        long end = System.nanoTime() + SEND_NANOS;
        for (ChunkPos pos : next.subList(0, Math.min(next.size(), CHUNKS_PER_TICK))) {
            if (System.nanoTime() > end) return;
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
            if (chunk == null) continue;
            Set<BlockPos> blocks = new HashSet<>();
            for (BlockPos column : placement.columnsIn(pos)) {
                BlockPos block = column.atY(y);
                BlockState expected = expected(block);
                if (expected == null || BuildChecker.check(expected, chunk.getBlockState(block)) != BuildChecker.Result.MISSING) continue;
                blocks.add(block);
                updates.set(block, expected);
            }
            shown.put(pos, blocks);
        }
    }
}
