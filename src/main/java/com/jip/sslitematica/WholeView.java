package com.jip.sslitematica;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.ManualAttachment;
import eu.pb4.polymer.virtualentity.api.elements.BlockDisplayElement;
import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import it.unimi.dsi.fastutil.shorts.ShortSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shows the whole build to one player as if it is already there. Their game is told that the missing blocks exist,
 * so it draws them as quickly as normal blocks. The world itself doesn't change and nobody else sees them.
 *
 * <p>The player's game would also bump into those blocks. So around the player they are displays instead,
 * which look the same but can be walked through. That also keeps the pretend blocks out of reach of clicks.
 * Wrong blocks nearby get a red marker.
 */
final class WholeView implements WorldView {
    private static final BlockState WRONG_MARKER = Blocks.STAINED_GLASS.red().defaultBlockState();
    /** Further than a player can reach, and far enough to stay ahead of someone who is flying. */
    private static final double OPEN_RADIUS = 6.5;
    /** A bit more, so blocks at the edge don't keep switching. */
    private static final double CLOSE_RADIUS = 7.5;
    private static final int MARKER_CHUNKS = 2;
    private static final int MAX_MARKERS_PER_CHUNK = 500;
    /** Every section is redrawn by the player's game, so don't send them all at once. */
    private static final int SECTIONS_PER_TICK = 16;
    private static final long SEND_NANOS = 4_000_000;

    private final Placement placement;
    private final ServerLevel level;
    private final Map<ChunkPos, ShownChunk> chunks = new HashMap<>();
    /** Missing blocks around the player. The display is null for blocks that can't be drawn or seen. */
    private final Map<BlockPos, BlockDisplayElement> open = new HashMap<>();
    private final Map<GhostBox, BlockDisplayElement> markers = new HashMap<>();
    /** The game sends changes at the end of the next tick at the latest. Ours have to come after that. */
    private Set<BlockPos> changedThisTick = new HashSet<>();
    private Set<BlockPos> changedBefore = new HashSet<>();
    private ElementHolder holder;
    private ServerPlayer viewer;
    private BlockPos eyes;
    private ChunkPos center;
    private boolean markersChanged;

    /** Make a new one after moving or rotating. */
    WholeView(Placement placement, ServerLevel level) {
        this.placement = placement;
        this.level = level;
    }

    @Override
    public void tick(ServerPlayer player, boolean compare) {
        // After dying (a new player object) or changing dimension, the client gets all chunks again.
        if (player != viewer || player.level() != level) hide();
        if (player.level() != level) return;
        if (viewer == null) {
            viewer = player;
            holder = new ElementHolder();
            // Polymer drops holders without an attachment. The displays have their own positions, so this one isn't used.
            new ManualAttachment(holder, level, () -> Vec3.ZERO);
            holder.startWatching(player);
        }
        if (!player.chunkPosition().equals(center)) {
            center = player.chunkPosition();
            markersChanged = true;
        }
        forgetChunks();
        Update update = new Update();
        handleChanges(update);
        moveOpening(update);
        update.send();
        sendChunks();
        if (compare && markersChanged) showMarkers();
    }

