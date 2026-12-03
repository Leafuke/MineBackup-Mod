package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.MineBackup;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @Inject(method = {"saveEverything", "saveAllChunks"}, at = @At("HEAD"), cancellable = true)
    private void minebackup$beforeSave(
            boolean quiet, boolean flush, boolean force, CallbackInfoReturnable<Boolean> callback) {
        // Even without dimension saves these paths can write player data and level.dat.
        if (!MineBackup.beforeSave((MinecraftServer) (Object) this, force)) {
            callback.setReturnValue(false);
        }
    }
}
