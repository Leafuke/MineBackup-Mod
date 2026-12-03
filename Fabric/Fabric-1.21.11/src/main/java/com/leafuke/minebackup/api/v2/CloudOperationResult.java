package com.leafuke.minebackup.api.v2;

import java.util.Optional;
import java.util.OptionalInt;

public record CloudOperationResult(Outcome outcome, Optional<Upload> upload, Optional<History> history,
                                   Optional<OperationFailure> failure) {
    public enum Outcome { SUCCEEDED, FAILED, CANCELLED, UNCONFIRMED }
    public enum Publication { UPLOADED, PUBLISHED, ABSENT, PARTIAL, DISABLED, UNCONFIRMED }
    public enum Unit { RECORDS, PACKS }
    public record Upload(BackupId backupId, Publication archive, Publication metadata, Publication index) {}
    public record History(Unit unit, int imported, OptionalInt duplicates, OptionalInt unmatched, int conflicts) {}
    public static CloudOperationResult failed(Outcome outcome, OperationFailure failure) {
        return new CloudOperationResult(outcome, Optional.empty(), Optional.empty(), Optional.of(failure));
    }
}
