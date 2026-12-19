package com.leafuke.minebackup.runtime;

import java.util.concurrent.CompletableFuture;

/** Implemented by saved-data storage on Minecraft versions with asynchronous writes. */
public interface PendingSavedDataWrites {
    CompletableFuture<?> minebackup$pendingWrites();
}
