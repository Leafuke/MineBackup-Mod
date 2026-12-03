package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.mixin.SectionStorageAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentStateManager;

import java.lang.reflect.Field;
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
        Field pendingSave = pendingStateSaveField();
        List<CompletableFuture<?>> writes = new ArrayList<>();
        for (ServerWorld world : server.getWorlds()) {
            // A full chunk save can leave dirty POI for chunks without a loaded holder.
            var poi = world.getPointOfInterestStorage();
            poi.tick(() -> true);
            writes.add(((SectionStorageAccessor) poi).minebackup$regionStorage().completeAll(true));
            if (pendingSave != null) {
                try {
                    writes.add((CompletableFuture<?>) pendingSave.get(world.getPersistentStateManager()));
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("Cannot observe persistent state writes", e);
                }
            }
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture<?>[]::new));
    }

    private static Field pendingStateSaveField() {
        var loader = FabricLoader.getInstance();
        String version = loader.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString();
        // PersistentStateManager.save() runs synchronously in these two releases.
        if ("1.21".equals(version) || "1.21.1".equals(version)) return null;
        String fieldName = loader.getMappingResolver().mapFieldName("intermediary", "net.minecraft.class_26",
                "field_52688", "Ljava/util/concurrent/CompletableFuture;");
        try {
            Field field = PersistentStateManager.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Cannot observe persistent state writes in Minecraft " + version, e);
        }
    }
}
