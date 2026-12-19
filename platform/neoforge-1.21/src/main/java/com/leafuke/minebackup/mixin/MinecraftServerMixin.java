package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.MineBackup;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @Inject(method = {"saveEverything(ZZZ)Z", "saveAllChunks(ZZZ)Z"}, at = @At("HEAD"), require = 2)
    private void minebackup$beforeForcedSave(boolean suppressLogs, boolean flush, boolean force,
                                            CallbackInfoReturnable<Boolean> callback) {
        if (force) MineBackup.beforeForcedSave((MinecraftServer) (Object) this);
    }
}
