package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.HashMap;
import java.util.Map;

/** A loaded build. Positions are relative to its lowest corner; air is left out. */
public record Schematic(String name, Vec3i size, Map<BlockPos, BlockState> blocks) {

    public Schematic {
        blocks = Map.copyOf(blocks);
    }

    /** All blocks at one height, where 0 is the bottom layer. */
    public Map<BlockPos, BlockState> layer(int y) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        blocks.forEach((pos, state) -> {
            if (pos.getY() == y) result.put(pos, state);
        });
        return result;
    }

    /** How many of each item you need. */
    public Map<Item, Integer> materials() {
        Map<Item, Integer> result = new HashMap<>();
        for (BlockState state : blocks.values()) {
            Item item = state.getBlock().asItem();
            if (item == Items.AIR || isUpperHalf(state)) continue;
            result.merge(item, 1, Integer::sum);
        }
        return result;
    }

    /** Doors and tall plants take two blocks but only one item. */
    private static boolean isUpperHalf(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
    }
}
