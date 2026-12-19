package com.leafuke.minebackup.api.v2;

import java.util.Objects;

public record BranchCheckoutRequest(String callerId, BranchSelection selection, OperationPresentation presentation) {
    public BranchCheckoutRequest {
        callerId = CallerId.normalize(callerId);
        Objects.requireNonNull(selection);
        Objects.requireNonNull(presentation);
    }
    public static BranchCheckoutRequest create(String callerId, BranchSelection selection) {
        return new BranchCheckoutRequest(callerId, selection, OperationPresentation.defaults());
    }
}
