package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Brightness;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One ghost on the player's screen: a block, or a box of equal blocks shown as one stretched block.
 * Both corners are part of the box. A marker is drawn around a block instead of inside it.
 */
record GhostBox(BlockPos from, BlockPos to, BlockState state, boolean marker) {
    private static final float GHOST_MARGIN = 0.2f;
    /** Slightly bigger than a block, so the marker is visible around it. */
    private static final float MARKER_MARGIN = -0.01f;
    /** Displays normally disappear after 64 blocks. */
    private static final float VIEW_RANGE = 8;

    private static final int[] STEPS = {1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, 128, 256};
    /** How many blocks long one ghost may be while a big layer is carried. The first one that needs few enough ghosts is used. */
    private static final int[] LAYER_STRETCHES = {2, 4, 8, 16, 32};
    private static final long MAX_CELLS = 8_000_000;
    private static final int MAX_CELLS_TO_JOIN = 400_000;

    static GhostBox single(BlockPos pos, BlockState state, boolean marker) {
        return new GhostBox(pos, pos, state, marker);
    }

    /** The display for this box, at its place in the world. */
    BlockDisplayElement createDisplayInWorld() {
        BlockDisplayElement display = createDisplay();
        display.setOverridePos(new Vec3((from.getX() + to.getX() + 1) / 2.0, from.getY(), (from.getZ() + to.getZ() + 1) / 2.0));
        return display;
    }

    /** The display for this box. Its position still has to be set to the bottom centre of the box. */
    BlockDisplayElement createDisplay() {
        float margin = marker ? MARKER_MARGIN : GHOST_MARGIN;
        float x = to.getX() - from.getX() + 1;
        float y = to.getY() - from.getY() + 1;
        float z = to.getZ() - from.getZ() + 1;
        BlockDisplayElement display = new BlockDisplayElement(state);
        display.setScale(new Vector3f(x - 2 * margin, y - 2 * margin, z - 2 * margin));
        // A display draws from its corner, so move it back to get it in the middle.
        display.setTranslation(new Vector3f(margin - x / 2, margin, margin - z / 2));
        display.setBrightness(Brightness.FULL_BRIGHT);
        display.setViewRange(VIEW_RANGE);
        // Lets the client skip displays that are off screen.
        display.setDisplaySize(Math.max(x, z) * 1.5f, y);
        return display;
    }

    /** Joins equal neighbours into boxes, so a floor becomes a few ghosts instead of thousands. */
    static List<GhostBox> join(Map<BlockPos, BlockState> blocks, boolean marker) {
        return join(blocks, marker, Integer.MAX_VALUE);
    }

    /** Boxes get at most this long, because stretching a block also stretches its picture. */
    private static List<GhostBox> join(Map<BlockPos, BlockState> blocks, boolean marker, int maxLength) {
        Map<BlockPos, BlockState> left = new HashMap<>(blocks);
        List<GhostBox> result = new ArrayList<>();
        // From the lowest corner up, so every box only has to grow in the three positive directions.
        blocks.keySet().stream().sorted(Comparator.naturalOrder()).forEach(from -> {
            BlockState state = left.get(from);
            if (state == null) return;
            BlockPos to = grow(left, from, from, state, Direction.EAST, maxLength);
            to = grow(left, from, to, state, Direction.SOUTH, maxLength);
            to = grow(left, from, to, state, Direction.UP, maxLength);
            BlockPos.betweenClosed(from, to).forEach(left::remove);
            result.add(new GhostBox(from, to, state, marker));
        });
        return result;
    }

    /** Makes the box longer in one direction for as long as everything there is the same block. */
    private static BlockPos grow(Map<BlockPos, BlockState> left, BlockPos from, BlockPos to, BlockState state, Direction direction, int maxLength) {
        for (int length = 1; length < maxLength; length++) {
            BlockPos next = to.relative(direction);
            BlockPos start = switch (direction) {
                case EAST -> new BlockPos(next.getX(), from.getY(), from.getZ());
                case SOUTH -> new BlockPos(from.getX(), from.getY(), next.getZ());
                default -> new BlockPos(from.getX(), next.getY(), from.getZ());
            };
            for (BlockPos pos : BlockPos.betweenClosed(start, next)) {
                if (left.get(pos) != state) return to;
            }
            to = next;
        }
        return to;
    }

