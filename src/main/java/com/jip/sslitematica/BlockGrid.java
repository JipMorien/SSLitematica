package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * All blocks of a build, stored like Minecraft does: in cubes of 16, with a number per block.
 * That takes about 2 bytes per block, where a normal map takes around 100, so builds with millions of blocks fit.
 * Don't change it anymore once it is shared with other threads.
 */
final class BlockGrid extends AbstractMap<BlockPos, BlockState> {
    private static final int SECTION = 16;

    private final Vec3i size;
    private final int sectionsX;
    private final int sectionsZ;
    /** Null where there is only air. */
    private final char[][] sections;
    /** The state for each number. Number 0 is air. */
    private final List<BlockState> palette = new ArrayList<>();
    private final Map<BlockState, Character> numbers = new IdentityHashMap<>();
    private final List<Integer> counts = new ArrayList<>();
    /** For each layer, how many blocks a player has to place. */
    private final int[] placedByHand;
    private int total;

    BlockGrid(Vec3i size) {
        this.size = size;
        sectionsX = sectionCount(size.getX());
        sectionsZ = sectionCount(size.getZ());
        sections = new char[Math.multiplyExact(sectionsX * sectionsZ, sectionCount(size.getY()))][];
        placedByHand = new int[size.getY()];
        palette.add(null);
        counts.add(0);
    }

    static BlockGrid of(Vec3i size, Map<BlockPos, BlockState> blocks) {
        if (blocks instanceof BlockGrid grid) return grid;
        BlockGrid grid = new BlockGrid(size);
        blocks.forEach((pos, state) -> grid.set(pos.getX(), pos.getY(), pos.getZ(), state));
        return grid;
    }

    /** The position has to be inside the build. */
    void set(int x, int y, int z, BlockState state) {
        int index = sectionIndex(x, y, z);
        if (sections[index] == null) sections[index] = new char[SECTION * SECTION * SECTION];
        int cell = cellIndex(x, y, z);
        count(sections[index][cell], y, -1);
        char number = numbers.computeIfAbsent(state, newState -> {
            palette.add(newState);
            counts.add(0);
            return (char) (palette.size() - 1);
        });
        sections[index][cell] = number;
        count(number, y, 1);
    }

    /** Null for air and for positions outside the build. */
    BlockState get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= size.getX() || y >= size.getY() || z >= size.getZ()) return null;
        char[] section = sections[sectionIndex(x, y, z)];
        return section == null ? null : palette.get(section[cellIndex(x, y, z)]);
    }

    /** Quick check for skipping 16 blocks at once. */
    boolean isEmptySection(int x, int y, int z) {
        return sections[sectionIndex(x, y, z)] == null;
    }

    /** True if there are solid blocks on all sides, so nobody can see it. */
    boolean isHidden(int x, int y, int z) {
        return isSolid(x, y + 1, z) && isSolid(x, y - 1, z) && isSolid(x + 1, y, z) && isSolid(x - 1, y, z)
                && isSolid(x, y, z + 1) && isSolid(x, y, z - 1);
    }

    int placedByHand(int layer) {
        return placedByHand[layer];
    }

    /** How many of each item you need. */
    Map<Item, Integer> materials() {
        Map<Item, Integer> result = new HashMap<>();
        for (int i = 1; i < palette.size(); i++) {
            int items = Schematic.itemCount(palette.get(i)) * counts.get(i);
            if (items > 0) result.merge(palette.get(i).getBlock().asItem(), items, Integer::sum);
        }
        return result;
    }

    @Override
    public BlockState get(Object key) {
        return key instanceof BlockPos pos ? get(pos.getX(), pos.getY(), pos.getZ()) : null;
    }

    @Override
    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    @Override
    public int size() {
        return total;
    }

    @Override
    public Set<Entry<BlockPos, BlockState>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<BlockPos, BlockState>> iterator() {
                return new Blocks();
            }

            @Override
            public int size() {
                return total;
            }
        };
    }

    private boolean isSolid(int x, int y, int z) {
        BlockState state = get(x, y, z);
        return state != null && state.isSolidRender();
    }

    private void count(char number, int y, int change) {
        if (number == 0) return;
        total += change;
        counts.set(number, counts.get(number) + change);
        if (Schematic.itemCount(palette.get(number)) > 0) placedByHand[y] += change;
    }

    private static int sectionCount(int length) {
        return (length + SECTION - 1) / SECTION;
    }

    private int sectionIndex(int x, int y, int z) {
        return ((y >> 4) * sectionsZ + (z >> 4)) * sectionsX + (x >> 4);
    }

    private static int cellIndex(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    /** Goes over all blocks, section by section. */
    private final class Blocks implements Iterator<Entry<BlockPos, BlockState>> {
        private int section;
        private int cell = -1;

        private Blocks() {
            findNext();
        }

        private void findNext() {
            cell++;
            for (; section < sections.length; section++, cell = 0) {
                if (sections[section] == null) continue;
                for (; cell < sections[section].length; cell++) {
                    if (sections[section][cell] != 0) return;
                }
            }
        }

        @Override
        public boolean hasNext() {
            return section < sections.length;
        }

        @Override
        public Entry<BlockPos, BlockState> next() {
            if (!hasNext()) throw new NoSuchElementException();
            int x = section % sectionsX * SECTION + (cell & 15);
            int z = section / sectionsX % sectionsZ * SECTION + (cell >> 4 & 15);
            int y = section / sectionsX / sectionsZ * SECTION + (cell >> 8);
            Entry<BlockPos, BlockState> result = Map.entry(new BlockPos(x, y, z), palette.get(sections[section][cell]));
            findNext();
            return result;
        }
    }
}
