package com.leafuke.minebackup.runtime;

import com.google.gson.JsonObject;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.command.FailureMessages;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropSnapshot;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.concurrent.CompletableFuture;

/** Feedback for one observed operation, bound to its original audience and world. */
final class OperationChat {
    final InteropClient.Binding binding;
    final String target;
    final Component world;
    final OperationPresentation presentation;
    final boolean automatic;
    final boolean manual;
    private final FeedbackRouter router;
    private final BiConsumer<Component, Boolean> audience;
    private final String shortId;
    private String ref;
    private boolean started;
    private boolean terminal;
    private boolean uncertain;
    private boolean recovery;
    private boolean warned;
    private String followUp = "";

    OperationChat(UUID id, InteropClient.Binding binding, String target, Component world, String ref,
            OperationPresentation presentation, String caller, FeedbackRouter router, BiConsumer<Component, Boolean> audience) {
        this.binding = binding;
        this.target = target;
        this.world = world;
        this.ref = ref;
        this.presentation = presentation;
        this.router = router;
        this.audience = audience;
        shortId = id.toString().substring(0, 8);
        automatic = caller.equals("minebackup:auto");
        manual = caller.equals("minebackup:console") || caller.startsWith("minebackup:player:");
    }

    boolean optional() { return presentation.feedbackPolicy() != FeedbackPolicy.CALLER_MANAGED; }
    synchronized boolean presented() { return terminal || uncertain || recovery; }

    synchronized void pinBackup(String exact) {
        if (!exact.isBlank()) ref = exact;
    }

    synchronized Component backup() {
        return ref.isBlank() ? tr("minebackup.message.unknown_file") : Component.literal(ref);
    }

    Component resolve(MessageSlot slot, Component message) {
        return router.resolve(presentation, slot, message, world, backup());
    }

    void progress(Component message) {
        if (optional() && !automatic) audience.accept(message, false);
    }

    void released(boolean normal) {
        if (normal) progress(tr("minebackup.broadcast.autosave.resumed", world));
        else if (optional()) audience.accept(tr("minebackup.broadcast.autosave.interrupted", world), true);
    }

    private void send(MessageSlot slot, Component message, Object... args) {
        if (optional()) audience.accept(router.resolve(presentation, slot, message, args),
                slot == MessageSlot.RESTORE_FAILED || slot == MessageSlot.BACKUP_FAILED);
    }

    synchronized void unknown(boolean restore) {
        if (terminal || uncertain || recovery) return;
        uncertain = true;
        var reason = tr(restore ? "minebackup.interop.restore_unknown" : "minebackup.interop.backup_unknown", shortId);
        notice(restore, reason);
    }

    private void notice(boolean restore, Component reason) {
        var line = tr(restore ? "minebackup.broadcast.restore.notice" : "minebackup.broadcast.backup.notice", world, reason);
        if (restore) send(MessageSlot.RESTORE_FAILED, line, world, backup(), reason);
        else send(MessageSlot.BACKUP_FAILED, line, world, reason);
    }

    synchronized void observe(InteropSnapshot s, Function<String, CompletableFuture<String>> lookup) {
        boolean restore = InteropSnapshot.changesWorld(s.kind());
        if (s.result() != null && s.result().has("backupRef")) ref = s.result().get("backupRef").getAsString();
        if (s.recoveryPending()) {
            if (!recovery) {
                recovery = true;
                notice(true, tr("minebackup.interop.recovery_required", shortId));
            }
            return;
        }
        recovery = false;
        if ("unresolved".equals(s.state())) {
            unknown(restore);
            return;
        }
        uncertain = false;
        if (s.result() == null) {
            if (!started && !automatic) {
                started = true;
                if (restore) send(MessageSlot.RESTORE_PREPARING,
                        tr(s.kind().equals("checkout") ? "minebackup.checkout.started" : "minebackup.broadcast.restore.started", world), world, backup());
                else {
                    Component subject = manual && binding != null && binding.id() != null && target.equals(binding.choice().target())
                            ? world.copy().append(" · " + binding.choice().display())
                            : world;
                    send(MessageSlot.BACKUP_STARTED, tr(s.kind().equals("backupAll")
                            ? "minebackup.broadcast.bulk.started" : "minebackup.broadcast.backup.started", subject), world);
                }
            }
            return;
        }
        if (!terminal) {
            terminal = true;
            warned = s.warnings();
            if (optional()) result(s, restore, lookup);
        } else if (s.warnings() && !warned) {
            warned = true;
            if (optional()) audience.accept(tr("minebackup.broadcast.warning", world, shortId), true);
        }
        String next = Objects.toString(s.followUp(), "");
        if (restore && !next.equals(followUp)) {
            followUp = next;
            if (next.equals("scriptStarted")) progress(tr("minebackup.broadcast.restart_started", world));
            if (next.equals("openFailed") || next.equals("unconfirmed") || next.equals("abandoned"))
                notice(true, tr("minebackup.interop.stage." + (next.equals("openFailed") ? "rejoin_failed" : "return_unknown")));
        }
    }

