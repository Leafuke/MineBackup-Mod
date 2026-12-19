package com.leafuke.minebackup.api.v2;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Read-only catalog result. Entry order is unspecified. */
public record BackupCatalogDetailsResult(
        BackupCatalogResult.Outcome outcome,
        List<BackupDetail> entries,
        Optional<OperationFailure> failure) {
    public BackupCatalogDetailsResult {
        Objects.requireNonNull(outcome, "outcome");
        entries = List.copyOf(entries);
        Objects.requireNonNull(failure, "failure");
    }
}
