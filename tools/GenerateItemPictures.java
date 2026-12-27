import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Writes the picture of every item to src/main/resources/item_pictures.txt, for the material list.
 * A server doesn't have the game's pictures, so their names have to come with the mod.
 * Run this again after moving to another Minecraft version:
 *   java -cp <gson.jar> tools/GenerateItemPictures.java <minecraft-merged.jar> src/main/resources/item_pictures.txt
 */
public class GenerateItemPictures {
    /** The most recognisable side first. */
    private static final List<String> PREFERRED = List.of("layer0", "front", "side", "all", "cross", "texture", "plant",
            "pane", "wall", "wool", "end", "top", "particle");
    private static ZipFile jar;

    public static void main(String[] args) throws IOException {
        jar = new ZipFile(args[0]);
        String prefix = "assets/minecraft/items/";
        List<String> lines = new ArrayList<>();
        for (String entry : new TreeSet<>(jar.stream().map(ZipEntry::getName).toList())) {
            if (!entry.startsWith(prefix) || !entry.endsWith(".json")) continue;
            String item = entry.substring(prefix.length(), entry.length() - 5);
            String picture = picture(item, read(entry).get("model"));
            if (picture != null) lines.add(item + " " + picture);
            else System.out.println("No picture: " + item);
        }
        Files.write(Path.of(args[1]), lines);
        System.out.println(lines.size() + " pictures");
    }

    private static String picture(String item, JsonElement definition) throws IOException {
        // Beds, chests and heads are drawn by code, so they only have a base model. Wool shows a bed's colour.
        if (item.endsWith("_bed")) return "block/" + item.replace("_bed", "_wool");
        String model = firstModel(definition);
        if (model == null) return null;
        Map<String, String> textures = new HashMap<>();
        while (model != null) {
            JsonObject json = read("assets/minecraft/models/" + strip(model) + ".json");
            if (json == null) break;
            if (json.has("textures")) {
                for (var texture : json.getAsJsonObject("textures").entrySet()) {
                    JsonElement value = texture.getValue();
                    if (value.isJsonObject()) value = value.getAsJsonObject().get("sprite");
                    textures.putIfAbsent(texture.getKey(), value.getAsString());
                }
            }
            model = json.has("parent") ? json.get("parent").getAsString() : null;
        }
        List<String> names = new ArrayList<>(PREFERRED);
        names.addAll(new TreeSet<>(textures.keySet()));
        for (String name : names) {
            String texture = textures.get(name);
            for (int i = 0; texture != null && texture.startsWith("#") && i < 10; i++) texture = textures.get(texture.substring(1));
            if (texture == null || texture.startsWith("#")) continue;
            texture = strip(texture);
            // Only these two folders can be used in text.
            if ((texture.startsWith("block/") || texture.startsWith("item/"))
                    && jar.getEntry("assets/minecraft/textures/" + texture + ".png") != null) return texture;
        }
        return null;
    }

    private static String firstModel(JsonElement json) {
        if (json == null) return null;
        if (json.isJsonArray()) {
            for (JsonElement child : json.getAsJsonArray()) if (firstModel(child) != null) return firstModel(child);
            return null;
        }
        if (!json.isJsonObject()) return null;
        JsonObject object = json.getAsJsonObject();
        if (object.has("base")) return object.get("base").getAsString();
        if (object.has("model") && object.get("model").isJsonPrimitive()) return object.get("model").getAsString();
        for (String key : List.of("fallback", "on_false", "models", "model", "entries", "cases", "on_true")) {
            String found = firstModel(object.get(key));
            if (found != null) return found;
        }
        return null;
    }

    private static JsonObject read(String path) throws IOException {
        ZipEntry entry = jar.getEntry(path);
        if (entry == null) return null;
        try (Reader reader = new InputStreamReader(jar.getInputStream(entry))) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static String strip(String id) {
        return id.replace("minecraft:", "");
    }
}
