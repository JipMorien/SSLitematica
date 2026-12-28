package com.jip.sslitematica;

import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import it.unimi.dsi.fastutil.shorts.ShortSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.HashMap;
import java.util.Map;

/** Blocks for one player's game, put together per section so they take few packets. The world doesn't change. */
final class BlockUpdates {
    private final ServerLevel level;
    private final Map<SectionPos, LevelChunkSection> states = new HashMap<>();
    private final Map<SectionPos, ShortSet> positions = new HashMap<>();

    BlockUpdates(ServerLevel level) {
        this.level = level;
    }

    void set(BlockPos pos, BlockState state) {
        SectionPos section = SectionPos.of(pos);
        states.computeIfAbsent(section, key -> new LevelChunkSection(level.palettedContainerFactory()))
                .setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state);
        positions.computeIfAbsent(section, key -> new ShortOpenHashSet()).add(SectionPos.sectionRelativePos(pos));
    }

    /** False if there was nothing to send. */
    boolean send(ServerPlayer player) {
        positions.forEach((section, blocks) ->
                player.connection.send(new ClientboundSectionBlocksUpdatePacket(section, blocks, states.get(section))));
        return !positions.isEmpty();
    }
}
