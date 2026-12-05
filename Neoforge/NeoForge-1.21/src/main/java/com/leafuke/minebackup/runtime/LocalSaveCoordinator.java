package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.mixin.SectionStorageAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.DimensionDataStorage;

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
            var poi = level.getPoiManager();
            // Vanilla drains its dirty POI queue using the storage format of this game version.
            poi.tick(() -> true);
            writes.add(((SectionStorageAccessor) poi).minebackup$regionStorage().synchronize(true));
            collectSavedDataWrites(level.getDataStorage(), writes);
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
    }

    static void collectSavedDataWrites(DimensionDataStorage storage, List<CompletableFuture<?>> writes) {
        // Only the ordinary interface can be loaded when the accessor is skipped on 1.21/1.21.1.
        if (storage instanceof PendingSavedDataWrites asyncStorage) {
            writes.add(asyncStorage.minebackup$pendingWrites());
        }
    }
}
