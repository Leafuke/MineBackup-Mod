package com.leafuke.minebackup.mixin;

import net.minecraft.world.level.chunk.storage.SectionStorage;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionStorage.class)
public interface SectionStorageAccessor {
    @Accessor("worker")
    IOWorker minebackup$worker();

    @Accessor("dirty")
    LongLinkedOpenHashSet minebackup$dirtySections();
}
