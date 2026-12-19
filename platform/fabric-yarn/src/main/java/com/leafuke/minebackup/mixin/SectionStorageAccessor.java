package com.leafuke.minebackup.mixin;

import net.minecraft.world.storage.ChunkPosKeyedStorage;
import net.minecraft.world.storage.SerializingRegionBasedStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SerializingRegionBasedStorage.class)
public interface SectionStorageAccessor {
    @Accessor("storageAccess")
    ChunkPosKeyedStorage minebackup$regionStorage();
}
