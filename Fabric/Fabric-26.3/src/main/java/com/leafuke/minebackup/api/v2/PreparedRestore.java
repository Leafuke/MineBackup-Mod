package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A single-use submission bound to the original world and backend. Preparation performs no
 * mutation and takes no operation lock. Persist id() before submit(). Close abandons an unused
 * preparation and never cancels a submitted restore.
 */
public final class PreparedRestore implements AutoCloseable {
    private final UUID id;
    private Supplier<OperationHandle<RestoreResult>> action;

    public PreparedRestore(UUID id, Supplier<OperationHandle<RestoreResult>> action) {
        this.id = Objects.requireNonNull(id);
        this.action = Objects.requireNonNull(action);
    }

    public UUID id() { return id; }

    public OperationHandle<RestoreResult> submit() {
        Supplier<OperationHandle<RestoreResult>> once;
        synchronized (this) {
            if (action == null) throw new IllegalStateException("Restore preparation consumed");
            once = action;
            action = null;
        }
        return once.get();
    }

    @Override public synchronized void close() { action = null; }
}
