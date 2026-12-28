package com.jip.sslitematica;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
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
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStackTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** A window with all blueprint files. Clicking one loads it, and a button opens the page for uploading more. */
public final class BlueprintMenu {
    private static final Identifier LOAD = SSLitematica.id("menu_load");
    private static final Identifier PAGE = SSLitematica.id("menu_page");
    private static final Identifier VIEW = SSLitematica.id("menu_view");
    private static final Identifier OUTLINE = SSLitematica.id("menu_outline");
    private static final Identifier REFRESH = SSLitematica.id("menu_refresh");
    private static final Identifier DONE = SSLitematica.id("menu_done");

    private static final int ROWS_PER_PAGE = 10;
    private static final int PICTURE_SIZE = 16;
    private static final int COLUMN_GAP = 10;
    private static final int TEXT_MARGIN = 8;
    private static final int MESSAGE_WIDTH = 300;
    private static final int BUTTON_WIDTH = 150;
    private static final int MAX_NAME_LENGTH = 36;

    /** The page each player is looking at. Only holds players who have the window open. */
    private static final Map<UUID, Integer> OPEN = new HashMap<>();

    private BlueprintMenu() {
    }

    static void open(ServerPlayer player) {
        show(player, 0);
    }

    static void forget(ServerPlayer player) {
        OPEN.remove(player.getUUID());
    }

