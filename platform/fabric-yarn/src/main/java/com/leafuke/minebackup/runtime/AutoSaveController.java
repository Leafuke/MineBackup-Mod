package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class AutoSaveController implements HotSaveCoordinator.WorldSave<MinecraftServer> {
    private final List<ServerWorld> frozenLevels = new ArrayList<>();
    private final Set<ServerWorld> observedLevels = new HashSet<>();
    private UUID owner;

    @Override
    public boolean save(MinecraftServer server) {
        return LocalSaveCoordinator.save(server);
    }

    @Override
    public synchronized boolean freeze(MinecraftServer server, UUID token) {
        if (owner != null) {
            MineBackup.LOGGER.warn("Ignoring duplicate request to freeze auto-save.");
            return false;
        }

        observedLevels.clear();
        for (ServerWorld level : server.getWorlds()) {
            if (level == null) {
                observedLevels.clear();
                return false;
            }
            observedLevels.add(level);
        }
        if (observedLevels.isEmpty()) return false;
        for (ServerWorld level : observedLevels) {
            if (!level.savingDisabled) {
                level.savingDisabled = true;
                frozenLevels.add(level);
            }
        }
        owner = token;
        MineBackup.LOGGER.info("Auto-save frozen for {} dimensions.", frozenLevels.size());
        return true;
    }

    @Override
    public CompletableFuture<Void> drain(MinecraftServer server) {
        return LocalSaveCoordinator.drainHotSaveWrites(server);
    }

    @Override
    public synchronized void unfreeze(UUID token) {
        if (!token.equals(owner)) return;
        for (ServerWorld level : frozenLevels) {
            level.savingDisabled = false;
        }
        frozenLevels.clear();
        observedLevels.clear();
        owner = null;
        MineBackup.LOGGER.info("Auto-save resumed.");
    }

    @Override
    public synchronized boolean continuous(MinecraftServer server) {
        if (owner == null) return false;
        int count = 0;
        for (ServerWorld level : server.getWorlds()) {
            if (level == null || !level.savingDisabled || !observedLevels.contains(level)) return false;
            count++;
        }
        return count == observedLevels.size();
    }

    synchronized boolean defersRegionWrites(ServerWorld level) {
        return owner != null && level.savingDisabled && observedLevels.contains(level);
    }

    @Override
    public void execute(MinecraftServer server, Runnable task) {
        server.execute(task);
    }
}
