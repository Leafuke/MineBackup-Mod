package com.leafuke.minebackup.runtime;

import net.minecraft.server.world.ServerWorld;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class StateWrites {
    private StateWrites() {}

    static void collect(ServerWorld world, List<CompletableFuture<?>> writes) {
        var state = (com.leafuke.minebackup.mixin.StateWritesAccessor) world.getPersistentStateManager();
        writes.add(state.minebackup$pending());
    }
}