    /** Shows new files to everyone who has the window open. */
    static void refreshAll(MinecraftServer server) {
        Map.copyOf(OPEN).forEach((id, page) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) show(player, page);
        });
    }

    /** Handles a click in the window. This comes from the player's game, so it may contain anything. */
    public static void onClick(ServerPlayer player, Identifier clicked, Optional<Tag> payload) {
        if (!mayUse(player)) return;
        int page = OPEN.getOrDefault(player.getUUID(), 0);
        if (clicked.equals(LOAD)) {
            // The reader refuses names that point outside the folder.
            payload.flatMap(Tag::asString).ifPresent(file -> {
                close(player);
                BlueprintCommand.load(player, file);
            });
        } else if (clicked.equals(PAGE)) {
            payload.flatMap(Tag::asInt).ifPresent(number -> show(player, number));
        } else if (clicked.equals(VIEW)) {
            int number = payload.flatMap(Tag::asInt).orElse(-1);
            if (number < 0 || number >= View.values().length) return;
            BlueprintCommand.setView(player, View.values()[number]);
            show(player, page);
        } else if (clicked.equals(OUTLINE)) {
            BlueprintCommand.toggleOutline(player);
            show(player, page);
        } else if (clicked.equals(REFRESH)) {
            show(player, page);
        } else if (clicked.equals(DONE)) {
            close(player);
        }
    }

    /** The window can be used without typing the command, so it needs its own check. */
    static boolean mayUse(ServerPlayer player) {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack());
    }

    private static void close(ServerPlayer player) {
        forget(player);
        player.connection.send(ClientboundClearDialogPacket.INSTANCE);
    }

    private static void show(ServerPlayer player, int wantedPage) {
        UUID id = player.getUUID();
        MinecraftServer server = player.level().getServer();
        OPEN.put(id, wantedPage);
        // Files it hasn't seen before take a while to read, so do that beside the game.
        Util.ioPool().execute(() -> {
            List<String> files = BlueprintLibrary.files();
            int pages = Math.max(1, (files.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE);
            int page = Math.clamp(wantedPage, 0, pages - 1);
            List<BlueprintLibrary.Info> rows = files.stream()
                    .skip((long) page * ROWS_PER_PAGE).limit(ROWS_PER_PAGE)
                    .map(BlueprintLibrary::info).toList();
            server.execute(() -> {
                ServerPlayer current = server.getPlayerList().getPlayer(id);
                // They may have closed it or gone to another page in the meantime.
                if (current == null || !Integer.valueOf(wantedPage).equals(OPEN.get(id))) return;
                OPEN.put(id, page);
                current.openDialog(Holder.direct(createDialog(current, rows, files.size(), page, pages)));
            });
        });
    }

    private static ConfirmationDialog createDialog(ServerPlayer player, List<BlueprintLibrary.Info> rows,
                                                   int total, int page, int pages) {
        int widestName = rows.stream().mapToInt(row -> TextWidth.of(name(row))).max().orElse(0);
        int widestDetails = rows.stream().mapToInt(row -> TextWidth.of(details(row))).max().orElse(0);
        int width = widestName + COLUMN_GAP + widestDetails + TEXT_MARGIN;

        List<DialogBody> body = new ArrayList<>();
        for (BlueprintLibrary.Info row : rows) {
            body.add(new ItemBody(new ItemStackTemplate(row.picture()),
                    Optional.of(new PlainMessage(createLabel(row, widestName, widestDetails), width)),
                    false, false, PICTURE_SIZE, PICTURE_SIZE));
        }
        if (rows.isEmpty()) body.add(message(Component.literal("There are no blueprints yet.")));
        if (pages > 1) {
            body.add(message(Component.empty()
                    .append(pageLink("< Previous", page - 1, pages))
                    .append("   Page " + (page + 1) + " of " + pages + "   ")
                    .append(pageLink("Next >", page + 1, pages))));
        }
        body.add(message(createViewLinks(BlueprintCommand.view(player))));
        boolean outline = BlueprintCommand.wantsOutline(player);
        body.add(message(Component.literal("Outline around the whole build: ")
                .append(Component.literal(outline ? "on" : "off")
                        .withStyle(outline ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.UNDERLINE))
                .withStyle(style -> style.withClickEvent(new ClickEvent.Custom(OUTLINE, Optional.empty())))));

        Component title = Component.literal("Blueprints (" + total + ")");
        // NONE keeps the window open after a click until we send the next one, so it doesn't flicker.
        CommonDialogData data = new CommonDialogData(title, Optional.empty(), true, false, DialogAction.NONE, body, List.of());
        Optional<URI> uploadPage = UploadServer.linkFor(player);
        ActionButton left = uploadPage.isPresent()
                ? button("Upload a blueprint", new ClickEvent.OpenUrl(uploadPage.get()))
                : button("Refresh", new ClickEvent.Custom(REFRESH, Optional.empty()));
        // The game also uses the second button for Esc.
        return new ConfirmationDialog(data, left, button("Done", new ClickEvent.Custom(DONE, Optional.empty())));
    }

    private static Component createViewLinks(View current) {
        MutableComponent links = Component.literal("Show:");
        for (View view : View.values()) {
            links.append("   ").append(Component.literal(view.label)
                    .withStyle(view == current ? ChatFormatting.GREEN : ChatFormatting.GRAY, ChatFormatting.UNDERLINE)
                    .withStyle(style -> style.withClickEvent(
                            new ClickEvent.Custom(VIEW, Optional.of(IntTag.valueOf(view.ordinal()))))));
        }
        return links;
    }

    private static Component createLabel(BlueprintLibrary.Info row, int widestName, int widestDetails) {
        MutableComponent name = Component.literal(name(row));
        MutableComponent details = Component.literal(details(row)).withStyle(ChatFormatting.GRAY);
        MutableComponent label = Component.empty()
                .append(name).append(TextWidth.blank(widestName - TextWidth.of(name(row)) + COLUMN_GAP))
                .append(details).append(TextWidth.blank(widestDetails - TextWidth.of(details(row))));
        if (row.isBroken()) return label.withStyle(ChatFormatting.DARK_GRAY);
        return label.withStyle(style -> style
                .withClickEvent(new ClickEvent.Custom(LOAD, Optional.of(StringTag.valueOf(row.file()))))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to load " + row.file()))));
    }

    /** Only plain characters, because the width of others isn't known and the columns would shift. */
    private static String name(BlueprintLibrary.Info row) {
        String name = row.file().substring(0, row.file().length() - LitematicReader.EXTENSION.length())
                .replaceAll("[^ -~]", "?");
        return name.length() <= MAX_NAME_LENGTH ? name : name.substring(0, MAX_NAME_LENGTH - 3) + "...";
    }

    private static String details(BlueprintLibrary.Info row) {
        return row.isBroken() ? "can't be read" : row.size() + ", " + row.blocks() + " blocks";
    }

    private static Component pageLink(String text, int target, int pages) {
        MutableComponent link = Component.literal(text);
        if (target < 0 || target >= pages) return link.withStyle(ChatFormatting.DARK_GRAY);
        return link.withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent.Custom(PAGE, Optional.of(IntTag.valueOf(target)))));
    }

    private static PlainMessage message(Component text) {
        return new PlainMessage(text, MESSAGE_WIDTH);
    }

    private static ActionButton button(String text, ClickEvent click) {
        return new ActionButton(new CommonButtonData(Component.literal(text), BUTTON_WIDTH),
                Optional.of(new StaticAction(click)));
    }
}
