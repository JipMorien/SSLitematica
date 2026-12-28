package com.jip.sslitematica;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockGridTest {
    private static final Vec3i SIZE = new Vec3i(37, 20, 50);

    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Clumps of a few kinds of blocks, so there is something to join. */
    static Map<BlockPos, BlockState> randomBlocks() {
        Random random = new Random(5);
        List<Block> kinds = List.of(Blocks.STONE, Blocks.DIRT, Blocks.GLASS);
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (int i = 0; i < 150; i++) {
            BlockState state = kinds.get(random.nextInt(kinds.size())).defaultBlockState();
            BlockPos from = new BlockPos(random.nextInt(37), random.nextInt(20), random.nextInt(50));
            BlockPos.betweenClosed(from, from.offset(random.nextInt(6), random.nextInt(4), random.nextInt(6))).forEach(pos -> {
                if (pos.getX() < 37 && pos.getY() < 20 && pos.getZ() < 50) blocks.put(pos.immutable(), state);
            });
        }
        return blocks;
    }

    @Test
    void givesBackWhatWasPutIn() {
        Map<BlockPos, BlockState> blocks = randomBlocks();
        BlockGrid grid = BlockGrid.of(SIZE, blocks);
        assertEquals(blocks.size(), grid.size());
        assertEquals(blocks, new HashMap<>(grid));
        assertNull(grid.get(-1, 0, 0));
        assertNull(grid.get(0, 20, 0));
    }

    @Test
    void countsEachBlockOnceWhenRegionsOverlap() {
        BlockGrid grid = new BlockGrid(new Vec3i(1, 2, 1));
        grid.set(0, 1, 0, Blocks.STONE.defaultBlockState());
        grid.set(0, 1, 0, Blocks.DIRT.defaultBlockState());
        assertEquals(1, grid.size());
        assertEquals(1, grid.placedByHand(1));
        assertEquals(0, grid.placedByHand(0));
        assertEquals(Map.of(Items.DIRT, 1), grid.materials());
    }

    /** Behind glass it can be seen. */
    @Test
    void onlyTheMiddleOfASolidCubeIsHidden() {
        BlockGrid cube = new BlockGrid(new Vec3i(3, 3, 3));
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 2, 2, 2)) cube.set(pos.getX(), pos.getY(), pos.getZ(), Blocks.STONE.defaultBlockState());
        assertTrue(cube.isHidden(1, 1, 1));
        assertFalse(cube.isHidden(1, 0, 1));
        cube.set(1, 2, 1, Blocks.GLASS.defaultBlockState());
        assertFalse(cube.isHidden(1, 1, 1));
    }
}
