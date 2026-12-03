package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.mixin.SavedDataStorageAccessor;
import com.leafuke.minebackup.mixin.SectionStorageAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class LocalSaveCoordinator {
    private LocalSaveCoordinator() {
    }

    public static boolean save(MinecraftServer server) {
        if (server == null) {
            return false;
        }

        boolean playersSaved = true;
        try {
            server.getPlayerList().saveAll();
        } catch (RuntimeException exception) {
            playersSaved = false;
            MineBackup.LOGGER.error("Failed to save player data before MineBackup operation", exception);
        }

        try {
            boolean worldSaved = server.saveAllChunks(true, true, true);
            return playersSaved && worldSaved;
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.error("Failed to save world data before MineBackup operation", exception);
            return false;
        }
    }

    static CompletableFuture<Void> drainHotSaveWrites(MinecraftServer server) {
        List<CompletableFuture<?>> writes = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            // Vanilla flushAll queues dirty POI sections. This storage has its own I/O worker.
            var poiStorage = (SectionStorageAccessor) level.getPoiManager();
            writes.add(poiStorage.minebackup$regionStorage().synchronize(true));
            // In 1.21.11 the overworld's DimensionDataStorage also holds global saved data.
            // A previous autosave's writes can remain pending after saveAndJoin.
            writes.add(((SavedDataStorageAccessor) level.getDataStorage()).minebackup$pendingWrites());
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
    }
}