    /**
     * The ghosts for carrying a build around, not rotated and from 0,0,0. As detailed as the game can handle.
     * This takes a while for big builds, so do it beside the game.
     */
    static List<GhostBox> forCarrying(Schematic schematic, View view, int layer) {
        if (view == View.OUTLINE) return List.of();
        Vec3i size = schematic.size();
        int bottom = view == View.LAYER ? layer : 0;
        int height = view == View.LAYER ? 1 : size.getY();
        if (view == View.LAYER && schematic.grid().placedByHand(layer) > GhostRenderer.MAX_DISPLAYS) {
            for (int stretch : LAYER_STRETCHES) {
                for (int step = 1; step <= stretch; step *= 2) {
                    List<GhostBox> boxes = carriedBoxes(schematic, bottom, height, step, stretch / step);
                    if (boxes != null && boxes.size() <= GhostRenderer.MAX_DISPLAYS) return boxes;
                }
            }
        }
        List<GhostBox> result = List.of();
        for (int step : STEPS) {
            List<GhostBox> boxes = carriedBoxes(schematic, bottom, height, step, Integer.MAX_VALUE);
            if (boxes == null) continue;
            result = boxes;
            if (result.size() <= GhostRenderer.MAX_DISPLAYS) return result;
        }
        return result.size() <= GhostRenderer.MAX_DISPLAYS ? result : result.subList(0, GhostRenderer.MAX_DISPLAYS);
    }

    /** Null if there are too many blocks for steps this small. */
    private static List<GhostBox> carriedBoxes(Schematic schematic, int bottom, int height, int step, int maxLength) {
        Vec3i size = schematic.size();
        long cells = (long) cells(size.getX(), step) * cells(height, step) * cells(size.getZ(), step);
        if (cells > MAX_CELLS) return null;
        Map<BlockPos, BlockState> visible = visibleCells(schematic.grid(), size, bottom, height, step);
        if (step == 1 && visible.size() <= GhostRenderer.MAX_DISPLAYS) {
            return visible.entrySet().stream()
                    .map(cell -> single(cell.getKey().above(bottom), cell.getValue(), false)).toList();
        }
        if (visible.size() > MAX_CELLS_TO_JOIN) return null;
        return join(visible, false, maxLength).stream().map(box -> new GhostBox(
                box.from.multiply(step).above(bottom),
                new BlockPos(Math.min(size.getX(), (box.to.getX() + 1) * step) - 1,
                        bottom + Math.min(height, (box.to.getY() + 1) * step) - 1,
                        Math.min(size.getZ(), (box.to.getZ() + 1) * step) - 1), box.state, false)).toList();
    }

    /** The highest block of every cell, without cells that are surrounded by others. */
    private static Map<BlockPos, BlockState> visibleCells(BlockGrid grid, Vec3i size, int bottom, int height, int step) {
        int cellsX = cells(size.getX(), step);
        int cellsY = cells(height, step);
        int cellsZ = cells(size.getZ(), step);
        BlockState[] cells = new BlockState[cellsX * cellsY * cellsZ];
        for (int y = height - 1; y >= 0; y--) {
            for (int z = 0; z < size.getZ(); z++) {
                for (int x = 0; x < size.getX(); x++) {
                    if ((x & 15) == 0 && grid.isEmptySection(x, bottom + y, z)) {
                        x += 15;
                        continue;
                    }
                    int index = (y / step * cellsZ + z / step) * cellsX + x / step;
                    if (cells[index] == null) cells[index] = grid.get(x, bottom + y, z);
                }
            }
        }
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (int y = 0, index = 0; y < cellsY; y++) {
            for (int z = 0; z < cellsZ; z++) {
                for (int x = 0; x < cellsX; x++, index++) {
                    if (cells[index] == null) continue;
                    boolean inside = x > 0 && y > 0 && z > 0 && x < cellsX - 1 && y < cellsY - 1 && z < cellsZ - 1;
                    if (inside && isSolid(cells[index - 1]) && isSolid(cells[index + 1])
                            && isSolid(cells[index - cellsX]) && isSolid(cells[index + cellsX])
                            && isSolid(cells[index - cellsX * cellsZ]) && isSolid(cells[index + cellsX * cellsZ])) continue;
                    result.put(new BlockPos(x, y, z), cells[index]);
                }
            }
        }
        return result;
    }

    private static boolean isSolid(BlockState state) {
        return state != null && state.isSolidRender();
    }

    private static int cells(int length, int step) {
        return (length + step - 1) / step;
    }
}
