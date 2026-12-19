package com.leafuke.minebackup.mixin;

import com.leafuke.minebackup.runtime.PendingSavedDataWrites;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

@Mixin(DimensionDataStorage.class)
public interface SavedDataStorageAccessor extends PendingSavedDataWrites {
    @Override
    @Accessor("pendingWriteFuture")
    CompletableFuture<?> minebackup$pendingWrites();
}