    private void result(InteropSnapshot s, boolean restore, Function<String, CompletableFuture<String>> lookup) {
        var result = s.result();
        String outcome = result.get("outcome").getAsString();
        if (s.kind().equals("backupAll") && (result.has("counts") || outcome.equals("succeeded"))) {
            if (!result.has("counts")) {
                send(MessageSlot.BACKUP_SUCCEEDED, withWarnings(tr("minebackup.broadcast.bulk.complete", world), s), world, backup());
                return;
            }
            var counts = result.getAsJsonObject("counts");
            var summary = tr("minebackup.broadcast.bulk.counts", count(counts, "created"), count(counts, "updated"),
                    count(counts, "unchanged"), count(counts, "failed"), count(counts, "cancelled"));
            String key = switch (outcome) {
                case "succeeded" -> "minebackup.broadcast.bulk.success";
                case "cancelled" -> "minebackup.broadcast.bulk.cancelled";
                default -> "minebackup.broadcast.bulk.failed";
            };
            var line = withWarnings(tr(key, world, summary), s);
            if (outcome.equals("succeeded")) send(MessageSlot.BACKUP_SUCCEEDED, line, world, backup());
            else send(MessageSlot.BACKUP_FAILED, line, world, summary);
            return;
        }
        if (!outcome.equals("succeeded")) {
            Component reason;
            if (restore && "unknown".equals(s.disk())) {
                notice(true, tr("minebackup.interop.restore_unknown", shortId));
                return;
            }
            if (restore && "rolledBack".equals(s.disk())) reason = tr("minebackup.interop.rolled_back", shortId);
            else if (result.has("updatedFiles")) reason = tr("game_release_unconfirmed".equals(code(result))
                    ? "minebackup.interop.copy_release_unknown" : "minebackup.interop.copy_incomplete", count(result,"updatedFiles"));
            else if (outcome.equals("cancelled")) reason = tr("minebackup.interop.cancelled", shortId);
            else reason = FailureMessages.detail(new OperationFailure(restore ? OperationFailure.Code.RESTORE_FAILED
                    : OperationFailure.Code.BACKEND_REJECTED, code(result)), shortId);
            if (outcome.equals("cancelled")) notice(restore, reason);
            else failure(restore, reason);
            return;
        }
        if (s.kind().equals("checkout")) {
            send(MessageSlot.RESTORE_SUCCEEDED, withWarnings(tr(result.get("effect").getAsString().equals("already_current")
                    ? "minebackup.checkout.already" : "minebackup.checkout.switched"), s), world, backup());
            return;
        }
        if (restore) {
            if ("committed".equals(s.disk())) send(MessageSlot.RESTORE_SUCCEEDED,
                    withWarnings(tr("minebackup.broadcast.restore.success", world), s), world, backup());
            else notice(true, tr("minebackup.interop.restore_unknown", shortId));
            return;
        }
        if (result.has("verified") && result.get("verified").getAsBoolean()) {
            send(MessageSlot.BACKUP_SUCCEEDED, withWarnings(tr("minebackup.interop.copy_verified", world), s), world, backup());
            return;
        }
        switch (result.get("effect").getAsString()) {
            case "unchanged" -> send(MessageSlot.BACKUP_NO_CHANGES,
                    withWarnings(tr("minebackup.message.backup.no_changes", world), s), world);
            case "copied" -> send(MessageSlot.BACKUP_SUCCEEDED, withWarnings(result.has("updatedFiles")
                    ? tr("minebackup.interop.copy_count", world, count(result,"updatedFiles"))
                    : tr("minebackup.interop.copied", world), s), world, backup());
            case "created", "reused" -> {
                String exact = ref;
                String key = result.get("effect").getAsString().equals("reused")
                        ? "minebackup.broadcast.backup.reused" : "minebackup.broadcast.backup.success";
                lookup.apply(exact).thenAccept(label -> {
                    Component name = label.isBlank() ? tr("minebackup.message.backup_ref", exact) : Component.literal(label);
                    send(MessageSlot.BACKUP_SUCCEEDED, withWarnings(tr(key, world, name), s), world, exact);
                });
            }
            default -> throw new IllegalArgumentException("Unexpected backup effect");
        }
    }

    synchronized void invalidProtection() {
        if (terminal) return;
        terminal = true;
        failure(false, tr("minebackup.interop.protection_unconfirmed"));
    }

    private void failure(boolean restore, Component reason) {
        if (restore) send(MessageSlot.RESTORE_FAILED, tr("minebackup.broadcast.restore.failed", world, reason),
                world, backup(), reason);
        else send(MessageSlot.BACKUP_FAILED, tr("minebackup.broadcast.backup.failed", world, reason), world, reason);
    }

    private static MutableComponent withWarnings(MutableComponent message, InteropSnapshot s) {
        return s.warnings() ? message.append(tr("minebackup.interop.warning_suffix")) : message;
    }

    private static String code(JsonObject result) {
        return result.has("code") ? result.get("code").getAsString() : "operation_failed";
    }

    private static int count(JsonObject data, String key) {
        return data.has(key) ? data.get(key).getAsInt() : 0;
    }

    private static MutableComponent tr(String key, Object... args) {
        return Component.translatable(key, args);
    }
}
