package com.jip.sslitematica.mixin;

import com.jip.sslitematica.PlacementStick;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the stick about every left-click. Fabric only has an event for clicks on a block or a mob. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class LeftClickMixin {
    @Shadow
    public ServerPlayer player;

    // This spot is after the game has moved the packet to the server thread, so it's safe to change things.
    @Inject(method = "handlePunch", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V"))
    private void sslitematica$onPunch(ServerboundPunchPacket packet, CallbackInfo info) {
        PlacementStick.leftClick(player);
    }
}
