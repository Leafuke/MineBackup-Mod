package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.MineBackup;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.world.ServerEntityManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerWorld.class)
abstract class ServerLevelMixin {
    @Redirect(
            method = "tick(Ljava/util/function/BooleanSupplier;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/world/ServerEntityManager;tick()V"))
    private void minebackup$deferEntityUnloads(ServerEntityManager<?> entities) {
        if (MineBackup.defersRegionWrites((ServerWorld) (Object) this)) {
            ((ServerEntityManagerInvoker) entities).minebackup$loadChunks();
        } else {
            entities.tick();
        }
    }
}
