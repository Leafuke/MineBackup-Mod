package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropSnapshot;
import java.util.Optional;
import java.util.UUID;

final class BranchCheckoutHandle extends AbstractOperationHandle<BranchCheckoutResult> {
    final BranchCheckoutRequest request;
    final long started;

    BranchCheckoutHandle(BranchCheckoutRequest request, long started) {
        super(UUID.randomUUID(), request.callerId(), OperationPhase.SUBMITTING);
        this.request = request;
        this.started = started;
    }

    BranchCheckoutResult result(BranchCheckoutResult.Outcome outcome, OperationFailure failure) {
        return new BranchCheckoutResult(outcome, request.selection().tip(), Optional.ofNullable(failure));
    }

    static BranchCheckoutHandle refused(BranchCheckoutRequest request, OperationFailure failure) {
        var handle = new BranchCheckoutHandle(request, 0);
        handle.finish(OperationPhase.REJECTED, BranchCheckoutResult.refused(request.selection().tip(), failure));
        return handle;
    }

    BranchCheckoutResult terminal(InteropSnapshot snapshot) {
        var data = snapshot.result();
        if (!snapshot.kind().equals("checkout") || !snapshot.target().equals(request.selection().tip().branch().targetRef())
                || snapshot.recoveryPending() || "unknown".equals(snapshot.disk()))
            return result(BranchCheckoutResult.Outcome.UNCONFIRMED, new OperationFailure(OperationFailure.Code.CROSS_PROCESS_STATE_UNCERTAIN, "result_unknown"));
        // Checkout publishes its terminal receipt after the post-action returns.
        if (data == null || "waiting".equals(snapshot.followUp())) return null;
        String outcome = data.get("outcome").getAsString();
        if (!outcome.equals("succeeded")) {
            String code = data.has("code") ? data.get("code").getAsString() : outcome;
            var failure = new OperationFailure(outcome.equals("cancelled")
                    ? OperationFailure.Code.BACKEND_CANCELLED : OperationFailure.Code.BACKEND_REJECTED, code);
            if (code.equals("stale_branch") || code.equals("stale_binding")) return result(BranchCheckoutResult.Outcome.STALE_TARGET, failure);
            return result(outcome.equals("cancelled") ? BranchCheckoutResult.Outcome.CANCELLED : BranchCheckoutResult.Outcome.FAILED, failure);
        }
        var tip = request.selection().tip();
        if (!tip.branch().branchId().toString().equals(data.get("branchId").getAsString())
                || !tip.updateId().toString().equals(data.get("updateId").getAsString()))
            return result(BranchCheckoutResult.Outcome.UNCONFIRMED, new OperationFailure(OperationFailure.Code.PROTOCOL_ERROR, "invalid_message"));
        if (data.get("effect").getAsString().equals("already_current")) return result(BranchCheckoutResult.Outcome.ALREADY_CURRENT, null);
        if ("scriptStarted".equals(snapshot.followUp())) return result(BranchCheckoutResult.Outcome.RESTART_HANDOFF_ACCEPTED, null);
        if (!"opened".equals(snapshot.followUp()))
            return result(BranchCheckoutResult.Outcome.SWITCHED_REJOIN_FAILED, new OperationFailure(OperationFailure.Code.REJOIN_FAILED, "rejoin_failed"));
        return result(BranchCheckoutResult.Outcome.SWITCHED, null);
    }
}
