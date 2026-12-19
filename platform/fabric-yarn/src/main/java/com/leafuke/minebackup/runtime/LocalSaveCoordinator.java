package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.mixin.SectionStorageAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;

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
            server.getPlayerManager().saveAllPlayerData();
        } catch (RuntimeException exception) {
            playersSaved = false;
            MineBackup.LOGGER.error("Failed to save player data before MineBackup operation", exception);
        }

        try {
            boolean worldSaved = server.save(true, true, true);
            return playersSaved && worldSaved;
        } catch (RuntimeException exception) {
            MineBackup.LOGGER.error("Failed to save world data before MineBackup operation", exception);
            return false;
        }
    }

    static CompletableFuture<Void> drainHotSaveWrites(MinecraftServer server) {
        List<CompletableFuture<?>> writes = new ArrayList<>();
        for (ServerWorld world : server.getWorlds()) {
            // A full chunk save can leave dirty POI for chunks without a loaded holder.
            var poi = world.getPointOfInterestStorage();
            poi.tick(() -> true);
            writes.add(((SectionStorageAccessor) poi).minebackup$regionStorage().completeAll(true));
            StateWrites.collect(world, writes);
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
    }
}
