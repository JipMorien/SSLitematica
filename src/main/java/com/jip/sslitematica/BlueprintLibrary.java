package com.jip.sslitematica;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** The folder with blueprint files. Safe to use from any thread. */
final class BlueprintLibrary {
    static final Path FOLDER = FabricLoader.getInstance().getConfigDir().resolve("sslitematica/schematics");
    private static final int MAX_NAME_LENGTH = 60;
    private static final int MAX_COPIES = 100;
    /** Names that Windows keeps for itself, whatever comes after the dot. */
    private static final String WINDOWS_NAMES = "(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?";

    /** Reading a big file takes a moment, so remember what was in it until it changes. */
    private static final Map<String, Info> KNOWN = new ConcurrentHashMap<>();

    /** What the menu shows about a file. The picture is the item it needs most. Broken files have 0 blocks. */
    record Info(String file, FileTime changed, String size, int blocks, Item picture) {
        boolean isBroken() {
            return blocks == 0;
        }
    }

    private BlueprintLibrary() {
    }

    static void createFolder() {
        try {
            Files.createDirectories(FOLDER);
        } catch (IOException e) {
            SSLitematica.LOGGER.warn("Could not create {}", FOLDER, e);
        }
    }

    /** All blueprint files, sorted by name. */
    static List<String> files() {
        try (Stream<Path> files = Files.list(FOLDER)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(LitematicReader.EXTENSION))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Reads the file if it is new or changed, so don't call this on the server thread. */
    static Info info(String file) {
        FileTime changed;
        try {
            changed = Files.getLastModifiedTime(FOLDER.resolve(file));
        } catch (IOException e) {
            return broken(file, FileTime.fromMillis(0));
        }
        Info known = KNOWN.get(file);
        if (known != null && known.changed.equals(changed)) return known;
        Info info;
        try {
            Schematic schematic = LitematicReader.read(FOLDER, file);
            Item picture = schematic.materials().entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse(Items.PAPER);
            info = new Info(file, changed, schematic.size().getX() + " x " + schematic.size().getY() + " x "
                    + schematic.size().getZ(), schematic.blocks().size(), picture);
        } catch (IOException e) {
            info = broken(file, changed);
        }
        KNOWN.put(file, info);
        return info;
    }

    /**
     * Saves an uploaded file, but only if it really is a litematic. Never overwrites another file.
     * Returns the name it got.
     */
    static String save(String wantedName, byte[] content) throws IOException {
        String name = safeName(wantedName);
        LitematicReader.read(new ByteArrayInputStream(content), name);
        for (int copy = 1; copy <= MAX_COPIES; copy++) {
            String file = name + (copy == 1 ? "" : " (" + copy + ")") + LitematicReader.EXTENSION;
            try {
                Files.write(FOLDER.resolve(file), content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return file;
            } catch (FileAlreadyExistsException e) {
                // Try the next number.
            } catch (IOException e) {
                throw new IOException("The server could not save the file", e);
            }
        }
        throw new IOException("There are too many files with that name");
    }

    /** Turns any text into a file name without folders or strange characters, and without the extension. */
    static String safeName(String wanted) throws IOException {
        if (!wanted.toLowerCase(Locale.ROOT).endsWith(LitematicReader.EXTENSION)) {
            throw new IOException("That is not a " + LitematicReader.EXTENSION + " file");
        }
        String name = wanted.substring(0, wanted.length() - LitematicReader.EXTENSION.length());
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                .replaceAll("[^A-Za-z0-9 ._()+-]", "_");
        if (name.length() > MAX_NAME_LENGTH) name = name.substring(0, MAX_NAME_LENGTH);
        name = name.replaceAll("^[. ]+|[. ]+$", "");
        if (name.isEmpty()) return "blueprint";
        return name.matches(WINDOWS_NAMES) ? "_" + name : name;
    }

    private static Info broken(String file, FileTime changed) {
        return new Info(file, changed, "", 0, Items.PAPER);
    }
}
