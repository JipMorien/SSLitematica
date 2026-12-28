package com.jip.sslitematica;

import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Turns a {@code .litematic} file into a {@link Schematic}.
 * Files come from players, so every problem ends in an {@link IOException} with a message they can read.
 */
public final class LitematicReader {
    static final String EXTENSION = ".litematic";
    static final int MAX_FILE_BYTES = 64 * 1024 * 1024;
    static final String TOO_BIG = "That file is too big, the limit is " + MAX_FILE_BYTES / 1024 / 1024 + " MB";
    private static final int MAX_SIDE = 4096;
    private static final int MAX_BLOCKS = 50_000_000;
    /** How much memory an unpacked file may take. Enough for about 200 million positions, air included. */
    private static final long MAX_UNPACKED_BYTES = 256L * 1024 * 1024;

    private LitematicReader() {
    }

    /** Reads a file from the schematics folder. Files outside that folder are refused. */
    public static Schematic read(Path folder, String fileName) throws IOException {
        Path file = findFile(folder, fileName);
        if (Files.size(file) > MAX_FILE_BYTES) {
            throw new IOException(TOO_BIG);
        }

        String shortName = file.getFileName().toString();
        shortName = shortName.substring(0, shortName.length() - EXTENSION.length());

        try (InputStream content = Files.newInputStream(file)) {
            return read(content, shortName);
        }
    }

    /** Reads a file that isn't on disk yet. The name is only used if the build has none itself. */
    static Schematic read(InputStream content, String fallbackName) throws IOException {
        CompoundTag root;
        try {
            root = NbtIo.readCompressed(content, NbtAccounter.create(MAX_UNPACKED_BYTES));
        } catch (IOException | RuntimeException e) {
            throw new IOException("That file is broken, too big or not a litematic", e);
        }

        try {
            return parse(root, fallbackName);
        } catch (RuntimeException e) {
            throw new IOException("That litematic is broken", e);
        }
    }

    private static Path findFile(Path folder, String fileName) throws IOException {
        if (!fileName.endsWith(EXTENSION)) {
            throw new IOException("The file name must end with " + EXTENSION);
        }
        try {
            Path root = folder.toAbsolutePath().normalize();
            Path file = root.resolve(fileName).normalize();
            // The first check stops "../", the second one stops links that point outside the folder.
            if (file.startsWith(root) && Files.isRegularFile(file)
                    && file.toRealPath().startsWith(root.toRealPath())) {
                return file;
            }
        } catch (InvalidPathException e) {
            // Same answer as for a missing file.
        }
        throw new IOException("There is no schematic with that name");
    }

    /** Merges all regions and moves them so the lowest corner is 0,0,0. */
    static Schematic parse(CompoundTag root, String fallbackName) throws IOException {
        int dataVersion = root.getInt("MinecraftDataVersion")
                .orElseThrow(() -> new IOException("That file is not a litematic: it has no Minecraft version"));
        CompoundTag regionTags = root.getCompoundOrEmpty("Regions");
        Set<String> unknownBlocks = new TreeSet<>();

        List<Region> regions = new ArrayList<>();
        for (String key : regionTags.keySet()) {
            regions.add(readRegion(regionTags.getCompoundOrEmpty(key), dataVersion, unknownBlocks));
        }
        if (regions.isEmpty()) throw new IOException("That litematic has no regions");

        long minX = Long.MAX_VALUE, minY = Long.MAX_VALUE, minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE, maxY = Long.MIN_VALUE, maxZ = Long.MIN_VALUE;
        for (Region region : regions) {
            minX = Math.min(minX, region.x);
            minY = Math.min(minY, region.y);
            minZ = Math.min(minZ, region.z);
            maxX = Math.max(maxX, region.x + region.sizeX);
            maxY = Math.max(maxY, region.y + region.sizeY);
            maxZ = Math.max(maxZ, region.z + region.sizeZ);
        }
        Vec3i size = new Vec3i(checkSide(maxX - minX), checkSide(maxY - minY), checkSide(maxZ - minZ));

        BlockGrid blocks = new BlockGrid(size);
        for (Region region : regions) {
            addBlocks(region, (int) (region.x - minX), (int) (region.y - minY), (int) (region.z - minZ), blocks);
        }

        if (!unknownBlocks.isEmpty()) {
            SSLitematica.LOGGER.warn("Skipped {} block type(s) this Minecraft version doesn't know, such as {}",
                    unknownBlocks.size(), unknownBlocks.stream().limit(10).toList());
        }

        String name = root.getCompoundOrEmpty("Metadata").getStringOr("Name", "");
        return new Schematic(name.isBlank() ? fallbackName : name, size, blocks);
    }

    /** One region, with its lowest corner and positive sizes. Corners are longs so bad files can't overflow them. */
    private record Region(long x, long y, long z, int sizeX, int sizeY, int sizeZ,
                          List<BlockState> palette, long[] data) {
    }

