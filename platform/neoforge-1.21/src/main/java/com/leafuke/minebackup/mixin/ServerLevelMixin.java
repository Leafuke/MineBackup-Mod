package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.MineBackup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @Redirect(
            method = "tick(Ljava/util/function/BooleanSupplier;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;tick()V"))
    private void minebackup$deferEntityUnloads(PersistentEntitySectionManager<?> entities) {
        if (MineBackup.defersRegionWrites((ServerLevel) (Object) this)) {
            ((PersistentEntitySectionManagerInvoker) entities).minebackup$processPendingLoads();
        } else {
            entities.tick();
        }
    }
}
