package com.leafuke.minebackup.api.v2;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Catalog metadata for one exact backend backup reference. */
public record BackupDetail(
        BackupId backupId,
        Optional<Instant> createdAt,
        Optional<String> comment,
        Optional<String> label) {
    public BackupDetail {
        Objects.requireNonNull(backupId, "backupId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(comment, "comment");
        Objects.requireNonNull(label, "label");
    }
}
