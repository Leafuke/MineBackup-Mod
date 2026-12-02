package com.leafuke.minebackup.interop;

import static com.leafuke.minebackup.interop.InteropWire.*;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

public record InteropSnapshot(
        UUID operation,
        String kind,
        String target,
        long rev,
        String state,
        String disk,
        boolean recoveryPending,
        String reopen,
        JsonObject result,
        String followUp,
        Action step,
        boolean warnings,
        UUID branchId,
        UUID branchUpdateId,
        boolean handoffConfirmed) {
    public InteropSnapshot(UUID operation, String kind, String target, long rev, String state, String disk,
                           boolean recoveryPending, String reopen, JsonObject result, String followUp, Action step, boolean warnings) {
        this(operation, kind, target, rev, state, disk, recoveryPending, reopen, result, followUp, step, warnings, null, null, false);
    }

    public record Action(UUID id, String kind, UUID session, String target, UUID releases) {}

    public record Ack(String outcome, Boolean continuous, UUID handoffId) {
        public static Ack of(String outcome) {
            return new Ack(outcome, null, null);
        }
    }

    public static boolean changesWorld(String kind) {
        return "restore".equals(kind) || "checkout".equals(kind);
    }

    public static InteropSnapshot parse(JsonObject o) throws IOException {
        UUID op = uuid(o, "operationId");
        String kind = one(o, "kind", "backup", "backupAll", "restore", "checkout", "setImportance", "cloudUpload", "cloudHistoryPull");
        String target = string(o, "targetRef");
        long rev = integer(o, "rev", 1, 9_007_199_254_740_991L);
        String state = one(o, "state", "queued", "running", "unresolved", "finished");
        String disk = null, reopen = null;
        boolean pending = false;
        String follow = null;
        if (changesWorld(kind)) {
            disk = one(o, "disk", "untouched", "committed", "rolledBack", "unknown");
            reopen = one(o, "reopen", "blocked", "eligible", "notRequested");
            pending = bool(o, "recoveryPending");
            if (o.has("followUp"))
                follow =
                        one(
                                o,
                                "followUp",
                                "waiting",
                                "opened",
                                "scriptStarted",
                                "openFailed",
                                "abandoned",
                                "unconfirmed");
        }
        UUID branch = kind.equals("checkout") ? uuid(o, "branchId") : null;
        UUID update = kind.equals("checkout") ? uuid(o, "updateId") : null;
        boolean handoffConfirmed = o.has("handoffConfirmed") && bool(o, "handoffConfirmed");
        JsonObject result = null;
        if (state.equals("finished")) {
            result = o.getAsJsonObject("result");
            if (result == null) throw new IOException("missing_result");
            String outcome = one(result, "outcome", "succeeded", "failed", "cancelled");
            if (result.has("updatedFiles")) integer(result, "updatedFiles", 0, Integer.MAX_VALUE);
            if (result.has("verified")) bool(result, "verified");
            if (kind.equals("backupAll") && result.has("counts") && result.getAsJsonObject("counts").has("updated"))
                integer(result.getAsJsonObject("counts"), "updated", 0, Integer.MAX_VALUE);
            if (outcome.equals("failed")) string(result, "code");
            if (outcome.equals("succeeded")) {
                if (kind.equals("backup")) {
                    String effect = one(result, "effect", "created", "unchanged", "reused", "copied");
                    if (effect.equals("created") || effect.equals("reused")) string(result, "backupRef");
                    if (effect.equals("copied") && (result.has("backupRef") || result.has("important")))
                        throw new IOException("invalid_copy_receipt");
                }
                if (kind.equals("checkout")) {
                    if (!branch.equals(uuid(result, "branchId")) || !update.equals(uuid(result, "updateId")))
                        throw new IOException("wrong_checkout_target");
                    String effect = one(result, "effect", "already_current", "switched");
                    if (!(effect.equals("already_current") ? "untouched" : "committed").equals(disk) || pending)
                        throw new IOException("invalid_checkout_receipt");
                }
                if (kind.equals("restore") || kind.equals("setImportance"))
                    string(result, "backupRef");
                if (kind.equals("setImportance") || result.has("important"))
                    bool(result, "important");
            }
        }
        Action step = null;
        if (o.has("step")) {
            if (kind.equals("cloudUpload") || kind.equals("cloudHistoryPull")) throw new IOException("invalid_cloud_step");
            var s = o.getAsJsonObject("step");
            String action = one(s, "kind", "saveAndFreeze", "thaw", "saveAndExit", "open");
            one(s, "status", "pending", "claimed");
            integer(s, "remainingMs", 0, Integer.MAX_VALUE);
            if ((action.equals("open") || action.equals("saveAndExit")) && !changesWorld(kind))
                throw new IOException("invalid_action");
            if (action.equals("open")
                    && ("queued".equals(state) || "unresolved".equals(state) || pending || !"eligible".equals(reopen) || "unknown".equals(disk)))
                throw new IOException("unsafe_open");
            step =
                    new Action(
                            uuid(s, "stepId"),
                            action,
                            uuid(s, "sessionId"),
                            string(s, "targetRef"),
                            action.equals("thaw") ? uuid(s, "releasesStepId") : null);
        }
        boolean warnings = o.has("warningCodes") && !o.getAsJsonArray("warningCodes").isEmpty();
        return new InteropSnapshot(
                op, kind, target, rev, state, disk, pending, reopen, result, follow, step,
                warnings, branch, update, handoffConfirmed);
    }

    private static String one(JsonObject o, String key, String... values) throws IOException {
        String s = string(o, key);
        if (!Set.of(values).contains(s)) throw new IOException("invalid_" + key);
        return s;
    }
}
