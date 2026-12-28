package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shows the current layer or the whole build to one player: a ghost where a block is missing,
 * a red marker around a wrong block, an orange one around a block that shouldn't be there,
 * and nothing where the block is correct.
 * The orange markers are only there for one layer: around a whole build, all terrain nearby would light up.
 * These are block displays that only exist as packets, so nothing ends up in the world save.
 *
 * <p>The game can only draw a few thousand displays smoothly. So blocks near the player get their own ghost,
 * and further away equal neighbours are joined, in steps that get coarser with the distance.
 */
public final class GhostRenderer {
    private static final BlockState WRONG_MARKER = Blocks.STAINED_GLASS.red().defaultBlockState();
    private static final BlockState EXTRA_MARKER = Blocks.STAINED_GLASS.orange().defaultBlockState();
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** Up to this many chunks away, everything is checked twice a second. */
    private static final int NEAR = 1;
    /** Chunks near the player with more blocks than this are joined too. A full layer still fits. */
    private static final int MAX_SINGLE_BLOCKS = 256;
    /** What the game can draw smoothly. If there are more, everything that isn't near the player gets coarser. */
    private static final int MAX_DISPLAYS = 4_000;
    private static final int MAX_STEP = 16;
    /** Time per tick for chunks that aren't shown yet, and for checking far chunks again. A tick has 50 ms. */
    private static final long LOAD_NANOS = 4_000_000;
    private static final long CHECK_NANOS = 500_000;

    private final Placement placement;
    private final ServerLevel level;
    private final View view;
    private final Map<ChunkPos, ShownChunk> shown = new LinkedHashMap<>();
    /** Chunks that still have to be shown, nearest first. */
    private List<ChunkPos> waiting = List.of();
    private ServerPlayer viewer;
    private ChunkPos center;
    /** How many times the far steps have been doubled to stay under the limit. */
    private int coarser;

    /** Make a new one after moving, rotating or changing the layer. */
    public GhostRenderer(Placement placement, ServerLevel level, View view) {
        this.placement = placement;
        this.level = level;
        this.view = view;
    }

    /** Call this every tick, and ask to check the blocks near the player about twice a second. */
    public void tick(ServerPlayer player, boolean checkNear) {
        // After dying (a new player object) or changing dimension, the client has forgotten its ghosts.
        boolean canSee = player.level() == level && !player.isDeadOrDying();
        if (player != viewer || !canSee) hide();
        if (!canSee || view == View.OUTLINE) return;
        viewer = player;
        if (!player.chunkPosition().equals(center)) moveTo(player.chunkPosition());

        if (checkNear) {
            shown.forEach((pos, chunk) -> {
                if (distance(pos) <= NEAR) check(pos, chunk);
            });
        }
        showWaiting();
        checkFar();
    }

    /** Removes all ghosts and markers from the player's screen. */
    public void hide() {
        shown.values().forEach(chunk -> chunk.holder.destroy());
        shown.clear();
        waiting = List.of();
        viewer = null;
        center = null;
    }

    private void moveTo(ChunkPos newCenter) {
        center = newCenter;
        int radius = level.getServer().getPlayerList().getViewDistance();
        BlockPos from = placement.origin();
        BlockPos to = from.offset(placement.size()).offset(-1, -1, -1);
        List<ChunkPos> wanted = new ArrayList<>();
        for (int x = Math.max(center.x() - radius, from.getX() >> 4); x <= Math.min(center.x() + radius, to.getX() >> 4); x++) {
            for (int z = Math.max(center.z() - radius, from.getZ() >> 4); z <= Math.min(center.z() + radius, to.getZ() >> 4); z++) {
                wanted.add(new ChunkPos(x, z));
            }
        }
        wanted.sort(Comparator.comparingInt(this::distance));

        Set<ChunkPos> wantedSet = new HashSet<>(wanted);
        shown.entrySet().removeIf(entry -> {
            if (wantedSet.contains(entry.getKey())) return false;
            entry.getValue().holder.destroy();
            return true;
        });
        // Closer or further away now, so some need more or less detail.
        updateSteps();
        wanted.removeIf(shown::containsKey);
        waiting = wanted;
    }

    private void updateSteps() {
        shown.forEach((pos, chunk) -> chunk.step = step(pos));
    }

    private void showWaiting() {
        long end = System.nanoTime() + LOAD_NANOS;
        int displays = shown.values().stream().mapToInt(chunk -> chunk.displays.size()).sum();
        List<ChunkPos> later = new ArrayList<>();
        for (ChunkPos pos : List.copyOf(shown.keySet())) {
            ShownChunk chunk = shown.get(pos);
            if (chunk.isUpToDate()) continue;
            if (System.nanoTime() > end) return;
            displays -= chunk.displays.size();
            check(pos, chunk);
            displays += chunk.displays.size();
        }
        if (displays > MAX_DISPLAYS && MAX_STEP >> coarser > 1) {
            coarser++;
            updateSteps();
            return;
        }

        for (ChunkPos pos : waiting) {
            // Never loads chunks: one that isn't there yet is picked up later.
            if (System.nanoTime() > end || displays > MAX_DISPLAYS || !isLoaded(pos)) {
                later.add(pos);
                continue;
            }
            ShownChunk chunk = new ShownChunk(pos);
            chunk.step = step(pos);
            shown.put(pos, chunk);
            check(pos, chunk);
            chunk.holder.startWatching(viewer);
            displays += chunk.displays.size();
        }
        waiting = later;
    }