    @Override
    public void hide() {
        if (viewer == null) return;
        holder.destroy();
        if (viewer.level() == level) {
            for (ChunkPos pos : chunks.keySet()) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
                // The game sends the real chunk again, at a speed the player's connection can handle.
                if (chunk != null && isOnScreen(pos)) viewer.connection.chunkSender.markChunkPendingToSend(chunk);
            }
        }
        chunks.clear();
        open.clear();
        markers.clear();
        changedThisTick.clear();
        changedBefore.clear();
        viewer = null;
        eyes = null;
        center = null;
    }

    @Override
    public void blockChanged(BlockPos pos) {
        if (viewer != null && placement.blockAt(pos.getX(), pos.getY(), pos.getZ()) != null) changedThisTick.add(pos.immutable());
    }

    @Override
    public void chunkSent(ChunkPos pos) {
        if (viewer == null || chunks.remove(pos) == null && !isPartOfBuild(pos)) return;
        markersChanged = true;
        // Look again for missing blocks around the player, because this part may not have been loaded before.
        eyes = null;
    }

    private boolean isPartOfBuild(ChunkPos pos) {
        return !placement.columnsIn(pos).isEmpty();
    }

    /** Whether the player has this chunk. If it is still on its way, it would overwrite our blocks. */
    private boolean isOnScreen(ChunkPos pos) {
        return level.getChunkSource().chunkMap.isChunkTracked(viewer, pos.x(), pos.z());
    }

    private void forgetChunks() {
        if (chunks.keySet().removeIf(pos -> !isOnScreen(pos))) markersChanged = true;
    }

    private void handleChanges(Update update) {
        for (BlockPos pos : changedBefore) {
            BlockState real = realBlock(pos);
            if (real == null) continue;
            BlockState expected = placement.blockAt(pos.getX(), pos.getY(), pos.getZ());
            BuildChecker.Result result = BuildChecker.check(expected, real);
            ShownChunk chunk = chunks.get(ChunkPos.containing(pos));
            if (chunk != null && (result == BuildChecker.Result.WRONG ? chunk.wrong.add(pos) : chunk.wrong.remove(pos))) markersChanged = true;

            boolean missing = result == BuildChecker.Result.MISSING;
            if (open.containsKey(pos) && !missing) close(pos);
            else if (!open.containsKey(pos) && missing && isWithin(pos, OPEN_RADIUS)) open(pos, expected);
            update.set(pos, missing && !open.containsKey(pos) ? expected : real);
        }
        changedBefore = changedThisTick;
        changedThisTick = new HashSet<>();
    }

    /** Lets the space without pretend blocks follow the player. */
    private void moveOpening(Update update) {
        BlockPos newEyes = BlockPos.containing(viewer.getEyePosition());
        if (newEyes.equals(eyes)) return;
        eyes = newEyes;
        for (BlockPos pos : List.copyOf(open.keySet())) {
            if (isWithin(pos, CLOSE_RADIUS)) continue;
            close(pos);
            update.set(pos, placement.blockAt(pos.getX(), pos.getY(), pos.getZ()));
        }
        int radius = (int) Math.ceil(OPEN_RADIUS);
        for (BlockPos pos : BlockPos.betweenClosed(eyes.offset(-radius, -radius, -radius), eyes.offset(radius, radius, radius))) {
            if (!isWithin(pos, OPEN_RADIUS) || open.containsKey(pos)) continue;
            BlockState expected = placement.blockAt(pos.getX(), pos.getY(), pos.getZ());
            if (expected == null) continue;
            BlockState real = realBlock(pos);
            if (real == null || BuildChecker.check(expected, real) != BuildChecker.Result.MISSING) continue;
            open(pos.immutable(), expected);
            update.set(pos.immutable(), real);
        }
    }

    private boolean isWithin(BlockPos pos, double radius) {
        return eyes != null && pos.distSqr(eyes) <= radius * radius;
    }

    private void open(BlockPos pos, BlockState state) {
        BlockPos inBuild = placement.toSchematic(pos.getX(), pos.getY(), pos.getZ());
        BlockDisplayElement display = null;
        if (state.getRenderShape() != RenderShape.INVISIBLE
                && !placement.schematic().grid().isHidden(inBuild.getX(), inBuild.getY(), inBuild.getZ())) {
            display = new BlockDisplayElement(state);
            // A display draws from its corner, so move it back to fill exactly one block.
            display.setTranslation(new Vector3f(-0.5f, 0, -0.5f));
            display.setDisplaySize(1.5f, 1);
            display.setOverridePos(Vec3.atBottomCenterOf(pos));
            holder.addElement(display);
        }
        open.put(pos, display);
    }

    private void close(BlockPos pos) {
        BlockDisplayElement display = open.remove(pos);
        if (display != null) holder.removeElement(display);
    }

    /** Null if that part of the world isn't loaded. */
    private BlockState realBlock(BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null || level.isOutsideBuildHeight(pos.getY()) ? null : chunk.getBlockState(pos);
    }

    /** Sends the next parts of the build, nearest first. */
    private void sendChunks() {
        BlockPos from = placement.origin();
        BlockPos to = from.offset(placement.size()).offset(-1, -1, -1);
        int radius = level.getServer().getPlayerList().getViewDistance() + 1;
        List<ChunkPos> unfinished = new ArrayList<>();
        for (int x = Math.max(center.x() - radius, from.getX() >> 4); x <= Math.min(center.x() + radius, to.getX() >> 4); x++) {
            for (int z = Math.max(center.z() - radius, from.getZ() >> 4); z <= Math.min(center.z() + radius, to.getZ() >> 4); z++) {
                ChunkPos pos = new ChunkPos(x, z);
                ShownChunk chunk = chunks.get(pos);
                if (chunk == null ? isOnScreen(pos) : !chunk.isFinished()) unfinished.add(pos);
            }
        }
        if (unfinished.isEmpty()) return;
        unfinished.sort(Comparator.comparingInt(this::distance));

        long end = System.nanoTime() + SEND_NANOS;
        int sent = 0;
        for (ChunkPos pos : unfinished) {
            LevelChunk world = level.getChunkSource().getChunkNow(pos.x(), pos.z());
            if (world == null) continue;
            ShownChunk chunk = chunks.computeIfAbsent(pos, ShownChunk::new);
            while (!chunk.isFinished()) {
                if (sent >= SECTIONS_PER_TICK || System.nanoTime() > end) return;
                if (chunk.sendNextSection(world)) sent++;
            }
        }
    }

    private int distance(ChunkPos pos) {
        return Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z()));
    }

    private void showMarkers() {
        markersChanged = false;
        Set<GhostBox> wanted = new HashSet<>();
        chunks.forEach((pos, chunk) -> {
            if (distance(pos) > MARKER_CHUNKS) return;
            Map<BlockPos, BlockState> wrong = new HashMap<>();
            chunk.wrong.stream().limit(MAX_MARKERS_PER_CHUNK).forEach(block -> wrong.put(block, WRONG_MARKER));
            wanted.addAll(GhostBox.join(wrong, true));
        });
        markers.entrySet().removeIf(entry -> {
            if (wanted.contains(entry.getKey())) return false;
            holder.removeElement(entry.getValue());
            return true;
        });
        for (GhostBox box : wanted) {
            if (markers.containsKey(box)) continue;
            BlockDisplayElement display = box.createDisplayInWorld();
            markers.put(box, display);
            holder.addElement(display);
        }
    }

    private final class ShownChunk {
        private final List<BlockPos> columns;
        private final Set<BlockPos> wrong = new HashSet<>();
        private final int lastSection;
        /** All sections below this one have been sent. */
        private int nextSection;

        private ShownChunk(ChunkPos pos) {
            columns = placement.columnsIn(pos);
            int bottom = Math.max(level.getMinY(), placement.origin().getY());
            int top = Math.min(level.getMaxY(), placement.origin().getY() + placement.size().getY() - 1);
            nextSection = bottom >> 4;
            lastSection = top >> 4;
        }

        private boolean isFinished() {
            return nextSection > lastSection;
        }

        /** False if there was nothing to send. */
        private boolean sendNextSection(LevelChunk world) {
            int section = nextSection++;
            int bottom = Math.max(section << 4, Math.max(level.getMinY(), placement.origin().getY()));
            int top = Math.min((section << 4) + 15, Math.min(level.getMaxY(), placement.origin().getY() + placement.size().getY() - 1));
            Update update = new Update();
            for (BlockPos column : columns) {
                for (int y = bottom; y <= top; y++) {
                    BlockState expected = placement.blockAt(column.getX(), y, column.getZ());
                    if (expected == null) continue;
                    BlockPos pos = column.atY(y);
                    switch (BuildChecker.check(expected, world.getBlockState(pos))) {
                        case MISSING -> {
                            if (!open.containsKey(pos)) update.set(pos, expected);
                        }
                        case WRONG -> {
                            wrong.add(pos);
                            markersChanged = true;
                        }
                        default -> { }
                    }
                }
            }
            return update.send();
        }
    }

    /** Blocks for the player's game, put together per section so they take few packets. */
    private final class Update {
        private final Map<SectionPos, LevelChunkSection> states = new HashMap<>();
        private final Map<SectionPos, ShortSet> positions = new HashMap<>();

        private void set(BlockPos pos, BlockState state) {
            // Parts that haven't been sent yet still get the right block later.
            ShownChunk chunk = chunks.get(ChunkPos.containing(pos));
            if (chunk == null || pos.getY() >> 4 >= chunk.nextSection) return;
            SectionPos section = SectionPos.of(pos);
            states.computeIfAbsent(section, key -> new LevelChunkSection(level.palettedContainerFactory()))
                    .setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state);
            positions.computeIfAbsent(section, key -> new ShortOpenHashSet()).add(SectionPos.sectionRelativePos(pos));
        }

        private boolean send() {
            positions.forEach((section, blocks) ->
                    viewer.connection.send(new ClientboundSectionBlocksUpdatePacket(section, blocks, states.get(section))));
            return !positions.isEmpty();
        }
    }
}
