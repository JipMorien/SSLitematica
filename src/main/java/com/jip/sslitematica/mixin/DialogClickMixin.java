package com.jip.sslitematica.mixin;

import com.jip.sslitematica.BlueprintMenu;
import com.jip.sslitematica.MaterialList;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells us which player clicked something in one of our windows. Fabric has no event for this. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class DialogClickMixin {
    // This spot is after the game has moved the packet to the server thread, so it's safe to change things.
    @Inject(method = "handleCustomClickAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;handleCustomClickAction(Lnet/minecraft/resources/Identifier;Ljava/util/Optional;)V"))
    private void sslitematica$onClick(ServerboundCustomClickActionPacket packet, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl listener) {
            MaterialList.onClick(listener.player, packet.id(), packet.payload());
            BlueprintMenu.onClick(listener.player, packet.id(), packet.payload());
        }
    }
}
