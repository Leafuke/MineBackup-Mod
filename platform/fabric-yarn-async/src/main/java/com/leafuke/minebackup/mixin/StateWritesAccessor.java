package com.leafuke.minebackup.mixin;

import net.minecraft.world.PersistentStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

@Mixin(PersistentStateManager.class)
public interface StateWritesAccessor {
    @Accessor("savingFuture")
    CompletableFuture<?> minebackup$pending();
}
