package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class AutoSaveController implements HotSaveCoordinator.WorldSave<MinecraftServer> {
    private final List<ServerLevel> frozenLevels = new ArrayList<>();
    private final Set<ServerLevel> observedLevels = new HashSet<>();
    private UUID owner;
    private MinecraftServer frozenServer;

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
        for (ServerLevel level : server.getAllLevels()) {
            if (level == null) {
                observedLevels.clear();
                return false;
            }
            observedLevels.add(level);
        }
        if (observedLevels.isEmpty()) return false;
        for (ServerLevel level : observedLevels) {
            if (!level.noSave) {
                level.noSave = true;
                frozenLevels.add(level);
            }
        }
        owner = token;
        frozenServer = server;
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
        for (ServerLevel level : frozenLevels) {
            level.noSave = false;
        }
        frozenLevels.clear();
        observedLevels.clear();
        owner = null;
        frozenServer = null;
        MineBackup.LOGGER.info("Auto-save resumed.");
    }

    @Override
    public synchronized boolean continuous(MinecraftServer server) {
        if (owner == null) return false;
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) {
            if (level == null || !level.noSave || !observedLevels.contains(level)) return false;
            count++;
        }
        return count == observedLevels.size();
    }

    synchronized boolean defersRegionWrites(ServerLevel level) {
        return owner != null && level.noSave && observedLevels.contains(level);
    }

    synchronized boolean isFrozen(MinecraftServer server) {
        return frozenServer == server;
    }

    @Override
    public void execute(MinecraftServer server, Runnable task) {
        server.executeIfPossible(task);
    }
}
