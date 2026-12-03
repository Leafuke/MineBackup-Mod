package com.leafuke.minebackup.runtime;

import com.google.gson.JsonObject;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.*;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

final class CloudOperations {
    private static final class Handle extends AbstractOperationHandle<CloudOperationResult> implements CloudOperationHandle {
        final CompletableFuture<Boolean> admitted = new CompletableFuture<>();
        public CompletionStage<Boolean> accepted() { return admitted.minimalCompletionStage(); }
        final InteropClient.Binding binding;
        final BackupReference backup;
        Handle(String caller, InteropClient.Binding binding, BackupReference backup) {
            super(UUID.randomUUID(), CallerId.normalize(caller), OperationPhase.SUBMITTING);
            this.binding = binding;
            this.backup = backup;
        }
        String kind() { return backup == null ? "cloudHistoryPull" : "cloudUpload"; }
    }

    private final Map<UUID, Handle> pending = new ConcurrentHashMap<>();
    private final InteropRequests gateway;
    private final ScheduledExecutorService timers;

    CloudOperations(InteropRequests gateway, ScheduledExecutorService timers) {
        this.gateway = gateway;
        this.timers = timers;
    }

    CloudOperationHandle start(String caller, BackupReference backup, InteropClient.Binding b) {
        var client = gateway.client();
        var h = new Handle(caller, b, backup);
        h.completion().whenComplete((r, err) -> h.admitted.complete(false));
        OperationFailure failure = null;
        if (b == null) failure = gateway.unavailableBackup();
        else if (client.binding() != b || b.id() == null || backup != null && (!backup.domainId().equals(b.endpoint().domain()) || !backup.targetRef().equals(b.choice().target())))
            failure = new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "stale_binding");
        else if (!b.choice().capabilities().contains(h.kind()))
            failure = new OperationFailure(OperationFailure.Code.UNSUPPORTED, "cloud_unavailable");
        if (failure != null) {
            h.finish(OperationPhase.REJECTED, CloudOperationResult.failed(CloudOperationResult.Outcome.FAILED, failure));
            return h;
        }
        pending.put(h.id(), h);
        try {
            var timeout = timers.schedule(() -> uncertain(h.id()), 15, TimeUnit.MINUTES);
            h.completion().whenComplete((ignored, e) -> { timeout.cancel(false); pending.remove(h.id(), h); });
            var opts = backup == null ? new JsonObject() : InteropWire.object("backupRef", backup.backupId().value());
            client.submit(b, h.id(), h.kind(), null, opts).whenComplete((receipt, err) -> {
                if (err != null) h.finish(OperationPhase.REJECTED, CloudOperationResult.failed(
                        CloudOperationResult.Outcome.FAILED, KnotLinkCommunicationException.failure(err)));
                else if (receipt.has("observation")) uncertain(h.id());
                else { h.admitted.complete(true); h.transition(OperationPhase.RUNNING); }
            });
        } catch (RejectedExecutionException stopped) {
            pending.remove(h.id());
            uncertain(h);
        }
        return h;
    }

    void uncertain(UUID id) { var h = pending.get(id); if (h != null) uncertain(h); }
    private static void uncertain(Handle h) {
        h.finish(OperationPhase.FAILED, CloudOperationResult.failed(CloudOperationResult.Outcome.UNCONFIRMED,
                new OperationFailure(OperationFailure.Code.CROSS_PROCESS_STATE_UNCERTAIN, "result_unknown")));
    }
    void close() { pending.values().forEach(CloudOperations::uncertain); }

    void observe(InteropSnapshot s) {
        var h = pending.get(s.operation());
        if (h == null) return;
        if (!s.kind().equals(h.kind()) || !s.target().equals(h.binding.choice().target()) || s.state().equals("unresolved")) { uncertain(h); return; }
        h.admitted.complete(true);
        if (s.result() == null) return;
        try {
            var status = result(s, h.backup);
            h.finish(switch (status.outcome()) {
                case SUCCEEDED -> OperationPhase.SUCCEEDED;
                case CANCELLED -> OperationPhase.CANCELLED;
                default -> OperationPhase.FAILED;
            }, status);
        } catch (IOException | IllegalArgumentException invalid) { uncertain(h); }
    }

    private static OptionalInt count(JsonObject o, String key) throws IOException {
        return o.has(key) ? OptionalInt.of((int)InteropWire.integer(o, key, 0, Integer.MAX_VALUE)) : OptionalInt.empty();
    }
    private static CloudOperationResult.Publication publication(JsonObject o, String key) throws IOException {
        return CloudOperationResult.Publication.valueOf(InteropWire.string(o, key).toUpperCase(Locale.ROOT));
    }

    static CloudOperationResult result(InteropSnapshot s, BackupReference expected) throws IOException {
        var o = s.result();
        var outcome = CloudOperationResult.Outcome.valueOf(InteropWire.string(o, "outcome").toUpperCase(Locale.ROOT));
        Optional<CloudOperationResult.Upload> upload = Optional.empty();
        Optional<CloudOperationResult.History> history = Optional.empty();
        if (s.kind().equals("cloudUpload") && (o.has("archive") || outcome == CloudOperationResult.Outcome.SUCCEEDED)) {
            var id = BackupId.of(InteropWire.string(o, "backupRef"));
            if (expected != null && !id.equals(expected.backupId())) throw new IOException("wrong_backup");
            upload = Optional.of(new CloudOperationResult.Upload(id, publication(o,"archive"), publication(o,"metadata"), publication(o,"index")));
        }
        if (s.kind().equals("cloudHistoryPull") && (o.has("unit") || outcome == CloudOperationResult.Outcome.SUCCEEDED)) {
            var unit = CloudOperationResult.Unit.valueOf(InteropWire.string(o, "unit").toUpperCase(Locale.ROOT));
            history = Optional.of(new CloudOperationResult.History(unit, (int)InteropWire.integer(o,"imported",0,Integer.MAX_VALUE),
                    count(o,"duplicates"), count(o,"unmatched"), (int)InteropWire.integer(o,"conflicts",0,Integer.MAX_VALUE)));
        }
        var failure = outcome == CloudOperationResult.Outcome.FAILED
                ? Optional.of(new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, InteropWire.string(o, "code")))
                : Optional.<OperationFailure>empty();
        return new CloudOperationResult(outcome, upload, history, failure);
    }
}
