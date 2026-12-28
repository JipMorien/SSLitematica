package com.jip.sslitematica;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.ItemBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The material list as a window. Every row has a picture, a checkbox, how many the player has out of how many the
 * build needs, and the name. An item starts checked when the player has enough of it, counting blocks already placed.
 * Clicking a row changes its checkbox, and that choice is remembered.
 */
public final class MaterialList {
    private static final Identifier CLICK_ROW = SSLitematica.id("materials_row");
    private static final Identifier CLICK_PAGE = SSLitematica.id("materials_page");
    private static final Identifier REFRESH = SSLitematica.id("materials_refresh");
    private static final Identifier DONE = SSLitematica.id("materials_done");

    /** The window jumps to the top after a click, so pages are short enough to need little scrolling. */
    private static final int ROWS_PER_PAGE = 14;
    private static final int PICTURE_SIZE = 16;
    /** Both checkbox symbols are this wide. */
    private static final int CHECKBOX_WIDTH = 10;
    private static final int COLUMN_GAP = 10;
    /** Minecraft keeps 4 pixels free on both sides of the text. */
    private static final int TEXT_MARGIN = 8;
    private static final int BUTTON_WIDTH = 150;
    /** Big builds are compared with the world over several ticks, so opening the list doesn't cause lag. */
    private static final long NANOS_PER_TICK = 8_000_000;
    private static final int BLOCKS_PER_STEP = 500;

    private final Blueprint blueprint;
    private final List<Row> rows = new ArrayList<>();
    private final Map<Item, Integer> placed = new HashMap<>();
    private final Iterator<Map.Entry<BlockPos, BlockState>> uncheckedBlocks;
    private int page;
    private boolean shown;

    private record Row(Item item, int needed, int placed, int carried) {
        private int had() {
            return placed + carried;
        }

        private boolean enough() {
            return had() >= needed;
        }
    }

    private MaterialList(Blueprint blueprint, int page) {
        this.blueprint = blueprint;
        this.page = page;
        uncheckedBlocks = blueprint.schematic().blocks().entrySet().iterator();
    }

    static void open(ServerPlayer player, Blueprint blueprint) {
        open(player, blueprint, 0);
    }

    private static void open(ServerPlayer player, Blueprint blueprint, int page) {
        MaterialList list = new MaterialList(blueprint, page);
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
        show(player);
    }

    /** Handles a click in the window. This comes from the player's game, so it may contain anything. */
    public static void onClick(ServerPlayer player, Identifier clicked, Optional<Tag> payload) {
        Blueprint blueprint = BlueprintCommand.get(player);
        // Null if the player loaded something else or cleared it in the meantime.
        MaterialList list = blueprint == null ? null : blueprint.materialList();
        if (list == null || !list.shown) return;
        int number = payload.flatMap(Tag::asInt).orElse(-1);

        if (clicked.equals(CLICK_ROW) && number >= 0 && number < list.rows.size()) {
            list.toggle(list.rows.get(number));
            list.show(player);
        } else if (clicked.equals(CLICK_PAGE) && number >= 0 && number < list.pages()) {
            list.page = number;
            list.show(player);
        } else if (clicked.equals(REFRESH)) {
            open(player, blueprint, list.page);
        } else if (clicked.equals(DONE)) {
            blueprint.setMaterialList(null);
            player.connection.send(ClientboundClearDialogPacket.INSTANCE);
        }
    }

    /** Only remembers choices that differ from what we worked out, so the others keep following the inventory. */
    private void toggle(Row row) {
        boolean checked = !isChecked(row);
        if (checked == row.enough()) blueprint.checkedByPlayer().remove(row.item);
        else blueprint.checkedByPlayer().put(row.item, checked);
    }

    private boolean isChecked(Row row) {
        return blueprint.checkedByPlayer().getOrDefault(row.item, row.enough());
    }

