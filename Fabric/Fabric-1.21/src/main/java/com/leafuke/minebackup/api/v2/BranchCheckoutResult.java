package com.leafuke.minebackup.api.v2;

import java.util.Optional;

public record BranchCheckoutResult(Outcome outcome, BranchTip target, Optional<OperationFailure> failure) {
    public enum Outcome {
        SWITCHED, ALREADY_CURRENT, SWITCHED_REJOIN_FAILED, RESTART_HANDOFF_ACCEPTED,
        STALE_TARGET, REJECTED, UNSUPPORTED, CANCELLED, FAILED, UNCONFIRMED
    }
    public static BranchCheckoutResult refused(BranchTip target, OperationFailure failure) {
        Outcome outcome = failure.code() == OperationFailure.Code.UNSUPPORTED ? Outcome.UNSUPPORTED
                : failure.message().equals("stale_branch") || failure.message().equals("stale_binding") ? Outcome.STALE_TARGET : Outcome.REJECTED;
        return new BranchCheckoutResult(outcome, target, Optional.of(failure));
    }
}
