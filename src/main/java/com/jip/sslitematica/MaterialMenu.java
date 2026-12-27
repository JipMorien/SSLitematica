package com.jip.sslitematica;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The material list as a chest screen that only shows things: nothing can be taken out or put in.
 * An item is done when the player has enough of it, counting blocks already placed, or when they cross it off.
 */
final class MaterialMenu extends ChestMenu {
    private static final int ROWS = 6;
    /** The last row is for the buttons. */
    private static final int ITEMS_PER_PAGE = (ROWS - 1) * 9;
    private static final int PREVIOUS_SLOT = ITEMS_PER_PAGE;
    private static final int SUMMARY_SLOT = ITEMS_PER_PAGE + 4;
    private static final int NEXT_SLOT = ITEMS_PER_PAGE + 8;
    /** The most the game can show on one item. */
    private static final int MAX_SHOWN = 99;
    /** Big builds are compared with the world over several ticks, so opening the menu doesn't cause lag. */
    private static final int BLOCKS_PER_TICK = 20_000;
    /** Ticks between updates: 10 is twice a second. */
    private static final int REFRESH_INTERVAL = 10;

    private final ServerPlayer player;
    private final Blueprint blueprint;
    private final List<Map.Entry<Item, Integer>> materials;
    private final Map<Item, Integer> placed = new HashMap<>();
    private final Iterator<Map.Entry<BlockPos, BlockState>> uncheckedBlocks;
    private int page;
    private int ticksOpen;

    private MaterialMenu(int id, Inventory inventory, ServerPlayer player, Blueprint blueprint) {
        super(MenuType.GENERIC_9x6, id, inventory, new SimpleContainer(ROWS * 9), ROWS);
        this.player = player;
        this.blueprint = blueprint;
        materials = new ArrayList<>(blueprint.schematic().materials().entrySet());
        materials.sort(Map.Entry.<Item, Integer>comparingByValue().reversed());
        uncheckedBlocks = blueprint.schematic().blocks().entrySet().iterator();
        countPlacedBlocks();
        draw();
    }

    static void open(ServerPlayer player, Blueprint blueprint) {
        player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new MaterialMenu(id, inventory, player, blueprint),
                Component.literal("Materials: " + blueprint.schematic().name())));
    }

    /** Never calls super, so items can't be moved. The game puts back whatever the click seemed to do. */
    @Override
    public void clicked(int slot, int button, ContainerInput input, Player clicker) {
        int index = page * ITEMS_PER_PAGE + slot;
        if (slot >= 0 && slot < ITEMS_PER_PAGE && index < materials.size()) {
            Item item = materials.get(index).getKey();
            if (!blueprint.crossedOff().remove(item)) blueprint.crossedOff().add(item);
        } else if (slot == PREVIOUS_SLOT && page > 0) {
            page--;
        } else if (slot == NEXT_SLOT && page < lastPage()) {
            page++;
        }
        draw();
    }

    @Override
    public ItemStack quickMoveStack(Player clicker, int slot) {
        return ItemStack.EMPTY;
    }

    /** The game calls this every tick while the menu is open. */
    @Override
    public void broadcastChanges() {
        boolean counted = countPlacedBlocks();
        // Notices picked up items. Only slots that really changed are sent to the player.
        if (counted || ++ticksOpen % REFRESH_INTERVAL == 0) draw();
        super.broadcastChanges();
    }

    /** Counts a part of the blocks that are already in the world. Returns false if there was nothing left to count. */
    private boolean countPlacedBlocks() {
        Placement placement = blueprint.placement();
        if (placement == null || !uncheckedBlocks.hasNext()) return false;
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
        return true;
    }

    private void draw() {
        getContainer().clearContent();
        int first = page * ITEMS_PER_PAGE;
        for (int i = first; i < Math.min(first + ITEMS_PER_PAGE, materials.size()); i++) {
            getContainer().setItem(i - first, icon(materials.get(i).getKey(), materials.get(i).getValue()));
        }
        long done = materials.stream().filter(entry -> isDone(entry.getKey(), entry.getValue())).count();
        getContainer().setItem(SUMMARY_SLOT, label(Items.PAPER, done + " of " + materials.size() + " materials ready"));
        if (page > 0) getContainer().setItem(PREVIOUS_SLOT, label(Items.ARROW, "Previous page"));
        if (page < lastPage()) getContainer().setItem(NEXT_SLOT, label(Items.ARROW, "Next page"));
    }

    private ItemStack icon(Item item, int needed) {
        int alreadyPlaced = placed.getOrDefault(item, 0);
        int carried = player.getInventory().countItem(item);
        int missing = missing(item, needed);
        boolean crossedOff = blueprint.crossedOff().contains(item);
        boolean done = isDone(item, needed);

        ItemStack icon = new ItemStack(item);
        MutableComponent name = Component.empty().append(item.getName(icon));
        if (done) {
            icon.set(DataComponents.CUSTOM_NAME, Component.literal("✔ ").append(name.withStyle(ChatFormatting.STRIKETHROUGH))
                    .withStyle(style -> style.withColor(ChatFormatting.GREEN).withItalic(false)));
        } else {
            icon.set(DataComponents.CUSTOM_NAME, name.append(": " + missing + " to go")
                    .withStyle(style -> style.withColor(ChatFormatting.WHITE).withItalic(false)));
            icon.set(DataComponents.MAX_STACK_SIZE, MAX_SHOWN);
            icon.setCount(Math.min(missing, MAX_SHOWN));
        }
        icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, done);
        icon.set(DataComponents.LORE, new ItemLore(List.of(
                line("Needed: " + needed),
                line("Already placed: " + alreadyPlaced),
                line("In your inventory: " + carried),
                line(crossedOff ? "Crossed off by you, click to undo" : "Click to cross off"))));
        return icon;
    }

    private boolean isDone(Item item, int needed) {
        return blueprint.crossedOff().contains(item) || missing(item, needed) == 0;
    }

    private int missing(Item item, int needed) {
        return Math.max(0, needed - placed.getOrDefault(item, 0) - player.getInventory().countItem(item));
    }

    private int lastPage() {
        return Math.max(0, (materials.size() - 1) / ITEMS_PER_PAGE);
    }

    private static ItemStack label(Item item, String text) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(text).withStyle(style -> style.withItalic(false)));
        return stack;
    }

    private static Component line(String text) {
        return Component.literal(text).withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false));
    }
}