    private void countPlacedBlocks() {
        Placement placement = blueprint.placement();
        if (placement == null) return;
        long end = System.nanoTime() + NANOS_PER_TICK;
        for (int i = 1; uncheckedBlocks.hasNext() && (i % BLOCKS_PER_STEP != 0 || System.nanoTime() < end); i++) {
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
        return new Row(item, needed, placed.getOrDefault(item, 0), player.getInventory().countItem(item));
    }

    private int pages() {
        return Math.max(1, (rows.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
    }

    /** Replaces the window if it is already open. */
    private void show(ServerPlayer player) {
        player.openDialog(Holder.direct(createDialog()));
    }

    private ConfirmationDialog createDialog() {
        // Measured over all pages, so the columns don't move when you go to another page.
        int widestAmount = rows.stream().mapToInt(row -> TextWidth.of(amount(row))).max().orElse(0);
        int widestName = rows.stream().mapToInt(row -> TextWidth.of(name(row))).max().orElse(0);
        int width = CHECKBOX_WIDTH + COLUMN_GAP + widestAmount + COLUMN_GAP + widestName + TEXT_MARGIN;

        List<DialogBody> body = new ArrayList<>();
        for (int i = page * ROWS_PER_PAGE; i < Math.min(rows.size(), (page + 1) * ROWS_PER_PAGE); i++) {
            PlainMessage label = new PlainMessage(createLabel(i, widestAmount, widestName), width);
            body.add(new ItemBody(new ItemStackTemplate(rows.get(i).item), Optional.of(label), false, true,
                    PICTURE_SIZE, PICTURE_SIZE));
        }
        if (pages() > 1) body.add(new PlainMessage(createPageLinks(), PlainMessage.DEFAULT_WIDTH));

        long done = rows.stream().filter(this::isChecked).count();
        Component title = Component.literal(blueprint.schematic().name() + ": " + done + " of " + rows.size() + " materials ready");
        // NONE keeps the window open after a click until we send the next one, so it doesn't flicker.
        CommonDialogData data = new CommonDialogData(title, Optional.empty(), true, false, DialogAction.NONE, body, List.of());
        // The game also uses the second button for Esc.
        return new ConfirmationDialog(data, button("Check inventory again", REFRESH), button("Done", DONE));
    }

    /** Checkbox, amount and name in columns. The whole row can be clicked. */
    private Component createLabel(int index, int widestAmount, int widestName) {
        Row row = rows.get(index);
        boolean checked = isChecked(row);
        MutableComponent checkbox = Component.literal(checked ? "☑" : "☐")
                .withStyle(checked ? ChatFormatting.GREEN : ChatFormatting.WHITE);
        MutableComponent amount = Component.literal(amount(row)).withStyle(amountColor(row));
        MutableComponent name = Component.literal(name(row));
        if (checked) name.withStyle(ChatFormatting.GRAY, ChatFormatting.STRIKETHROUGH);

        Component explanation = Component.literal("In your inventory: " + row.carried
                + "\nAlready placed: " + row.placed + "\nNeeded: " + row.needed);
        return Component.empty()
                .append(checkbox).append(TextWidth.blank(COLUMN_GAP))
                .append(amount).append(TextWidth.blank(widestAmount - TextWidth.of(amount(row)) + COLUMN_GAP))
                .append(name).append(TextWidth.blank(widestName - TextWidth.of(name(row))))
                .withStyle(style -> style
                        .withClickEvent(new ClickEvent.Custom(CLICK_ROW, Optional.of(IntTag.valueOf(index))))
                        .withHoverEvent(new HoverEvent.ShowText(explanation)));
    }

    private Component createPageLinks() {
        return Component.empty()
                .append(pageLink("< Previous", page - 1))
                .append("   Page " + (page + 1) + " of " + pages() + "   ")
                .append(pageLink("Next >", page + 1));
    }

    private Component pageLink(String text, int target) {
        MutableComponent link = Component.literal(text);
        if (target < 0 || target >= pages()) return link.withStyle(ChatFormatting.DARK_GRAY);
        return link.withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent.Custom(CLICK_PAGE, Optional.of(IntTag.valueOf(target)))));
    }

    /** Such as "180 / 289". Placed blocks count too, or the number would drop while you build. */
    private static String amount(Row row) {
        return row.had() + " / " + row.needed;
    }

    private static ChatFormatting amountColor(Row row) {
        if (row.enough()) return ChatFormatting.GREEN;
        return row.had() > 0 ? ChatFormatting.YELLOW : ChatFormatting.WHITE;
    }

    /** In English for everyone: the server can't know how wide a name is in the player's own language. */
    private static String name(Row row) {
        return row.item.getName(row.item.getDefaultInstance()).getString();
    }

    private static ActionButton button(String text, Identifier id) {
        return new ActionButton(new CommonButtonData(Component.literal(text), BUTTON_WIDTH),
                Optional.of(new StaticAction(new ClickEvent.Custom(id, Optional.empty()))));
    }
}
