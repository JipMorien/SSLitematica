package com.jip.sslitematica.mixin;

import com.jip.sslitematica.BlueprintCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells us when a player gets a chunk, because that replaces everything their game showed there. */
@Mixin(PlayerChunkSender.class)
abstract class ChunkSentMixin {
    @Inject(method = "sendChunk", at = @At("TAIL"))
    private static void sslitematica$onSent(ServerGamePacketListenerImpl listener, ServerLevel level, LevelChunk chunk, CallbackInfo info) {
        BlueprintCommand.chunkSent(listener.player, chunk.getPos());
    }
}
