package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Brightness;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Shows one player the edges of the whole build, so they can see how much room it takes. */
final class BuildOutline {
    private static final float THICKNESS = 0.1f;
    /** Displays normally disappear after 64 blocks, which is too close for big builds. */
    private static final float VIEW_RANGE = 8;

    private final Placement placement;
    private final ServerLevel level;
    private final ServerPlayer viewer;
    private final Vec3i size;
    private final ElementHolder holder = new ElementHolder();
    private final List<BlockDisplayElement> edges = new ArrayList<>();

    BuildOutline(Placement placement, ServerLevel level, ServerPlayer viewer) {
        this.placement = placement;
        this.level = level;
        this.viewer = viewer;
        size = placement.size();

        int x = size.getX();
        int y = size.getY();
        int z = size.getZ();
        // Four edges in each direction.
        for (int side = 0; side < 4; side++) {
            int first = side % 2;
            int second = side / 2;
            addEdge(new Vector3f(0, first * y, second * z), new Vector3f(x, 0, 0));
            addEdge(new Vector3f(first * x, 0, second * z), new Vector3f(0, y, 0));
            addEdge(new Vector3f(first * x, second * y, 0), new Vector3f(0, 0, z));
        }
        // Polymer drops holders without an attachment.
        new ManualAttachment(holder, level, this::corner);
        holder.startWatching(viewer);
    }

    /** Moves the outline to where the placement is now. */
    void update() {
        for (BlockDisplayElement edge : edges) {
            edge.setOverridePos(corner());
            // Polymer doesn't do this itself for a manual attachment. Sends nothing if the position is the same.
            edge.tick();
        }
    }

    /** False if it has to be made again: after respawning, changing dimension or a quarter turn. */
    boolean isFor(ServerPlayer player, Placement current) {
        return viewer == player && level == player.level() && placement == current && size.equals(current.size());
    }

    void hide() {
        holder.destroy();
    }

    private Vec3 corner() {
        return Vec3.atLowerCornerOf(placement.origin());
    }

    /** A stretched block, with its middle on the edge. */
    private void addEdge(Vector3f start, Vector3f length) {
        BlockDisplayElement edge = new BlockDisplayElement(Blocks.CONCRETE.lime().defaultBlockState());
        edge.setOverridePos(corner());
        edge.setTeleportDuration(PlacementPreview.GLIDE_TICKS);
        edge.setScale(length.add(THICKNESS, THICKNESS, THICKNESS));
        edge.setTranslation(start.sub(THICKNESS / 2, THICKNESS / 2, THICKNESS / 2));
        edge.setBrightness(Brightness.FULL_BRIGHT);
        edge.setViewRange(VIEW_RANGE);
        edges.add(edge);
        holder.addElement(edge);
    }
}
