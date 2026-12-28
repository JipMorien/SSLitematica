package com.jip.sslitematica;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

/** Shows a build that has been put down to one player. */
interface WorldView {
    /** Call this every tick, and ask to compare the blocks near the player with the world about twice a second. */
    void tick(ServerPlayer player, boolean compare);

    /** Removes everything from the player's screen. */
    void hide();

    /** A block in this world has changed. */
    default void blockChanged(BlockPos pos) {
    }

    /** The player has just received this chunk, which replaces what their game showed there. */
    default void chunkSent(ChunkPos pos) {
    }
}
