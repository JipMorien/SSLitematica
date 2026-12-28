package com.jip.sslitematica.mixin;

import com.jip.sslitematica.BlueprintCommand;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells us about every changed block that is sent to players. Fabric has no event for this. */
@Mixin(ServerLevel.class)
abstract class BlockChangeMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void sslitematica$onChange(BlockPos pos, BlockState before, BlockState after, int flags, CallbackInfo info) {
        BlueprintCommand.blockChanged((ServerLevel) (Object) this, pos);
    }
}
