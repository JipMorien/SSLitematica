package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One player's loaded schematic, and where they are putting it. */
final class Blueprint {
    /** How far away you can place a build by looking. */
    private static final double REACH = 40;

    private final Schematic schematic;
    /** Null until the player places the build or carries it somewhere. */
    private Placement placement;
    private ServerLevel level;
    private GhostRenderer renderer;
    /** Only there while the build moves along with the player's view. */
    private PlacementPreview preview;
    private boolean carried = true;
    /** Checkboxes in the material list that the player changed themselves. */
    private final Map<Item, Boolean> checkedByPlayer = new HashMap<>();
    /** The material list that is being counted or is open. Null if there is none. */
    private MaterialList materialList;

    Blueprint(Schematic schematic) {
        this.schematic = schematic;
    }

    Schematic schematic() {
        return schematic;
    }

    /** Null if the build isn't in the world yet. */
    Placement placement() {
        return placement;
    }

    ServerLevel level() {
        return level;
    }

    Map<Item, Boolean> checkedByPlayer() {
        return checkedByPlayer;
    }

    MaterialList materialList() {
        return materialList;
    }

    void setMaterialList(MaterialList list) {
        materialList = list;
    }

    /** Whether the build follows the player's view while they hold the stick. */
    boolean isCarried() {
        return carried;
    }

    /** Lets the build follow the player's view again. */
    void pickUp() {
        carried = true;
    }

    /** Fixes the build where it is now. */
    void putDown(ServerPlayer player) {
        carried = false;
        showInWorld(player);
    }

    /** Puts the lowest corner at a position. Keeps the rotation and layer if it was placed before. */
    void placeAt(ServerPlayer player, BlockPos origin) {
        if (placement == null) placement = new Placement(schematic, origin);
        else placement.moveTo(origin);
        level = player.level();
        putDown(player);
    }

    /** Changes the placement and shows the result straight away. */
    void change(ServerPlayer player, Consumer<Placement> change) {
        change.accept(placement);
        if (preview != null) showPreview(player);
        else showInWorld(player);
    }

    /** Call this every tick. Comparing with the world is more work, so ask for that less often. */
    void tick(ServerPlayer player, boolean holdsStick, boolean compare) {
        if (carried && holdsStick && !player.isDeadOrDying()) {
            followView(player);
        } else if (preview != null) {
            showInWorld(player);
        }
        if (compare && renderer != null) renderer.update(player);
        if (materialList != null) materialList.tick(player);
    }

    void hide() {
        if (preview != null) preview.hide();
        if (renderer != null) renderer.hide();
        preview = null;
        renderer = null;
    }

    private void followView(ServerPlayer player) {
        BlockPos target = lookedAt(player);
        // Looking at the sky leaves the build where it is.
        if (target == null) return;
        Vec3i size = placement == null ? schematic.size() : placement.size();
        BlockPos origin = target.offset(-size.getX() / 2, 0, -size.getZ() / 2);
        if (placement == null) placement = new Placement(schematic, origin);
        else if (!placement.origin().equals(origin)) placement.moveTo(origin);
        level = player.level();
        if (preview == null || !preview.isFor(player)) showPreview(player);
        else preview.update();
    }

    /** The empty spot against the block the player looks at, or null if they look at nothing. */
    private static BlockPos lookedAt(ServerPlayer player) {
        HitResult hit = player.pick(REACH, 1, false);
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        BlockHitResult block = (BlockHitResult) hit;
        // Grass and snow would be replaced, so the build goes in their place and not on top.
        if (player.level().getBlockState(block.getBlockPos()).canBeReplaced()) return block.getBlockPos();
        return block.getBlockPos().relative(block.getDirection());
    }

    private void showPreview(ServerPlayer player) {
        hide();
        preview = new PlacementPreview(placement, level, player);
    }

    private void showInWorld(ServerPlayer player) {
        hide();
        renderer = new GhostRenderer(placement, level);
        renderer.update(player);
    }
}
