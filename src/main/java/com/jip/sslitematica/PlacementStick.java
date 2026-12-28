package com.jip.sslitematica;

import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Rotation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A stick for placing a build by looking and going through its layers.
 * Right-click puts the build down or picks it up. Sneaking and clicking turns it while it is carried,
 * and changes the layer once it is down.
 */
public final class PlacementStick {
    /** Marks our stick, so normal sticks keep working as usual. */
    private static final CompoundTag MARK = new CompoundTag();
    /** Holding the button repeats every 4 ticks. Clicks this close count as one, so a long press doesn't undo itself. */
    private static final int CLICK_GAP = 5;
    /** Shorter, so you can click through the layers quickly. One click on a block can arrive twice, but at the same time. */
    private static final int LAYER_CLICK_GAP = 2;

    private static final Map<UUID, Integer> LAST_CLICK = new HashMap<>();

    static {
        MARK.putBoolean("sslitematica_stick", true);
    }

    private PlacementStick() {
    }

    static void register() {
        UseItemCallback.EVENT.register((player, level, hand) -> use(player, hand));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> use(player, hand));
        // Clicking with the stick never breaks blocks.
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) ->
                isHeldBy(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    static ItemStack create() {
        ItemStack stick = new ItemStack(Items.STICK);
        CustomData.set(DataComponents.CUSTOM_DATA, stick, MARK);
        stick.set(DataComponents.CUSTOM_NAME, plain("Blueprint stick", ChatFormatting.AQUA));
        stick.set(DataComponents.LORE, new ItemLore(List.of(
                plain("Look around to move the blueprint", ChatFormatting.GRAY),
                plain("Right-click: put down or pick up", ChatFormatting.GRAY),
                plain("Sneak + right-click: rotate, or next layer once it is down", ChatFormatting.GRAY),
                plain("Sneak + left-click: previous layer", ChatFormatting.GRAY))));
        stick.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stick.set(DataComponents.MAX_STACK_SIZE, 1);
        return stick;
    }

    static boolean isHeldBy(Player player) {
        CustomData data = player.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        return data != null && data.matchedBy(MARK);
    }

    static void forget(ServerPlayer player) {
        LAST_CLICK.remove(player.getUUID());
    }

    private static InteractionResult use(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || !isHeldBy(player) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        int gap = changesLayer(serverPlayer) ? LAYER_CLICK_GAP : CLICK_GAP;
        if (isNewClick(serverPlayer, gap)) click(serverPlayer);
        // Never PASS, or the click would also open the chest or door behind the ghosts.
        return InteractionResult.CONSUME;
    }

    /** Every left-click, also in the air. */
    public static void leftClick(ServerPlayer player) {
        // Counts every click, because holding the button on a block sends one each tick.
        if (!isHeldBy(player) || !isNewClick(player, LAYER_CLICK_GAP) || !changesLayer(player)) return;
        changeLayer(player, BlueprintCommand.get(player), -1);
    }

    private static boolean changesLayer(ServerPlayer player) {
        Blueprint blueprint = BlueprintCommand.get(player);
        return player.isShiftKeyDown() && blueprint != null && blueprint.placement() != null && !blueprint.isCarried();
    }

    private static boolean isNewClick(ServerPlayer player, int gap) {
        int now = player.level().getServer().getTickCount();
        Integer last = LAST_CLICK.put(player.getUUID(), now);
        return last == null || now - last >= gap;
    }

    private static void changeLayer(ServerPlayer player, Blueprint blueprint, int change) {
        if (blueprint.view() != View.LAYER) {
            player.sendOverlayMessage(Component.literal("Choose \"one layer\" in /blueprint to go through the layers"));
            return;
        }
        blueprint.change(player, placement -> placement.setLayer(placement.layer() + change));
        player.sendOverlayMessage(Component.literal(blueprint.layerProgress().toString()));
    }

    private static void click(ServerPlayer player) {
        Blueprint blueprint = BlueprintCommand.get(player);
        if (blueprint == null) {
            player.sendOverlayMessage(Component.literal("Load a blueprint first"));
        } else if (blueprint.placement() == null) {
            player.sendOverlayMessage(Component.literal("Look at a block to place the blueprint"));
        } else if (changesLayer(player)) {
            changeLayer(player, blueprint, 1);
        } else if (player.isShiftKeyDown()) {
            blueprint.change(player, placement -> placement.rotate(Rotation.CLOCKWISE_90));
        } else if (blueprint.isCarried()) {
            blueprint.putDown(player);
            player.sendOverlayMessage(Component.literal("Placed at " + blueprint.placement().origin().toShortString()));
        } else {
            blueprint.pickUp();
        }
    }

    private static Component plain(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(style -> style.withColor(color).withItalic(false));
    }
}
