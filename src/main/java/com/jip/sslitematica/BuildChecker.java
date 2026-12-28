package com.jip.sslitematica;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.List;

/** Compares a block in the world with the block the build needs there. */
public final class BuildChecker {
    public enum Result {
        MISSING, CORRECT, WRONG,
        /** There is a block where the build has air. */
        EXTRA
    }

    /**
     * What a player decides when placing a block. Other properties are ignored, because they follow from
     * neighbours or use: fence connections, stair corners, open doors, redstone power and so on.
     */
    private static final List<Property<?>> CHOSEN_BY_PLAYER = List.of(
            BlockStateProperties.FACING,
            BlockStateProperties.FACING_HOPPER,
            BlockStateProperties.HORIZONTAL_FACING,
            BlockStateProperties.VERTICAL_DIRECTION,
            BlockStateProperties.AXIS,
            BlockStateProperties.HORIZONTAL_AXIS,
            BlockStateProperties.ORIENTATION,
            BlockStateProperties.ROTATION_16,
            BlockStateProperties.ATTACH_FACE,
            BlockStateProperties.HANGING,
            BlockStateProperties.HALF,
            BlockStateProperties.SLAB_TYPE,
            BlockStateProperties.DOUBLE_BLOCK_HALF,
            BlockStateProperties.DOOR_HINGE,
            BlockStateProperties.BED_PART);

    /** Blocks that you add to one at a time. Too few means unfinished, not wrong. */
    static final List<IntegerProperty> AMOUNTS = List.of(
            BlockStateProperties.LAYERS,
            BlockStateProperties.CANDLES,
            BlockStateProperties.PICKLES,
            BlockStateProperties.EGGS,
            BlockStateProperties.FLOWER_AMOUNT,
            BlockStateProperties.SEGMENT_AMOUNT);

    private BuildChecker() {
    }

    public static Result check(BlockState expected, BlockState found) {
        if (expected.isAir()) return isEmpty(found) ? Result.CORRECT : Result.EXTRA;
        if (expected == found) return Result.CORRECT;
        // Grass grows over dirt by itself.
        if (expected.is(Blocks.DIRT) && found.is(Blocks.GRASS_BLOCK)) return Result.CORRECT;
        if (!found.is(expected.getBlock())) {
            return isEmpty(found) ? Result.MISSING : Result.WRONG;
        }
        if (isHalfOfDoubleSlab(expected, found)) return Result.MISSING;
        for (Property<?> property : CHOSEN_BY_PLAYER) {
            if (expected.hasProperty(property) && !expected.getValue(property).equals(found.getValue(property))) {
                return Result.WRONG;
            }
        }
        for (IntegerProperty amount : AMOUNTS) {
            if (!expected.hasProperty(amount)) continue;
            int difference = found.getValue(amount) - expected.getValue(amount);
            if (difference != 0) return difference < 0 ? Result.MISSING : Result.WRONG;
        }
        return Result.CORRECT;
    }

    /** Grass, snow, water and other blocks you can build straight over count as empty. */
    private static boolean isEmpty(BlockState found) {
        return found.isAir() || found.canBeReplaced();
    }

    private static boolean isHalfOfDoubleSlab(BlockState expected, BlockState found) {
        return expected.hasProperty(BlockStateProperties.SLAB_TYPE)
                && expected.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE
                && found.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE;
    }
}
