package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.mixin.SectionStorageAccessor;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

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
            // 1.20 saves SavedData and drains chunk and entity workers synchronously.
            // POI is separate and may have dirty sections outside the saved chunks.
            var poi = level.getPoiManager();
            var storage = (SectionStorageAccessor) poi;
            for (long section : storage.minebackup$dirtySections().toLongArray()) {
                ChunkPos chunk = SectionPos.of(section).chunk();
                poi.flush(chunk);
            }
            writes.add(storage.minebackup$worker().synchronize(true));
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
    }
}
