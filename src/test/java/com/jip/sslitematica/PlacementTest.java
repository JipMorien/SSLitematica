package com.jip.sslitematica;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementTest {
    private static final BlockPos ORIGIN = new BlockPos(100, 64, -200);

    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** 3 wide, 2 high, 5 deep, with a west-facing stair at 0,0,0. */
    private static Placement small() {
        BlockState stair = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST);
        return new Placement(new Schematic("small", new Vec3i(3, 2, 5), Map.of(
                BlockPos.ZERO, stair,
                new BlockPos(2, 1, 4), Blocks.STONE.defaultBlockState())), ORIGIN);
    }

    @Test
    void placesWithoutRotation() {
        assertEquals(ORIGIN.offset(2, 1, 4), small().toWorld(new BlockPos(2, 1, 4)));
    }

    @Test
    void clockwiseMovesNorthWestCornerToNorthEast() {
        Placement placement = small();
        placement.rotate(Rotation.CLOCKWISE_90);
        assertEquals(new Vec3i(5, 2, 3), placement.size());
        assertEquals(ORIGIN.offset(4, 0, 0), placement.toWorld(BlockPos.ZERO));
    }

    @Test
    void halfTurnMovesNorthWestCornerToSouthEast() {
        Placement placement = small();
        placement.rotate(Rotation.CLOCKWISE_180);
        assertEquals(new Vec3i(3, 2, 5), placement.size());
        assertEquals(ORIGIN.offset(2, 0, 4), placement.toWorld(BlockPos.ZERO));
    }

    @Test
    void counterclockwiseMovesNorthWestCornerToSouthWest() {
        Placement placement = small();
        placement.rotate(Rotation.COUNTERCLOCKWISE_90);
        assertEquals(new Vec3i(5, 2, 3), placement.size());
        assertEquals(ORIGIN.offset(0, 0, 2), placement.toWorld(BlockPos.ZERO));
    }

    @Test
    void turnsAddUp() {
        Placement placement = small();
        for (int i = 0; i < 3; i++) placement.rotate(Rotation.CLOCKWISE_90);
        assertEquals(Rotation.COUNTERCLOCKWISE_90, placement.rotation());
        placement.rotate(Rotation.CLOCKWISE_90);
        assertEquals(Rotation.NONE, placement.rotation());
    }

    @Test
    void rotatesBlocksToo() {
        Placement placement = small();
        placement.rotate(Rotation.CLOCKWISE_90);
        assertEquals(Direction.NORTH,
                placement.layerBlocks().get(ORIGIN.offset(4, 0, 0)).getValue(StairBlock.FACING));
    }

    @Test
    void showsOnlyTheCurrentLayer() {
        Placement placement = small();
        placement.setLayer(1);
        assertEquals(Map.of(ORIGIN.offset(2, 1, 4), Blocks.STONE.defaultBlockState()), placement.layerBlocks());
    }

    @Test
    void keepsLayerInsideTheBuild() {
        Placement placement = small();
        placement.setLayer(99);
        assertEquals(1, placement.layer());
        placement.setLayer(-1);
        assertEquals(0, placement.layer());
    }

    @Test
    void remembersOriginWhenTheGivenPositionChanges() {
        BlockPos.MutableBlockPos moving = ORIGIN.mutable();
        Placement placement = small();
        placement.moveTo(moving);
        moving.set(0, 0, 0);
        assertEquals(ORIGIN, placement.origin());
    }

    @Test
    void wizardTowerStaysCompleteAndLaddersStayOnTheirWall() throws IOException {
        Schematic tower = LitematicReader.read(Path.of("src/test/resources"), "wizard-tower.litematic");
        for (Rotation turn : Rotation.values()) checkTower(tower, turn);
    }

    private static void checkTower(Schematic tower, Rotation turn) {
        Placement placement = new Placement(tower, ORIGIN);
        placement.rotate(turn);

        Map<BlockPos, BlockState> world = new HashMap<>();
        for (int y = 0; y < tower.size().getY(); y++) {
            placement.setLayer(y);
            world.putAll(placement.layerBlocks());
        }

        assertEquals(1004, world.size());
        BlockPos end = ORIGIN.offset(placement.size());
        int ladders = 0;
        for (Map.Entry<BlockPos, BlockState> entry : world.entrySet()) {
            BlockPos pos = entry.getKey();
            assertTrue(pos.getX() >= ORIGIN.getX() && pos.getX() < end.getX(), pos.toString());
            assertTrue(pos.getY() >= ORIGIN.getY() && pos.getY() < end.getY(), pos.toString());
            assertTrue(pos.getZ() >= ORIGIN.getZ() && pos.getZ() < end.getZ(), pos.toString());

            if (entry.getValue().is(Blocks.LADDER)) {
                ladders++;
                BlockPos wall = pos.relative(entry.getValue().getValue(LadderBlock.FACING).getOpposite());
                assertTrue(world.containsKey(wall), "No wall behind the ladder at " + pos);
                assertFalse(world.get(wall).is(Blocks.LADDER));
            }
        }
        assertTrue(ladders > 0);
    }

    @Test
    void layerAreaCoversWholeLayerOnce() {
        Placement placement = small();
        placement.rotate(Rotation.CLOCKWISE_90);
        placement.setLayer(1);
        Set<BlockPos> all = new HashSet<>();
        int count = 0;
        for (int x = 5; x <= 7; x++) {
            for (int z = -14; z <= -11; z++) {
                List<BlockPos> area = placement.layerArea(new ChunkPos(x, z));
                all.addAll(area);
                count += area.size();
            }
        }
        assertEquals(15, count);
        assertEquals(15, all.size());
        assertTrue(all.contains(ORIGIN.offset(4, 1, 2)));
        assertTrue(all.containsAll(placement.layerBlocks().keySet()));
    }
}
