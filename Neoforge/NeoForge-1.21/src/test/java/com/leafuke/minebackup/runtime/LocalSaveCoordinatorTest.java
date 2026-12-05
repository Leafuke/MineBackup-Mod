package com.leafuke.minebackup.runtime;

import net.minecraft.world.level.storage.DimensionDataStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class LocalSaveCoordinatorTest {
    @TempDir File folder;

    @Test
    void synchronousStorageAddsNoPendingWrite() {
        var writes = new ArrayList<CompletableFuture<?>>();
        LocalSaveCoordinator.collectSavedDataWrites(new DimensionDataStorage(folder, null, null), writes);
        assertTrue(writes.isEmpty());
    }

    @Test
    void collectsTheActualWriteFutureFromEveryAsyncStorage() {
        var first = new AsyncStorage(folder);
        var second = new AsyncStorage(folder);
        var writes = new ArrayList<CompletableFuture<?>>();
        LocalSaveCoordinator.collectSavedDataWrites(first, writes);
        LocalSaveCoordinator.collectSavedDataWrites(second, writes);
        assertEquals(List.of(first.pending, second.pending), writes);
        var drained = CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
        first.pending.complete(null);
        assertFalse(drained.isDone());
        var failure = new IllegalStateException("saved-data write failed");
        second.pending.completeExceptionally(failure);
        assertSame(failure, assertThrows(CompletionException.class, drained::join).getCause());
    }

    private static final class AsyncStorage extends DimensionDataStorage implements PendingSavedDataWrites {
        private final CompletableFuture<Void> pending = new CompletableFuture<>();

        AsyncStorage(File folder) {
            super(folder, null, null);
        }

        @Override
        public CompletableFuture<?> minebackup$pendingWrites() {
            return pending;
        }
    }
}
