package com.leafuke.minebackup.runtime;

import net.minecraft.server.world.ServerWorld;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class StateWrites {
    private StateWrites() {}

    static void collect(ServerWorld world, List<CompletableFuture<?>> writes) {
        // PersistentStateManager.save is synchronous on 1.21 and 1.21.1.
    }
}
