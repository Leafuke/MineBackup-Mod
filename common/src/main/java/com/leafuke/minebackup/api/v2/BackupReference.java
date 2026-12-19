package com.leafuke.minebackup.api.v2;

import java.util.Objects;
import java.util.UUID;

/** Exact archive within a backend domain and source. */
public record BackupReference(UUID domainId, String targetRef, BackupId backupId) {
    public BackupReference {
        Objects.requireNonNull(domainId);
        Objects.requireNonNull(backupId);
        if (Objects.requireNonNull(targetRef).isBlank()) throw new IllegalArgumentException("Missing source");
    }
}
