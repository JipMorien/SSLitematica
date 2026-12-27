package com.jip.sslitematica.mixin;

import com.jip.sslitematica.MaterialList;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells us which player pressed a button in the material list. Fabric has no event for this. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class DialogAnswerMixin {
    // This spot is after the game has moved the packet to the server thread, so it's safe to change things.
    @Inject(method = "handleCustomClickAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;handleCustomClickAction(Lnet/minecraft/resources/Identifier;Ljava/util/Optional;)V"))
    private void sslitematica$onAnswer(ServerboundCustomClickActionPacket packet, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl listener) {
            MaterialList.onAnswer(listener.player, packet.id(), packet.payload());
        }
    }
}
