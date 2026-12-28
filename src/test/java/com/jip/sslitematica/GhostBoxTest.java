package com.jip.sslitematica;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GhostBoxTest {
    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** All blocks the boxes show. Fails if two boxes overlap. */
    private static Map<BlockPos, BlockState> unpack(List<GhostBox> boxes) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (GhostBox box : boxes) {
            for (BlockPos pos : BlockPos.betweenClosed(box.from(), box.to())) assertNull(result.put(pos.immutable(), box.state()));
        }
        return result;
    }

    @Test
    void joiningShowsExactlyTheSameBlocks() {
        Map<BlockPos, BlockState> blocks = BlockGridTest.randomBlocks();
        List<GhostBox> boxes = GhostBox.join(blocks, false);
        assertEquals(blocks, unpack(boxes));
        assertTrue(boxes.size() < blocks.size() / 3, boxes.size() + " boxes");
    }

    @Test
    void coarseVersionLeavesNothingOut() {
        Map<BlockPos, BlockState> blocks = BlockGridTest.randomBlocks();
        assertTrue(unpack(GhostBox.joinCoarse(blocks, false, 4, 0, 19)).keySet().containsAll(blocks.keySet()));
    }

    @Test
    void coarseLayerStaysOneBlockHigh() {
        Map<BlockPos, BlockState> layer = Map.of(new BlockPos(-3, 7, 5), Blocks.STONE.defaultBlockState());
        assertEquals(List.of(new GhostBox(new BlockPos(-4, 7, 4), new BlockPos(-1, 7, 7), Blocks.STONE.defaultBlockState(), false)),
                GhostBox.joinCoarse(layer, false, 4, 7, 7));
    }

    @Test
    void smallBuildIsCarriedBlockByBlock() {
        Schematic small = new Schematic("small", new Vec3i(5, 2, 5), Map.of(
                new BlockPos(0, 1, 0), Blocks.STONE.defaultBlockState(), new BlockPos(1, 1, 0), Blocks.STONE.defaultBlockState()));
        assertEquals(2, GhostBox.forCarrying(small, View.WHOLE, 0).size());
        assertEquals(small.blocks(), unpack(GhostBox.forCarrying(small, View.LAYER, 1)));
        assertEquals(List.of(), GhostBox.forCarrying(small, View.OUTLINE, 0));
    }

    /** Two kinds of blocks mixed so that hardly anything can be joined. */
    @Test
    void hugeBuildStaysWithinTheLimitAndInsideItsSize() {
        BlockGrid grid = new BlockGrid(new Vec3i(201, 101, 201));
        for (int x = 0; x < 201; x++) {
            for (int y = 0; y < 101; y++) {
                for (int z = 0; z < 201; z++) {
                    grid.set(x, y, z, (x * 31 + y * 17 + z * 7) % 5 == 0 ? Blocks.STONE.defaultBlockState() : Blocks.DIRT.defaultBlockState());
                }
            }
        }
        List<GhostBox> boxes = GhostBox.forCarrying(new Schematic("huge", new Vec3i(201, 101, 201), grid), View.WHOLE, 0);
        assertTrue(!boxes.isEmpty() && boxes.size() <= 4_000, boxes.size() + " boxes");
        for (GhostBox box : boxes) {
            assertTrue(box.to().getX() <= 200 && box.to().getY() <= 100 && box.to().getZ() <= 200, box.toString());
        }
    }
}