    private static Region readRegion(CompoundTag tag, int dataVersion, Set<String> unknownBlocks) throws IOException {
        CompoundTag position = tag.getCompoundOrEmpty("Position");
        CompoundTag size = tag.getCompoundOrEmpty("Size");
        int sizeX = coordinate(size, "x");
        int sizeY = coordinate(size, "y");
        int sizeZ = coordinate(size, "z");

        List<BlockState> palette = readPalette(tag.getListOrEmpty("BlockStatePalette"), dataVersion, unknownBlocks);
        long[] data = tag.getLongArray("BlockStates")
                .orElseThrow(() -> new IOException("That litematic is broken: a region has no blocks"));

        return new Region(
                lowestCorner(coordinate(position, "x"), sizeX),
                lowestCorner(coordinate(position, "y"), sizeY),
                lowestCorner(coordinate(position, "z"), sizeZ),
                checkSide(Math.abs((long) sizeX)),
                checkSide(Math.abs((long) sizeY)),
                checkSide(Math.abs((long) sizeZ)),
                palette, data);
    }

    private static int coordinate(CompoundTag tag, String axis) throws IOException {
        return tag.getInt(axis)
                .orElseThrow(() -> new IOException("That litematic is broken: a region has no position or size"));
    }

    /** A negative size means the region extends from its position towards the negative side. */
    static long lowestCorner(int position, int size) {
        return size < 0 ? (long) position + size + 1 : position;
    }

    private static int checkSide(long length) throws IOException {
        if (length < 1) throw new IOException("That litematic is broken: a region has no size");
        if (length > MAX_SIDE) {
            throw new IOException("That schematic is too big, the limit is " + MAX_SIDE + " blocks per side");
        }
        return (int) length;
    }

    private static List<BlockState> readPalette(ListTag tags, int dataVersion, Set<String> unknownBlocks)
            throws IOException {
        if (tags.isEmpty()) throw new IOException("That litematic is broken: a region has no palette");
        List<BlockState> palette = new ArrayList<>(tags.size());
        for (int i = 0; i < tags.size(); i++) {
            palette.add(readBlockState(tags.getCompoundOrEmpty(i), dataVersion, unknownBlocks));
        }
        return palette;
    }

    /** Unknown blocks become air, so they are left out. */
    private static BlockState readBlockState(CompoundTag oldTag, int dataVersion, Set<String> unknownBlocks) {
        // Minecraft's own upgrade for old worlds. It handles renamed blocks, and "Name" becoming "id" in 26.3.
        int currentVersion = SharedConstants.getCurrentVersion().dataVersion().version();
        Tag tag = DataFixers.getDataFixer().update(References.BLOCK_STATE,
                new Dynamic<>(NbtOps.INSTANCE, oldTag), dataVersion, currentVersion).getValue();

        if (tag instanceof CompoundTag state) {
            // Some tools, such as Litemapy, still write the old field names in files marked as 26.3.
            renameField(state, NbtUtils.LEGACY_BLOCK_STATE_ID_TAG, "id");
            renameField(state, NbtUtils.LEGACY_BLOCKSTATE_PROPERTY_TAG, "properties");

            Identifier id = Identifier.tryParse(state.getStringOr("id", ""));
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                return NbtUtils.readBlockState(BuiltInRegistries.BLOCK, state);
            }
            unknownBlocks.add(id == null ? "(invalid name)" : id.toString());
        }
        return Blocks.AIR.defaultBlockState();
    }

    private static void renameField(CompoundTag tag, String oldName, String newName) {
        Tag value = tag.get(oldName);
        if (value != null && !tag.contains(newName)) {
            tag.put(newName, value);
            tag.remove(oldName);
        }
    }

    private static void addBlocks(Region region, int offsetX, int offsetY, int offsetZ,
                                  BlockGrid blocks) throws IOException {
        int bits = bitsPerEntry(region.palette.size());
        long volume = (long) region.sizeX * region.sizeY * region.sizeZ;
        if (region.data.length < (volume * bits + 63) / 64) {
            throw new IOException("That litematic is broken: a region is missing blocks");
        }

        long index = 0;
        for (int y = 0; y < region.sizeY; y++) {
            for (int z = 0; z < region.sizeZ; z++) {
                for (int x = 0; x < region.sizeX; x++) {
                    int paletteIndex = unpack(region.data, bits, index++);
                    if (paletteIndex >= region.palette.size()) {
                        throw new IOException("That litematic is broken: it uses a block that isn't in its palette");
                    }
                    BlockState state = region.palette.get(paletteIndex);
                    if (state.isAir()) continue;

                    blocks.set(offsetX + x, offsetY + y, offsetZ + z, state);
                    if (blocks.size() > MAX_BLOCKS) {
                        throw new IOException("That schematic is too big, the limit is " + MAX_BLOCKS + " blocks");
                    }
                }
            }
        }
    }

    static int bitsPerEntry(int paletteSize) {
        return Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(paletteSize - 1));
    }

    /** Reads one palette index. Entries are packed tightly, so one can start in one long and end in the next. */
    static int unpack(long[] data, int bits, long index) {
        long firstBit = index * bits;
        int word = (int) (firstBit / 64);
        int shift = (int) (firstBit % 64);

        long value = data[word] >>> shift;
        if (shift + bits > 64) value |= data[word + 1] << (64 - shift);
        return (int) (value & ((1L << bits) - 1));
    }
}
