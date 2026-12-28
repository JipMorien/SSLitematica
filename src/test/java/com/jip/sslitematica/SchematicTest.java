package com.jip.sslitematica;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class SchematicTest {
    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Schematic of(BlockState... states) {
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (int y = 0; y < states.length; y++) blocks.put(new BlockPos(0, y, 0), states[y]);
        return new Schematic("test", new Vec3i(1, states.length, 1), blocks);
    }

    @Test
    void doorTakesOneItem() {
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();
        assertEquals(Map.of(Items.OAK_DOOR, 1), of(
                door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER),
                door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)).materials());
    }

    @Test
    void bedTakesOneItem() {
        BlockState bed = Blocks.BED.red().defaultBlockState();
        assertEquals(Map.of(bed.getBlock().asItem(), 1), of(
                bed.setValue(BlockStateProperties.BED_PART, BedPart.FOOT),
                bed.setValue(BlockStateProperties.BED_PART, BedPart.HEAD)).materials());
    }

    @Test
    void doubleSlabAndCandlesTakeSeveralItems() {
        assertEquals(Map.of(Items.OAK_SLAB, 3, Items.CANDLE, 4), of(
                Blocks.OAK_SLAB.defaultBlockState(),
                Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE),
                Blocks.CANDLE.defaultBlockState().setValue(BlockStateProperties.CANDLES, 4)).materials());
    }

    @Test
    void blocksWithoutAnItemAreLeftOut() {
        assertEquals(Map.of(Items.STONE, 1), of(
                Blocks.WATER.defaultBlockState(), Blocks.STONE.defaultBlockState()).materials());
    }

    @Test
    void bigBuildLoadsQuickly() {
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 99, 29, 99)) blocks.put(pos.immutable(), Blocks.STONE.defaultBlockState());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> new Schematic("big", new Vec3i(100, 30, 100), blocks));
    }

}
