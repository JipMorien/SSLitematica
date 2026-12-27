package com.jip.sslitematica;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.input.BooleanInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The material list as a window with checkboxes: checkbox, picture, amount, name.
 * An item starts checked when the player has enough of it, counting blocks already placed. They can change every
 * checkbox, and that choice is remembered when the window closes.
 */
public final class MaterialList {
    private static final Identifier DONE = SSLitematica.id("materials_done");
    private static final Identifier REFRESH = SSLitematica.id("materials_refresh");
    private static final String INPUT = "item_";
    private static final int BUTTON_WIDTH = 150;
    /** Big builds are compared with the world over several ticks, so opening the list doesn't cause lag. */
    private static final int BLOCKS_PER_TICK = 8_000;

    private final Blueprint blueprint;
    private final List<Row> rows = new ArrayList<>();
    private final Map<Item, Integer> placed = new HashMap<>();
    private final Iterator<Map.Entry<BlockPos, BlockState>> uncheckedBlocks;
    private boolean shown;

    /** One material. "Enough" is what we worked out, before the player's own choice. */
    private record Row(Item item, int needed, int missing) {
        private boolean enough() {
            return missing == 0;
        }
    }

    private MaterialList(Blueprint blueprint) {
        this.blueprint = blueprint;
        uncheckedBlocks = blueprint.schematic().blocks().entrySet().iterator();
    }

    static void open(ServerPlayer player, Blueprint blueprint) {
        MaterialList list = new MaterialList(blueprint);
        blueprint.setMaterialList(list);
        list.tick(player);
    }

    /** Call this every tick: it shows the window once all blocks have been counted. */
    void tick(ServerPlayer player) {
        if (shown) return;
        countPlacedBlocks();
        if (blueprint.placement() != null && uncheckedBlocks.hasNext()) return;
        shown = true;
        blueprint.schematic().materials().entrySet().stream()
                .sorted(Map.Entry.<Item, Integer>comparingByValue().reversed())
                .forEach(entry -> rows.add(createRow(player, entry.getKey(), entry.getValue())));
        player.openDialog(Holder.direct(createDialog()));
    }

    /** Both buttons and Esc send all checkboxes. This comes from the player's game, so it may contain anything. */
    public static void onAnswer(ServerPlayer player, Identifier button, Optional<Tag> answer) {
        if (!button.equals(DONE) && !button.equals(REFRESH)) return;
        Blueprint blueprint = BlueprintCommand.get(player);
        // Null if the player loaded something else or cleared it in the meantime.
        if (blueprint == null || blueprint.materialList() == null || !blueprint.materialList().shown) return;
        if (answer.orElse(null) instanceof CompoundTag checkboxes) blueprint.materialList().save(checkboxes);
        blueprint.setMaterialList(null);
        if (button.equals(REFRESH)) open(player, blueprint);
    }

    /** Only remembers checkboxes that differ from what we worked out, so the others keep following the inventory. */
    private void save(CompoundTag checkboxes) {
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            Optional<Boolean> checked = checkboxes.getBoolean(INPUT + i);
            if (checked.isEmpty()) continue;
            if (checked.get() == row.enough()) blueprint.checkedByPlayer().remove(row.item);
            else blueprint.checkedByPlayer().put(row.item, checked.get());
        }
    }

    private void countPlacedBlocks() {
        Placement placement = blueprint.placement();
        if (placement == null) return;
        for (int i = 0; i < BLOCKS_PER_TICK && uncheckedBlocks.hasNext(); i++) {
            Map.Entry<BlockPos, BlockState> block = uncheckedBlocks.next();
            BlockPos pos = placement.toWorld(block.getKey());
            LevelChunk chunk = blueprint.level().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) continue;
            BlockState expected = block.getValue().rotate(placement.rotation());
            int count = Schematic.itemCount(expected);
            if (count > 0 && BuildChecker.check(expected, chunk.getBlockState(pos)) == BuildChecker.Result.CORRECT) {
                placed.merge(expected.getBlock().asItem(), count, Integer::sum);
            }
        }
    }

    private Row createRow(ServerPlayer player, Item item, int needed) {
        int had = placed.getOrDefault(item, 0) + player.getInventory().countItem(item);
        return new Row(item, needed, Math.max(0, needed - had));
    }

    private boolean isChecked(Row row) {
        return blueprint.checkedByPlayer().getOrDefault(row.item, row.enough());
    }

    private ConfirmationDialog createDialog() {
        int widestAmount = rows.stream().mapToInt(row -> TextWidth.of(amount(row))).max().orElse(0);
        int widestName = rows.stream().mapToInt(row -> TextWidth.of(name(row))).max().orElse(0);
        int widestNote = rows.stream().mapToInt(row -> TextWidth.of(note(row))).max().orElse(0);
        List<Input> inputs = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            inputs.add(new Input(INPUT + i, new BooleanInput(
                    createLabel(row, widestAmount, widestName, widestNote), isChecked(row), "true", "false")));
        }

        long done = rows.stream().filter(this::isChecked).count();
        Component title = Component.literal(blueprint.schematic().name() + ": " + done + " of " + rows.size() + " materials ready");
        CommonDialogData data = new CommonDialogData(title, Optional.empty(), true, false, DialogAction.CLOSE, List.of(), inputs);
        // The game also uses the second button for Esc.
        return new ConfirmationDialog(data, button("Check inventory again", REFRESH), button("Done", DONE));
    }

    /** Picture, amount and name in columns, then how many are still missing if the player has only some. */
    private Component createLabel(Row row, int widestAmount, int widestName, int widestNote) {
        MutableComponent name = Component.literal(name(row));
        MutableComponent amount = Component.literal(amount(row));
        if (isChecked(row)) {
            name.withStyle(ChatFormatting.GRAY, ChatFormatting.STRIKETHROUGH);
            amount.withStyle(ChatFormatting.GRAY);
        }
        return Component.empty()
                .append(ItemPictures.of(row.item)).append("  ")
                .append(amount).append(TextWidth.padding(TextWidth.of(amount(row)), widestAmount))
                .append(name).append(TextWidth.padding(TextWidth.of(name(row)), widestName))
                .append(Component.literal(note(row)).withStyle(ChatFormatting.YELLOW))
                .append(TextWidth.padding(TextWidth.of(note(row)), widestNote));
    }

    private static String amount(Row row) {
        return String.valueOf(row.needed);
    }

    /** In English for everyone: the server can't know how wide a name is in the player's own language. */
    private static String name(Row row) {
        return row.item.getName(row.item.getDefaultInstance()).getString();
    }

    private String note(Row row) {
        return isChecked(row) || row.enough() || row.missing == row.needed ? "" : row.missing + " to go";
    }

    private static ActionButton button(String text, Identifier id) {
        return new ActionButton(new CommonButtonData(Component.literal(text), BUTTON_WIDTH),
                Optional.of(new CustomAll(id, Optional.empty())));
    }
}
