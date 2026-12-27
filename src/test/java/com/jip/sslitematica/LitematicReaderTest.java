package com.jip.sslitematica;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LitematicReaderTest {
    private static final int V1_12_2 = 1343;
    private static final int V1_20_1 = 3465;

    @TempDir
    Path folder;

    @BeforeAll
    static void startMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void bitsPerEntryIsAtLeastTwo() {
        assertEquals(2, LitematicReader.bitsPerEntry(1));
        assertEquals(2, LitematicReader.bitsPerEntry(4));
        assertEquals(3, LitematicReader.bitsPerEntry(5));
        assertEquals(4, LitematicReader.bitsPerEntry(16));
        assertEquals(5, LitematicReader.bitsPerEntry(17));
    }

    @Test
    void unpacksEntryThatCrossesTwoLongs() {
        // 5 bits each: entry 12 uses bits 60-64. Its value 10110 is split into 0110 and 1.
        long[] data = {0b0110L << 60 | 0b00011L, 0b01001_1L};
        assertEquals(0b00011, LitematicReader.unpack(data, 5, 0));
        assertEquals(0, LitematicReader.unpack(data, 5, 11));
        assertEquals(0b10110, LitematicReader.unpack(data, 5, 12));
        assertEquals(0b01001, LitematicReader.unpack(data, 5, 13));
    }

    @Test
    void unpacksEntryThatEndsExactlyAtALong() {
        long[] data = {0b1010L << 60, 0b0101L};
        assertEquals(0b1010, LitematicReader.unpack(data, 4, 15));
        assertEquals(0b0101, LitematicReader.unpack(data, 4, 16));
    }

    @Test
    void negativeSizeMovesTheLowestCorner() {
        assertEquals(10, LitematicReader.lowestCorner(10, 3));
        assertEquals(8, LitematicReader.lowestCorner(10, -3));
    }

    @Test
    void readsBlocksInYThenZThenXOrder() throws IOException {
        // 2x2x2 at 2 bits. Index 1 = x1, index 2 = z1, index 4 = y1.
        long data = 1L << 2 | 2L << 4 | 3L << 8;
        write("a.litematic", V1_20_1, region(5, 6, 7, 2, 2, 2, data,
                block("minecraft:air"), block("minecraft:stone"), block("minecraft:dirt"), block("minecraft:glass")));

        Schematic result = LitematicReader.read(folder, "a.litematic");

        assertEquals("Test build", result.name());
        assertEquals(new Vec3i(2, 2, 2), result.size());
        assertEquals(Map.of(
                new BlockPos(1, 0, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(0, 0, 1), Blocks.DIRT.defaultBlockState(),
                new BlockPos(0, 1, 0), Blocks.GLASS.defaultBlockState()), result.blocks());
    }

    @Test
    void keepsPropertiesFromOldFiles() throws IOException {
        CompoundTag stairs = block("minecraft:oak_stairs");
        CompoundTag properties = new CompoundTag();
        properties.putString("facing", "west");
        stairs.put("Properties", properties);
        write("a.litematic", V1_20_1, region(0, 0, 0, 1, 1, 1, 0, stairs));

        assertEquals(Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST),
                LitematicReader.read(folder, "a.litematic").blocks().get(BlockPos.ZERO));
    }

    @Test
    void readsCurrentFieldNames() throws IOException {
        CompoundTag stairs = new CompoundTag();
        stairs.putString("id", "minecraft:oak_stairs");
        CompoundTag properties = new CompoundTag();
        properties.putString("facing", "west");
        stairs.put("properties", properties);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        write("a.litematic", current, region(0, 0, 0, 1, 1, 1, 0, stairs));

        assertEquals(Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST),
                LitematicReader.read(folder, "a.litematic").blocks().get(BlockPos.ZERO));
    }

    @Test
    void readsOldFieldNamesInCurrentFiles() throws IOException {
        CompoundTag stairs = block("minecraft:oak_stairs");
        CompoundTag properties = new CompoundTag();
        properties.putString("facing", "west");
        stairs.put("Properties", properties);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        write("a.litematic", current, region(0, 0, 0, 1, 1, 1, 0, stairs));

        assertEquals(Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST),
                LitematicReader.read(folder, "a.litematic").blocks().get(BlockPos.ZERO));
    }

    @Test
    void upgradesRenamedBlocks() throws IOException {
        // 1.20.1 called it "grass", 1.20.3 renamed it to "short_grass".
        write("a.litematic", V1_20_1, region(0, 0, 0, 1, 1, 1, 0, block("minecraft:grass")));
        assertEquals(Blocks.SHORT_GRASS.defaultBlockState(),
                LitematicReader.read(folder, "a.litematic").blocks().get(BlockPos.ZERO));
    }

    @Test
    void upgradesBlocksFromBefore1_13() throws IOException {
        CompoundTag andesite = block("minecraft:stone");
        CompoundTag properties = new CompoundTag();
        properties.putString("variant", "andesite");
        andesite.put("Properties", properties);
        write("a.litematic", V1_12_2, region(0, 0, 0, 1, 1, 1, 0, andesite));
        assertEquals(Blocks.ANDESITE.defaultBlockState(),
                LitematicReader.read(folder, "a.litematic").blocks().get(BlockPos.ZERO));
    }

    @Test
    void mergesRegionsWithNegativeSizes() throws IOException {
        // The first covers x -2..0, the second is one block at x 3.
        write("a.litematic", V1_20_1,
                region(0, 0, 0, -3, 1, 1, 1, block("minecraft:air"), block("minecraft:stone")),
                region(3, 0, 0, 1, 1, 1, 0, block("minecraft:dirt")));

        Schematic result = LitematicReader.read(folder, "a.litematic");

        assertEquals(new Vec3i(6, 1, 1), result.size());
        assertEquals(Map.of(
                new BlockPos(0, 0, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(5, 0, 0), Blocks.DIRT.defaultBlockState()), result.blocks());
    }

    @Test
    void readsRealFile() throws IOException {
        Path resources = Path.of("src/test/resources");
        CompoundTag regions = NbtIo.readCompressed(resources.resolve("wizard-tower.litematic"),
                NbtAccounter.unlimitedHeap()).getCompoundOrEmpty("Regions");
        for (String key : regions.keySet()) {
            int paletteSize = regions.getCompoundOrEmpty(key).getListOrEmpty("BlockStatePalette").size();
            assertEquals(4, LitematicReader.bitsPerEntry(paletteSize));
        }

        Schematic tower = LitematicReader.read(resources, "wizard-tower.litematic");

        assertEquals(new Vec3i(13, 33, 13), tower.size());
        assertEquals(1004, tower.blocks().size());
    }

    @Test
    void readsBlockThatCrossesTwoLongs() throws IOException {
        // 18 palette entries need 5 bits, so block 12 uses bits 60-64. Its value 17 (10001) is split into 0001 and 1.
        CompoundTag[] palette = new CompoundTag[18];
        Arrays.fill(palette, block("minecraft:stone"));
        palette[0] = block("minecraft:air");
        palette[17] = block("minecraft:diamond_block");
        CompoundTag region = region(0, 0, 0, 13, 1, 1, 0, palette);
        region.putLongArray("BlockStates", new long[]{0b0001L << 60, 1L});
        write("a.litematic", V1_20_1, region);

        assertEquals(Map.of(new BlockPos(12, 0, 0), Blocks.DIAMOND_BLOCK.defaultBlockState()),
                LitematicReader.read(folder, "a.litematic").blocks());
    }

    @Test
    void placesRegionThatIsNegativeOnEveryAxis() throws IOException {
        // Covers 9..10, 18..20, 27..30. The first entry is its lowest corner, the last (23) its highest.
        // The second region shows where the first one ended up.
        write("a.litematic", V1_20_1,
                region(10, 20, 30, -2, -3, -4, 1L | 2L << 46,
                        block("minecraft:air"), block("minecraft:stone"), block("minecraft:dirt")),
                region(11, 20, 30, 1, 1, 1, 0, block("minecraft:glass")));

        Schematic result = LitematicReader.read(folder, "a.litematic");

        assertEquals(new Vec3i(3, 3, 4), result.size());
        assertEquals(Map.of(
                new BlockPos(0, 0, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(1, 2, 3), Blocks.DIRT.defaultBlockState(),
                new BlockPos(2, 2, 3), Blocks.GLASS.defaultBlockState()), result.blocks());
    }

    @Test
    void skipsUnknownBlocks() throws IOException {
        write("a.litematic", V1_20_1, region(0, 0, 0, 2, 1, 1, 1L << 2,
                block("somemod:machine"), block("minecraft:stone")));
        assertEquals(Map.of(new BlockPos(1, 0, 0), Blocks.STONE.defaultBlockState()),
                LitematicReader.read(folder, "a.litematic").blocks());
    }

    @Test
    void refusesFilesOutsideTheFolder() throws IOException {
        Path inner = Files.createDirectory(folder.resolve("inner"));
        write("secret.litematic", V1_20_1, region(0, 0, 0, 1, 1, 1, 0, block("minecraft:stone")));

        assertFails(inner, "../secret.litematic", "no schematic");
        assertFails(inner, folder.resolve("secret.litematic").toString(), "no schematic");
        assertFails(inner, "missing.litematic", "no schematic");
        assertFails(inner, "bad\0name.litematic", "no schematic");
        assertFails(inner, "notes.txt", "must end with");
    }

    @Test
    void refusesBrokenFiles() throws IOException {
        Files.writeString(folder.resolve("text.litematic"), "not a schematic");
        assertFails(folder, "text.litematic", "not a litematic");

        write("short.litematic", V1_20_1, region(0, 0, 0, 100, 100, 100, 0, block("minecraft:stone")));
        assertFails(folder, "short.litematic", "missing blocks");

        write("index.litematic", V1_20_1, region(0, 0, 0, 1, 1, 1, 3, block("minecraft:stone")));
        assertFails(folder, "index.litematic", "palette");

        write("huge.litematic", V1_20_1, region(0, 0, 0, Integer.MIN_VALUE, 1, 1, 0, block("minecraft:stone")));
        assertFails(folder, "huge.litematic", "too big");

        write("apart.litematic", V1_20_1,
                region(Integer.MIN_VALUE, 0, 0, 1, 1, 1, 0, block("minecraft:stone")),
                region(Integer.MAX_VALUE, 0, 0, 1, 1, 1, 0, block("minecraft:stone")));
        assertFails(folder, "apart.litematic", "too big");

        write("empty.litematic", V1_20_1);
        assertFails(folder, "empty.litematic", "no regions");
    }

    private static void assertFails(Path folder, String fileName, String message) {
        IOException e = assertThrows(IOException.class, () -> LitematicReader.read(folder, fileName));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    private void write(String fileName, int dataVersion, CompoundTag... regions) throws IOException {
        CompoundTag regionTags = new CompoundTag();
        for (int i = 0; i < regions.length; i++) regionTags.put("Region " + i, regions[i]);
        CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", "Test build");

        CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", dataVersion);
        root.putInt("Version", 6);
        root.put("Metadata", metadata);
        root.put("Regions", regionTags);
        NbtIo.writeCompressed(root, folder.resolve(fileName));
    }

    private static CompoundTag region(int x, int y, int z, int sizeX, int sizeY, int sizeZ, long data,
                                      CompoundTag... palette) {
        ListTag paletteTag = new ListTag();
        for (CompoundTag block : palette) paletteTag.add(block);
        CompoundTag tag = new CompoundTag();
        tag.put("Position", vector(x, y, z));
        tag.put("Size", vector(sizeX, sizeY, sizeZ));
        tag.put("BlockStatePalette", paletteTag);
        tag.putLongArray("BlockStates", new long[]{data});
        return tag;
    }

    private static CompoundTag vector(int x, int y, int z) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    /** A palette entry with the field name used before 26.3. */
    private static CompoundTag block(String name) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        return tag;
    }
}
