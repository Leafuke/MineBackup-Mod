package com.leafuke.minebackup.api.v2;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface CloudOperationHandle extends OperationHandle<CloudOperationResult> {
    /** True once a receipt from the backend confirms admission. */
    CompletionStage<Boolean> accepted();

    static CloudOperationHandle unsupported(String callerId) {
        class Rejected extends CompletedOperationHandle<CloudOperationResult> implements CloudOperationHandle {
            Rejected() { super(callerId, CloudOperationResult.failed(CloudOperationResult.Outcome.FAILED,
                    new OperationFailure(OperationFailure.Code.UNSUPPORTED, "unsupported_option"))); }
            public CompletionStage<Boolean> accepted() { return CompletableFuture.completedFuture(false); }
        }
        return new Rejected();
    }
}
