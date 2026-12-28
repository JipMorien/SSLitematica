package com.jip.sslitematica;

import com.jip.sslitematica.BuildChecker.Result;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BuildCheckerTest {
    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void assertCheck(Result result, BlockState expected, BlockState found) {
        assertEquals(result, BuildChecker.check(expected, found), "expected " + expected + ", found " + found);
    }

    @Test
    void replaceableBlocksCountAsEmpty() {
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (var block : new Block[]{
                Blocks.AIR, Blocks.CAVE_AIR, Blocks.SHORT_GRASS, Blocks.SNOW, Blocks.WATER}) {
            assertCheck(Result.MISSING, stone, block.defaultBlockState());
        }
    }

    @Test
    void sameBlockIsCorrectAndOtherBlockIsWrong() {
        BlockState stone = Blocks.STONE.defaultBlockState();
        assertCheck(Result.CORRECT, stone, stone);
        assertCheck(Result.WRONG, stone, Blocks.DIRT.defaultBlockState());
    }

    @Test
    void replaceableBlockThatBelongsThereIsCorrect() {
        BlockState water = Blocks.WATER.defaultBlockState();
        assertCheck(Result.CORRECT, water, water);
    }

    @Test
    void blockFacingTheWrongWayIsWrong() {
        BlockState stair = Blocks.OAK_STAIRS.defaultBlockState();
        assertCheck(Result.WRONG, stair.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH),
                stair.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        BlockState log = Blocks.OAK_LOG.defaultBlockState();
        assertCheck(Result.WRONG, log.setValue(BlockStateProperties.AXIS, Direction.Axis.Y),
                log.setValue(BlockStateProperties.AXIS, Direction.Axis.X));
    }

    @Test
    void ignoresWhatNeighboursAndUseChange() {
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        assertCheck(Result.CORRECT, fence.setValue(BlockStateProperties.NORTH, true), fence);
        BlockState stair = Blocks.OAK_STAIRS.defaultBlockState();
        assertCheck(Result.CORRECT, stair.setValue(BlockStateProperties.STAIRS_SHAPE, StairsShape.INNER_LEFT), stair);
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();
        assertCheck(Result.CORRECT, door, door.setValue(BlockStateProperties.OPEN, true));
    }

    @Test
    void halfFinishedBlocksAreMissing() {
        BlockState slab = Blocks.OAK_SLAB.defaultBlockState();
        assertCheck(Result.MISSING, slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE), slab);
        assertCheck(Result.WRONG, slab, slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP));
        BlockState candle = Blocks.CANDLE.defaultBlockState();
        assertCheck(Result.MISSING, candle.setValue(BlockStateProperties.CANDLES, 3), candle);
        assertCheck(Result.WRONG, candle, candle.setValue(BlockStateProperties.CANDLES, 3));
    }

    @Test
    void blockWhereTheBuildHasAirIsExtra() {
        BlockState air = Blocks.AIR.defaultBlockState();
        assertEquals(Result.EXTRA, BuildChecker.check(air, Blocks.STONE.defaultBlockState()));
        assertEquals(Result.CORRECT, BuildChecker.check(air, air));
        assertEquals(Result.CORRECT, BuildChecker.check(air, Blocks.SHORT_GRASS.defaultBlockState()));
        assertEquals(Result.CORRECT, BuildChecker.check(air, Blocks.WATER.defaultBlockState()));
    }

    @Test
    void grassMayGrowOverDirt() {
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        assertEquals(Result.CORRECT, BuildChecker.check(dirt, grass));
        assertEquals(Result.WRONG, BuildChecker.check(grass, dirt));
    }
}
