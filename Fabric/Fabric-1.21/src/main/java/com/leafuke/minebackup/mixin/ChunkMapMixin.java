package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.MineBackup;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.BooleanSupplier;

@Mixin(ServerChunkLoadingManager.class)
abstract class ChunkMapMixin {
    @Shadow @Final private ServerWorld world;

    @ModifyArg(
            method = "tick(Ljava/util/function/BooleanSupplier;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/poi/PointOfInterestStorage;tick(Ljava/util/function/BooleanSupplier;)V"))
    private BooleanSupplier minebackup$deferPoiWrites(BooleanSupplier timeAvailable) {
        // Keep POI bookkeeping active while deferring region writes.
        return MineBackup.defersRegionWrites(world) ? () -> false : timeAvailable;
    }
}
