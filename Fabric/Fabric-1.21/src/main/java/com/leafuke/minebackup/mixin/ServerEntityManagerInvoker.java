package com.leafuke.minebackup.mixin;

import net.minecraft.server.world.ServerEntityManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ServerEntityManager.class)
public interface ServerEntityManagerInvoker {
    @Invoker("loadChunks")
    void minebackup$loadChunks();
}
