package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A schematic put somewhere in the world.
 * The origin is always the lowest corner, so rotating turns the build in place instead of swinging it around.
 */
public final class Placement {
    private final Schematic schematic;
    private BlockPos origin;
    private Rotation rotation = Rotation.NONE;
    private int layer;

    public Placement(Schematic schematic, BlockPos origin) {
        this.schematic = schematic;
        moveTo(origin);
    }

    public Schematic schematic() {
        return schematic;
    }

    public BlockPos origin() {
        return origin;
    }

    public Rotation rotation() {
        return rotation;
    }

    /** The layer being built, where 0 is the bottom. */
    public int layer() {
        return layer;
    }

    public void moveTo(BlockPos newOrigin) {
        origin = newOrigin.immutable();
    }

    /** Turns the build further from how it stands now. */
    public void rotate(Rotation turn) {
        rotation = rotation.getRotated(turn);
    }

    /** Goes to a layer, or to the nearest one if the build doesn't have it. */
    public void setLayer(int newLayer) {
        layer = Math.clamp(newLayer, 0, schematic.size().getY() - 1);
    }

    /** The size as it stands in the world: a quarter turn swaps x and z. */
    public Vec3i size() {
        Vec3i size = schematic.size();
        return isQuarterTurn() ? new Vec3i(size.getZ(), size.getY(), size.getX()) : size;
    }

    /** Converts a schematic position to a world position. */
    public BlockPos toWorld(BlockPos schematicPos) {
        // Minecraft rotates around 0,0,0, which makes some coordinates negative. Shift those back.
        int shiftX = rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.CLOCKWISE_180 ? size().getX() - 1 : 0;
        int shiftZ = rotation == Rotation.COUNTERCLOCKWISE_90 || rotation == Rotation.CLOCKWISE_180 ? size().getZ() - 1 : 0;
        return schematicPos.rotate(rotation).offset(shiftX, 0, shiftZ).offset(origin);
    }

    /** What should be in the world on the current layer: world positions and rotated blocks. */
    public Map<BlockPos, BlockState> layerBlocks() {
        Map<BlockPos, BlockState> result = new HashMap<>();
        schematic.layer(layer).forEach((pos, state) -> result.put(toWorld(pos), state.rotate(rotation)));
        return result;
    }

    /** The part of one chunk that the current layer covers, air included. Empty if they don't overlap. */
    public List<BlockPos> layerArea(ChunkPos chunk) {
        List<BlockPos> result = new ArrayList<>();
        int endX = Math.min(chunk.getMaxBlockX() + 1, origin.getX() + size().getX());
        int endZ = Math.min(chunk.getMaxBlockZ() + 1, origin.getZ() + size().getZ());
        for (int x = Math.max(chunk.getMinBlockX(), origin.getX()); x < endX; x++) {
            for (int z = Math.max(chunk.getMinBlockZ(), origin.getZ()); z < endZ; z++) {
                result.add(new BlockPos(x, origin.getY() + layer, z));
            }
        }
        return result;
    }

    private boolean isQuarterTurn() {
        return rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
    }
}
