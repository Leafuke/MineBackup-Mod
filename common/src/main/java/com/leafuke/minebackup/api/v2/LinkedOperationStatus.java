package com.leafuke.minebackup.api.v2;

import java.util.Optional;
import java.util.UUID;

/** A read-only observation. A missing snapshot leaves the backend outcome unconfirmed. */
public record LinkedOperationStatus(
        UUID domainId,
        UUID operationId,
        Optional<Snapshot> snapshot,
        Optional<OperationFailure> failure) {
    public record Snapshot(
            String kind,
            String targetRef,
            long revision,
            String state,
            Optional<String> outcome,
            Optional<String> disk,
            boolean recoveryPending,
            Optional<String> reopen,
            Optional<String> followUp,
            Optional<BranchTip> branchTip,
            boolean handoffConfirmed,
            Optional<CloudOperationResult> cloudResult,
            Optional<BackupId> restoredBackup) {
        public Snapshot(String kind, String targetRef, long revision, String state, Optional<String> outcome,
                        Optional<String> disk, boolean recoveryPending, Optional<String> reopen, Optional<String> followUp,
                        Optional<BranchTip> branchTip, boolean handoffConfirmed, Optional<CloudOperationResult> cloudResult) {
            this(kind, targetRef, revision, state, outcome, disk, recoveryPending, reopen, followUp,
                    branchTip, handoffConfirmed, cloudResult, Optional.empty());
        }
        public Snapshot(String kind, String targetRef, long revision, String state, Optional<String> outcome,
                        Optional<String> disk, boolean recoveryPending, Optional<String> reopen, Optional<String> followUp,
                        Optional<BranchTip> branchTip, boolean handoffConfirmed) {
            this(kind, targetRef, revision, state, outcome, disk, recoveryPending, reopen, followUp, branchTip, handoffConfirmed, Optional.empty());
        }
        public Snapshot(String kind, String targetRef, long revision, String state, Optional<String> outcome,
                        Optional<String> disk, boolean recoveryPending, Optional<String> reopen, Optional<String> followUp) {
            this(kind, targetRef, revision, state, outcome, disk, recoveryPending, reopen, followUp, Optional.empty(), false);
        }
    }
}
