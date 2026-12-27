package com.jip.sslitematica;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.ObjectContents;
import net.minecraft.network.chat.contents.objects.AtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Small pictures of items that can be used in text. The list comes from tools/GenerateItemPictures.java. */
final class ItemPictures {
    private static final Identifier ITEMS = Identifier.withDefaultNamespace("items");
    private static final Identifier BLOCKS = Identifier.withDefaultNamespace("blocks");
    /** The game colours these grey pictures itself, except in text. */
    private static final int PLANT_GREEN = 0x6FA84A;
    private static final Map<String, String> PICTURES = load();

    private ItemPictures() {
    }

    /** Always 8 pixels wide. An item without a picture, such as one from another mod, gets an empty space. */
    static Component of(Item item) {
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        String picture = id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? PICTURES.get(id.getPath()) : null;
        if (picture == null) return Component.literal("  ");
        AtlasSprite sprite = new AtlasSprite(picture.startsWith("item/") ? ITEMS : BLOCKS, Identifier.withDefaultNamespace(picture));
        MutableComponent text = MutableComponent.create(new ObjectContents(sprite, Optional.empty()));
        return text.withStyle(style -> (isGreyPlant(picture) ? style.withColor(PLANT_GREEN) : style.withColor(ChatFormatting.WHITE))
                .withoutShadow());
    }

    private static boolean isGreyPlant(String picture) {
        return switch (picture) {
            case "block/oak_leaves", "block/spruce_leaves", "block/birch_leaves", "block/jungle_leaves",
                 "block/acacia_leaves", "block/dark_oak_leaves", "block/mangrove_leaves", "block/vine",
                 "block/short_grass", "block/fern", "block/tall_grass_top", "block/large_fern_top",
                 "block/lily_pad", "item/lily_pad" -> true;
            default -> false;
        };
    }

    private static Map<String, String> load() {
        Map<String, String> result = new HashMap<>();
        try (InputStream file = ItemPictures.class.getResourceAsStream("/item_pictures.txt")) {
            if (file == null) throw new IOException("item_pictures.txt is missing");
            BufferedReader reader = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                String[] parts = line.split(" ");
                if (parts.length == 2) result.put(parts[0], parts[1]);
            }
        } catch (IOException e) {
            SSLitematica.LOGGER.warn("The material list has no pictures", e);
        }
        return result;
    }
}