    /** Checks the chunks that weren't checked for the longest time, until the time is up. */
    private void checkFar() {
        long end = System.nanoTime() + CHECK_NANOS;
        for (ChunkPos pos : List.copyOf(shown.keySet())) {
            if (System.nanoTime() > end) return;
            if (distance(pos) <= NEAR && shown.get(pos).isUpToDate()) continue;
            // Putting it back moves it to the end of the line.
            ShownChunk chunk = shown.remove(pos);
            shown.put(pos, chunk);
            check(pos, chunk);
        }
    }

    private void check(ChunkPos pos, ShownChunk shownChunk) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
        if (chunk != null) shownChunk.check(chunk);
    }

    private boolean isLoaded(ChunkPos pos) {
        return level.getChunkSource().getChunkNow(pos.x(), pos.z()) != null;
    }

    private int distance(ChunkPos pos) {
        return Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z()));
    }

    /** How many blocks are joined into one at this distance. 0 means every block has its own ghost. */
    private int step(ChunkPos pos) {
        int distance = distance(pos);
        if (distance <= NEAR) return 0;
        int step = view == View.LAYER
                ? distance <= 3 ? 1 : distance <= 6 ? 2 : 4
                : distance <= 2 ? 2 : distance <= 5 ? 4 : 8;
        return Math.min(MAX_STEP, step << coarser);
    }

    /** What the player sees in one chunk. */
    private final class ShownChunk {
        private final ElementHolder holder = new ElementHolder();
        private final Map<GhostBox, BlockDisplayElement> displays = new HashMap<>();
        private final List<BlockPos> positions = new ArrayList<>();
        /** The block that has to be at each position. */
        private final List<BlockState> expected = new ArrayList<>();
        /** What the last check found. */
        private BuildChecker.Result[] results;
        private int step;
        private int shownStep;

        private ShownChunk(ChunkPos chunk) {
            // Polymer drops holders without an attachment. The displays have their own positions, so this one isn't used.
            new ManualAttachment(holder, level, () -> Vec3.ZERO);
            for (BlockPos column : placement.columnsIn(chunk)) {
                if (view == View.LAYER) {
                    // Also needs the places where the build has air, to find blocks that shouldn't be there.
                    BlockPos pos = column.above(placement.layer());
                    BlockState state = placement.blockAt(pos.getX(), pos.getY(), pos.getZ());
                    positions.add(pos);
                    expected.add(state == null ? AIR : state);
                } else {
                    addColumn(column);
                }
            }
        }

        /** All blocks of a column, without those inside a wall or in the ground. */
        private void addColumn(BlockPos column) {
            BlockGrid grid = placement.schematic().grid();
            BlockPos bottom = placement.toSchematic(column.getX(), column.getY(), column.getZ());
            int height = placement.size().getY();
            for (int y = 0; y < height; y++) {
                if ((y & 15) == 0 && grid.isEmptySection(bottom.getX(), y, bottom.getZ())) {
                    y += 15;
                    continue;
                }
                BlockState state = grid.get(bottom.getX(), y, bottom.getZ());
                if (state == null || grid.isHidden(bottom.getX(), y, bottom.getZ())) continue;
                positions.add(column.above(y));
                expected.add(state.rotate(placement.rotation()));
            }
        }

        private boolean isUpToDate() {
            return results != null && step == shownStep;
        }

        private void check(LevelChunk chunk) {
            BuildChecker.Result[] found = new BuildChecker.Result[positions.size()];
            for (int i = 0; i < found.length; i++) {
                found[i] = BuildChecker.check(expected.get(i), chunk.getBlockState(positions.get(i)));
            }
            if (step == shownStep && Arrays.equals(found, results)) return;
            results = found;
            shownStep = step;
            show(boxes());
        }

        private Set<GhostBox> boxes() {
            Map<BlockPos, BlockState> ghosts = new HashMap<>();
            Map<BlockPos, BlockState> markers = new HashMap<>();
            for (int i = 0; i < results.length; i++) {
                switch (results[i]) {
                    // The game doesn't draw water and lava this way, so a ghost would only cost time.
                    case MISSING -> {
                        if (expected.get(i).getRenderShape() != RenderShape.INVISIBLE) ghosts.put(positions.get(i), expected.get(i));
                    }
                    case WRONG -> markers.put(positions.get(i), WRONG_MARKER);
                    case EXTRA -> markers.put(positions.get(i), EXTRA_MARKER);
                    case CORRECT -> { }
                }
            }
            Set<GhostBox> result = new HashSet<>();
            if (step == 0 && results.length <= MAX_SINGLE_BLOCKS) {
                ghosts.forEach((pos, state) -> result.add(GhostBox.single(pos, state, false)));
                markers.forEach((pos, state) -> result.add(GhostBox.single(pos, state, true)));
            } else {
                int bottom = placement.origin().getY() + (view == View.LAYER ? placement.layer() : 0);
                int top = view == View.LAYER ? bottom : bottom + placement.size().getY() - 1;
                result.addAll(GhostBox.joinCoarse(ghosts, false, Math.max(1, step), bottom, top));
                // Never coarser, or correct blocks would get a marker too.
                result.addAll(GhostBox.join(markers, true));
            }
            return result;
        }

        /** Only sends what is different from what the player sees now. */
        private void show(Set<GhostBox> boxes) {
            displays.entrySet().removeIf(entry -> {
                if (boxes.contains(entry.getKey())) return false;
                holder.removeElement(entry.getValue());
                return true;
            });
            for (GhostBox box : boxes) {
                if (displays.containsKey(box)) continue;
                BlockDisplayElement display = box.createDisplay();
                display.setOverridePos(new Vec3((box.from().getX() + box.to().getX() + 1) / 2.0, box.from().getY(),
                        (box.from().getZ() + box.to().getZ() + 1) / 2.0));
                displays.put(box, display);
                holder.addElement(display);
            }
        }
    }
}
