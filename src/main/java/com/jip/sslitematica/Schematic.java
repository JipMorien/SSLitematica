package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.Collections;
import java.util.Map;

/** A loaded build. Positions are relative to its lowest corner; air is left out. */
public final class Schematic {
    private final String name;
    private final Vec3i size;
    private final BlockGrid blocks;

    public Schematic(String name, Vec3i size, Map<BlockPos, BlockState> blocks) {
        this.name = name;
        this.size = size;
        this.blocks = BlockGrid.of(size, blocks);
    }

    public String name() {
        return name;
    }

    public Vec3i size() {
        return size;
    }

    public Map<BlockPos, BlockState> blocks() {
        return Collections.unmodifiableMap(blocks);
    }

    BlockGrid grid() {
        return blocks;
    }

    /** How many of each item you need. */
    public Map<Item, Integer> materials() {
        return blocks.materials();
    }

    /** How many items it takes to place this block: 2 for a double slab, 0 for the second half of a door or bed. */
    static int itemCount(BlockState state) {
        if (state.getBlock().asItem() == Items.AIR) return 0;
        if (has(state, BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)) return 0;
        if (has(state, BlockStateProperties.BED_PART, BedPart.HEAD)) return 0;
        if (has(state, BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE)) return 2;
        for (IntegerProperty amount : BuildChecker.AMOUNTS) {
            if (state.hasProperty(amount)) return state.getValue(amount);
        }
        return 1;
    }

    private static <T extends Comparable<T>> boolean has(BlockState state, Property<T> property, T value) {
        return state.hasProperty(property) && state.getValue(property) == value;
    }
}
