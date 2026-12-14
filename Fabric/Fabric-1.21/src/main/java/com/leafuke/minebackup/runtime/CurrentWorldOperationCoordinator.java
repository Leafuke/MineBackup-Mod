package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.BranchCheckoutRequest;
import com.leafuke.minebackup.api.v2.BranchCheckoutResult;
import com.leafuke.minebackup.api.v2.BackupCatalogDetailsResult;
import com.leafuke.minebackup.api.v2.BackupCatalogRequest;
import com.leafuke.minebackup.api.v2.BackupCatalogResult;
import com.leafuke.minebackup.api.v2.BackupDetail;
import com.leafuke.minebackup.api.v2.BackupEntry;
import com.leafuke.minebackup.api.v2.BackupId;
import com.leafuke.minebackup.api.v2.BackupProtectionRequest;
import com.leafuke.minebackup.api.v2.BackupProtectionResult;
import com.leafuke.minebackup.api.v2.BackupRequest;
import com.leafuke.minebackup.api.v2.BackupResult;
import com.leafuke.minebackup.api.v2.OperationFailure;
import com.leafuke.minebackup.api.v2.OperationHandle;
import com.leafuke.minebackup.api.v2.OperationPhase;
import com.leafuke.minebackup.api.v2.OperationPresentation;
import com.leafuke.minebackup.api.v2.OperationSnapshot;
import com.leafuke.minebackup.api.v2.OperationType;
import com.leafuke.minebackup.api.v2.RestoreCancelRequest;
import com.leafuke.minebackup.api.v2.RestoreCancelResult;
import com.leafuke.minebackup.api.v2.RestoreExecutionPolicy;
import com.leafuke.minebackup.api.v2.RestoreRequest;
import com.leafuke.minebackup.api.v2.RestoreResult;
import com.leafuke.minebackup.interop.InteropWire;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;
import com.leafuke.minebackup.knotlink.protocol.KnotLinkRequest;
import com.leafuke.minebackup.knotlink.protocol.KnotLinkResponse;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

final class CurrentWorldOperationCoordinator implements AutoCloseable {
    interface CountdownListener {
        void onStarted(InternalRestoreHandle handle, int seconds);

        void onTick(InternalRestoreHandle handle, int seconds);

        void onConfirmed(InternalRestoreHandle handle);

        void onCancelled(InternalRestoreHandle handle);

        void onSubmitted(InternalRestoreHandle handle);
    }

    private long restoreGeneration;

    synchronized long restoreGeneration() { return restoreGeneration; }

    private final KnotLinkGateway knotLink;
    private final ScheduledExecutorService scheduler;
    private final BooleanSupplier serverAvailable;
    private final BooleanSupplier dedicatedServer;
    private final IntSupplier configuredCountdownSeconds;
    private final CountdownListener countdownListener;
    private final LongSupplier nanoTime;

    private java.util.function.Supplier<CompletionStage<com.leafuke.minebackup.api.v2.BackendCapabilitiesResult>> capabilities;

    void capabilitySource(java.util.function.Supplier<CompletionStage<com.leafuke.minebackup.api.v2.BackendCapabilitiesResult>> source) {
        capabilities = Objects.requireNonNull(source);
    }

    private AbstractOperationHandle<?> active;
    private ScheduledFuture<?> countdownFuture;
    private long restoreDeadlineNanos;
    private int lastAnnouncedSecond = -1;
    private boolean closed;
    private WorldOperationSession session;
    private long serverGeneration;
    private java.util.Set<String> worldAliases = java.util.Set.of();
    private ScheduledFuture<?> sessionWatch;
    private final java.util.Set<AbstractOperationHandle<?>> ending = new java.util.HashSet<>();
    private final java.util.LinkedHashSet<String> completedWireIds = new java.util.LinkedHashSet<>();
    private BooleanSupplier signalConnected = () -> true;
    private Cleanup cleanup = (token, presentation, failure, complete) -> complete.run();

    interface Cleanup {
        void finish(WorldOperationSession.Token token, OperationPresentation presentation,
                    OperationFailure failure, Runnable complete);
    }

    private InteropRequests interop;

    synchronized void useInterop(InteropRequests gateway) {
        interop = gateway;
        capabilitySource(gateway::capabilities);
    }

    synchronized void observe(com.leafuke.minebackup.interop.InteropSnapshot value) {
        if (active == null || !active.id().equals(value.operation()) || ending.contains(active))
            return;
        if (value.state().equals("unresolved")) {
            unconfirmed(value.operation());
            return;
        }
        if (active instanceof BranchCheckoutHandle checkout) {
            if (value.result() != null) {
                var result = checkout.terminal(value);
                if (result != null) completeCheckout(checkout, result);
            }
            return;
        }
        if (value.result() == null) return;
        String outcome = value.result().get("outcome").getAsString();
        OperationFailure failure =
                outcome.equals("succeeded")
                        ? null
                        : new OperationFailure(
                                outcome.equals("cancelled")
                                        ? OperationFailure.Code.BACKEND_CANCELLED
                                        : value.kind().equals("restore")
                                                ? OperationFailure.Code.RESTORE_FAILED
                                                : OperationFailure.Code.BACKEND_REJECTED,
                                value.result().has("code")
                                        ? value.result().get("code").getAsString()
                                        : outcome);
        if (active instanceof BackupOperationHandle backup) {
            if (failure != null) {
                finishBackup(
                        backup,
                        outcome.equals("cancelled")
                                ? BackupResult.Outcome.CANCELLED
                                : BackupResult.Outcome.FAILED,
                        null,
                        failure);
                return;
            }
            String effect = value.result().get("effect").getAsString();
            String ref =
                    value.result().has("backupRef")
                            ? value.result().get("backupRef").getAsString()
                            : null;
            if (backup.protectedBackup) {
                backup.protectionConfirmed = confirmsProtection(value);
                if (!backup.protectionConfirmed) {
                    failBackup(
                            backup,
                            OperationFailure.Code.PROTOCOL_ERROR,
                            "invalid_protection_receipt");
                    return;
                }
                backup.reused = effect.equals("reused");
            }
            finishBackup(
                    backup,
                    switch (effect) {
                        case "unchanged" -> BackupResult.Outcome.NO_CHANGES;
                        case "copied" -> BackupResult.Outcome.COPIED;
                        default -> BackupResult.Outcome.CREATED;
                    },
                    ref,
                    null);
        } else if (active instanceof RestoreOperationHandle restore) {
            if (value.recoveryPending()) {
                unconfirmed(value.operation());
                return;
            }
            // The local handle includes rejoin when a controlled exit is in progress.
            if ("waiting".equals(value.followUp())
                    || "eligible".equals(value.reopen()) && value.followUp() == null) return;
            if (failure != null)
                finishRestore(
                        restore,
                        outcome.equals("cancelled")
                                ? RestoreResult.Outcome.CANCELLED
                                : RestoreResult.Outcome.FAILED,
                        failure);
            else if (java.util.Set.of("openFailed", "abandoned", "unconfirmed")
                    .contains(java.util.Objects.toString(value.followUp(), "")))
                finishRestore(
                        restore,
                        RestoreResult.Outcome.RESTORED_REJOIN_FAILED,
                        new OperationFailure(OperationFailure.Code.REJOIN_FAILED, "rejoin_failed"));
            else finishRestore(restore, RestoreResult.Outcome.RESTORED, null);
        }
    }

    private static boolean confirmsProtection(com.leafuke.minebackup.interop.InteropSnapshot value) {
        var result = value.result();
        String effect = result.get("effect").getAsString();
        return result.has("important") && result.get("important").getAsBoolean()
                && result.has("backupRef") && (effect.equals("created") || effect.equals("reused"));
    }

    synchronized boolean invalidProtectionReceipt(com.leafuke.minebackup.interop.InteropSnapshot value) {
        return active instanceof BackupOperationHandle backup && backup.protectedBackup
                && backup.id().equals(value.operation()) && value.result() != null
                && value.result().get("outcome").getAsString().equals("succeeded") && !confirmsProtection(value);
    }

    synchronized void unconfirmed(UUID id) {
        if (active == null || !active.id().equals(id)) return;
        if (active instanceof BranchCheckoutHandle checkout)
            completeCheckout(checkout, checkout.result(BranchCheckoutResult.Outcome.UNCONFIRMED,
                    new OperationFailure(OperationFailure.Code.CROSS_PROCESS_STATE_UNCERTAIN, "result_unknown")));
        if (active instanceof BackupOperationHandle backup)
            failBackup(
                    backup, OperationFailure.Code.CROSS_PROCESS_STATE_UNCERTAIN, "result_unknown");
        if (active instanceof RestoreOperationHandle restore)
            failRestore(
                    restore, OperationFailure.Code.CROSS_PROCESS_STATE_UNCERTAIN, "result_unknown");
    }

    synchronized void bindLifecycle(BooleanSupplier connected, Cleanup cleanup) {
        signalConnected = Objects.requireNonNull(connected);
        this.cleanup = Objects.requireNonNull(cleanup);
    }

    synchronized void worldStarted(java.nio.file.Path root) {
        var path = root.toAbsolutePath().normalize();
        if (session != null && session.stage() == WorldOperationSession.Stage.REJOINING
                && worldAliases.contains(path.toString().replace('\\', '/'))) return;
        if (active != null) failForShutdown(active, "Originating world changed");
        serverGeneration++;
        worldAliases = java.util.Set.of(path.toString().replace('\\', '/'), path.getFileName().toString());
    }

    synchronized long worldGeneration() { return serverGeneration; }
    synchronized WorldOperationSession.Token sessionToken() { return session == null ? null : session.token(); }
    synchronized boolean isCurrent(WorldOperationSession.Token token) {
        return session != null && !ending.contains(active) && session.current(token);
    }
    synchronized boolean isReleasing(WorldOperationSession.Token token) {
        return isCurrent(token) && session.releasing();
    }
    synchronized boolean preserveRestoreOnStop() { return session != null && session.preserveOnStop(); }
    synchronized String coordinatedWorld() { return session == null ? null : session.world(); }
    synchronized String wireRequestId() { return session == null ? null : session.wireRequestId(); }
    synchronized String wireFrom() { return session == null ? null : session.wireFrom(); }

    synchronized WorldOperationSession.Token handshake(Map<String, String> fields) {
        if (closed || !serverAvailable.getAsBoolean()) return null;
        if (completedWireIds.contains(fields.get("request_id"))) return null;
        boolean created = false;
        if (!hasActiveOperation()) {
            if (KnotLinkRequest.CALLER_ID.equals(fields.get("from"))) return null;
            boolean restore = "restore".equalsIgnoreCase(fields.get("action"));
            if (!restore && !"backup".equalsIgnoreCase(fields.get("action"))) return null;
            if (restore) {
                var request = RestoreRequest.latest("folderrewind:remote").immediate();
                var handle = new RestoreOperationHandle(UUID.randomUUID(), request, OperationPhase.RUNNING);
                handle.bindControls(() -> Duration.ZERO, () -> RestoreControlResult.ALREADY_SUBMITTED,
                        () -> RestoreControlResult.ALREADY_SUBMITTED);
                active = handle;
            } else {
                active = new BackupOperationHandle(UUID.randomUUID(), BackupRequest.create("folderrewind:remote"), OperationPhase.RUNNING);
            }
            session = new WorldOperationSession(active.id(), serverGeneration, restore, true, worldAliases, fields, nanoTime);
            created = true;
        }
        if (session == null || active.phase() == OperationPhase.COUNTING_DOWN || !session.handshake(fields)) {
            if (created) { active = null; session = null; }
            return null;
        }
        watchSession();
        return session.token();
    }

    synchronized WorldOperationSession.Token consumeHandshake(
            com.leafuke.minebackup.restore.RestoreSession.Action action, Map<String, String> fields) {
        if (session == null || !session.consume(action, fields)) return null;
        return session.token();
    }

    synchronized boolean markFrozen(WorldOperationSession.Token token) {
        return session != null && session.freeze(token);
    }
    synchronized boolean beginWorldRelease(WorldOperationSession.Token token,
            com.leafuke.minebackup.restore.RestoreSession.RejoinInfo info) {
        return session != null && session.beginRestore(token, info);
    }
    synchronized boolean prepareDedicated(WorldOperationSession.Token token, int startupSeconds) {
        return session != null && session.prepareDedicated(token, startupSeconds);
    }
    synchronized boolean markWorldReleased(WorldOperationSession.Token token) {
        return session != null && session.released(token);
    }
    synchronized boolean restoreFinished(Map<String, String> fields) {
        if (session == null || !session.restoreFinished(fields)) return false;
        if (!"success".equalsIgnoreCase(fields.get("status"))) {
            failActiveRestore(OperationFailure.Code.RESTORE_FAILED, "Backend reported restore failure");
        }
        return true;
    }
    synchronized com.leafuke.minebackup.restore.RestoreSession.RejoinInfo beginRejoin(Map<String, String> fields) {
        return session == null ? null : session.beginRejoin(fields);
    }

    synchronized void failSession(WorldOperationSession.Token token, OperationFailure.Code code, String message) {
        if (isCurrent(token)) {
            if (active instanceof BackupOperationHandle backup) failBackup(backup, code, message);
            else if (active instanceof RestoreOperationHandle restore) failRestore(restore, code, message);
        }
    }

    synchronized void completeClientRejoin(WorldOperationSession.Token token, boolean success, String reason) {
        if (isCurrent(token) && session.stage() == WorldOperationSession.Stage.REJOINING)
            completeClientRejoin(success, reason);
    }

    synchronized boolean acceptsInformation(Map<String, String> fields) {
        String event = fields.get("event");
        return ("backup_started".equals(event) || "restore_started".equals(event))
                && session != null && session.correlated(fields);
    }

    synchronized void checkSessionTimeout() {
        if (active instanceof BranchCheckoutHandle checkout && nanoTime.getAsLong() - checkout.started >= Duration.ofMinutes(15).toNanos())
            unconfirmed(checkout.id());
        if (interop == null && session != null && !ending.contains(active) && session.expired()) {
            var timeout = session.timeout();
            if (timeout.code() == OperationFailure.Code.REJOIN_FAILED && active instanceof RestoreOperationHandle restore) {
                finishRestore(restore, RestoreResult.Outcome.RESTORED_REJOIN_FAILED,
                        new OperationFailure(timeout.code(), timeout.message()));
            } else failSession(session.token(), timeout.code(), timeout.message());
        }
    }

    private void watchSession() {
        if (sessionWatch != null) return;
        try {
            sessionWatch = scheduler.scheduleAtFixedRate(this::checkSessionTimeout, 100L, 100L, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            failForShutdown(active, "Operation scheduler is closed");
        }
    }

    private void startSession(AbstractOperationHandle<?> handle, boolean restore) {
        session = new WorldOperationSession(handle.id(), serverGeneration, restore, false, worldAliases, Map.of(), nanoTime);
        watchSession();
    }

    private <R> void finishHandle(AbstractOperationHandle<R> handle, OperationPhase phase, R result) {
        WorldOperationSession.Token token;
        OperationPresentation presentation;
        synchronized (this) {
            if (handle.phase().isTerminal() || ending.contains(handle)) return;
            if (active != handle) { handle.finish(phase, result); return; }
            ending.add(handle);
            token = session == null ? null : session.token();
            presentation = activePresentation();
            if (session != null) session.finishing();
        }
        OperationFailure failure = result instanceof BranchCheckoutResult checkout ? checkout.failure().orElse(null)
                : result instanceof BackupResult backup ? backup.failure().orElse(null)
                : result instanceof RestoreResult restore ? restore.failure().orElse(null) : null;
        Runnable complete = () -> {
            synchronized (this) {
                if (!ending.remove(handle)) return;
                release(handle);
            }
            handle.finish(phase, result);
        };
        cleanup.finish(token, presentation, failure, complete);
    }

    CurrentWorldOperationCoordinator(
            KnotLinkGateway knotLink,
            ScheduledExecutorService scheduler,
            BooleanSupplier serverAvailable,
            BooleanSupplier dedicatedServer,
            IntSupplier configuredCountdownSeconds,
            CountdownListener countdownListener) {
        this(
                knotLink,
                scheduler,
                serverAvailable,
                dedicatedServer,
                configuredCountdownSeconds,
                countdownListener,
                System::nanoTime);
    }

    CurrentWorldOperationCoordinator(
            KnotLinkGateway knotLink,
            ScheduledExecutorService scheduler,
            BooleanSupplier serverAvailable,
            BooleanSupplier dedicatedServer,
            IntSupplier configuredCountdownSeconds,
            CountdownListener countdownListener,
            LongSupplier nanoTime) {
        this.knotLink = Objects.requireNonNull(knotLink, "knotLink");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.serverAvailable = Objects.requireNonNull(serverAvailable, "serverAvailable");
        this.dedicatedServer = Objects.requireNonNull(dedicatedServer, "dedicatedServer");
        this.configuredCountdownSeconds =
                Objects.requireNonNull(configuredCountdownSeconds, "configuredCountdownSeconds");
        this.countdownListener = Objects.requireNonNull(countdownListener, "countdownListener");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        var discovery = new BackendQueries(knotLink, () -> serverAvailable.getAsBoolean() ? this : null,
                () -> com.leafuke.minebackup.api.v2.BackendStatusResult.ChannelState.UNKNOWN);
        capabilities = discovery::capabilities;
    }

    OperationHandle<BackupResult> backupCurrent(BackupRequest request) {
        return startBackup(request, false);
    }

    BackupOperationHandle startBackup(BackupRequest request, boolean protect) {
        return startBackup(request, protect, null);
    }

    BackupOperationHandle startBackup(BackupRequest request, boolean protect,
            com.leafuke.minebackup.interop.InteropClient.Binding expected) {
        Objects.requireNonNull(request, "request");
        if (request.parameters().containsKey("protect")) throw new IllegalArgumentException("Use backupProtectedCurrent for protection");
        UUID requestId = UUID.randomUUID();
        KnotLinkRequest command = backupCommand(requestId, request, protect);
        command.serialize();
        BackupOperationHandle handle;
        synchronized (this) {
            if (closed || !serverAvailable.getAsBoolean()) {
                return rejectedBackup(
                        request,
                        OperationFailure.Code.NO_ACTIVE_SERVER,
                        "No active Minecraft server");
            }
            if (hasActiveOperation()) {
                return rejectedBackup(
                        request,
                        OperationFailure.Code.BUSY,
                        "Another current-world operation is active");
            }
            var binding = interop == null ? null : interop.client().binding();
            if (expected != null && binding != expected)
                return rejectedBackup(request, OperationFailure.Code.BACKEND_REJECTED, "stale_binding");
            if (binding != null && binding.id() == null)
                return rejectedBackup(request, OperationFailure.Code.BACKEND_REJECTED, "target_not_found");
            if (interop != null && binding == null) {
                var failure = interop.unavailableBackup();
                return rejectedBackup(request, failure.code(), failure.message());
            }
            if (!signalConnected.getAsBoolean()) return rejectedBackup(request,
                    OperationFailure.Code.CONNECTION_CLOSED, "KnotLink signal channel is not connected");
            handle = new BackupOperationHandle(
                    requestId,
                    request,
                    OperationPhase.SUBMITTING);
            handle.protectedBackup = protect;
            active = handle;
            startSession(handle, false);
        }

        if (protect) discoverProtection(handle, "BACKUP", true, () -> submitBackup(handle, command));
        else submitBackup(handle, command);
        return handle;
    }

    synchronized OperationHandle<BranchCheckoutResult> checkout(BranchCheckoutRequest request) {
        if (closed || !serverAvailable.getAsBoolean()) return BranchCheckoutHandle.refused(request,
                new OperationFailure(OperationFailure.Code.NO_ACTIVE_SERVER, "no_active_server"));
        if (hasActiveOperation()) return BranchCheckoutHandle.refused(request, new OperationFailure(OperationFailure.Code.BUSY, "busy"));
        var client = interop.client();
        var binding = client.binding();
        var failure = BranchCatalog.unavailable(interop, binding);
        if (failure != null) return BranchCheckoutHandle.refused(request, failure);
        var selected = request.selection();
        var tip = selected.tip();
        if (!BranchCatalog.matches(tip.branch(), binding) || !binding.world().session().equals(selected.sessionId())
                || !binding.id().equals(selected.bindingId()))
            return BranchCheckoutHandle.refused(request, new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "stale_binding"));
        if (!signalConnected.getAsBoolean()) return BranchCheckoutHandle.refused(request,
                new OperationFailure(OperationFailure.Code.CONNECTION_CLOSED, "signal_disconnected"));
        var handle = new BranchCheckoutHandle(request, nanoTime.getAsLong());
        restoreGeneration++;
        active = handle;
        startSession(handle, true);
        if (active != handle) return handle;
        var options = InteropWire.object("branchId", tip.branch().branchId(), "updateId", tip.updateId(), "preview", selected.preview());
        client.submit(binding, handle.id(), "checkout", null, options).whenComplete((receipt, error) -> {
            synchronized (this) {
                if (active != handle || ending.contains(handle)) return;
                if (error != null) completeCheckout(handle, BranchCheckoutResult.refused(tip, KnotLinkCommunicationException.failure(error)));
                else handle.transition(OperationPhase.RUNNING);
            }
        });
        return handle;
    }

    private void completeCheckout(BranchCheckoutHandle handle, BranchCheckoutResult result) {
        var phase = switch (result.outcome()) {
            case SWITCHED, ALREADY_CURRENT, SWITCHED_REJOIN_FAILED, RESTART_HANDOFF_ACCEPTED -> OperationPhase.SUCCEEDED;
            case REJECTED, UNSUPPORTED, STALE_TARGET -> OperationPhase.REJECTED;
            case CANCELLED -> OperationPhase.CANCELLED;
            case FAILED, UNCONFIRMED -> OperationPhase.FAILED;
        };
        finishHandle(handle, phase, result);
    }

    InternalRestoreHandle restoreCurrent(RestoreRequest request) {
        return restoreCurrent(request, null);
    }

    InternalRestoreHandle restoreCurrent(RestoreRequest request, com.leafuke.minebackup.interop.InteropClient.Binding expected) {
        return restoreCurrent(request, expected, UUID.randomUUID());
    }

    InternalRestoreHandle restoreCurrent(RestoreRequest request,
            com.leafuke.minebackup.interop.InteropClient.Binding expected, UUID operationId) {
        Objects.requireNonNull(request, "request");
        restoreCommand(operationId, request).serialize();
        RestoreOperationHandle handle;
        int seconds;
        synchronized (this) {
            if (closed || !serverAvailable.getAsBoolean()) {
                return rejectedRestore(operationId,
                        request,
                        OperationFailure.Code.NO_ACTIVE_SERVER,
                        "No active Minecraft server");
            }
            if (hasActiveOperation()) {
                return rejectedRestore(operationId,
                        request,
                        OperationFailure.Code.BUSY,
                        "Another current-world operation is active");
            }

            if (interop != null) {
                var binding = interop.client().binding();
                if (expected != null && expected != binding)
                    return rejectedRestore(operationId, request, OperationFailure.Code.BACKEND_REJECTED, "stale_binding");
                if (binding != null && binding.id() == null) {
                    return rejectedRestore(operationId, request, OperationFailure.Code.BACKEND_REJECTED, "target_not_found");
                }
                if (binding == null || !signalConnected.getAsBoolean()) {
                    var failure = interop.unavailableBackup();
                    return rejectedRestore(operationId, request, failure.code(), failure.message());
                }
            } else if (!signalConnected.getAsBoolean()) {
                return rejectedRestore(operationId, request, OperationFailure.Code.CONNECTION_CLOSED,
                        "KnotLink signal channel is not connected");
            }
            seconds = request.executionPolicy() == RestoreExecutionPolicy.IMMEDIATE
                    ? 0
                    : request.countdownSeconds().orElseGet(() -> Math.clamp(configuredCountdownSeconds.getAsInt(), 0, 300));
            OperationPhase initial = seconds == 0
                    ? OperationPhase.SUBMITTING
                    : OperationPhase.COUNTING_DOWN;
            restoreGeneration++;
            handle = new RestoreOperationHandle(operationId, request, initial);
            handle.selectedBinding = expected;
            handle.bindControls(
                    () -> remaining(handle),
                    () -> confirm(handle),
                    () -> cancel(handle));
            active = handle;

            if (interop != null && request.backupId().isEmpty()) {
                handle.resolvingLatest = true;
                interop.latest(null)
                        .whenComplete(
                                (ref, error) -> {
                                    synchronized (this) {
                                        if (active != handle || handle.phase().isTerminal()) return;
                                        if (error != null) {
                                            var failure = KnotLinkCommunicationException.failure(error);
                                            failRestore(handle, failure.code(), failure.message());
                                            return;
                                        }
                                        handle.pinnedRef = ref;
                                        handle.resolvingLatest = false;
                                        if (seconds == 0) {
                                            submitRestore(handle);
                                            return;
                                        }
                                        restoreDeadlineNanos =
                                                nanoTime.getAsLong()
                                                        + Duration.ofSeconds(seconds).toNanos();
                                        lastAnnouncedSecond = seconds;
                                        countdownFuture =
                                                scheduler.scheduleAtFixedRate(
                                                        () -> tickCountdown(handle),
                                                        1,
                                                        1,
                                                        TimeUnit.SECONDS);
                                        notifyCountdown("started", () -> countdownListener.onStarted(handle, seconds));
                                    }
                                });
                return handle;
            }
            if (seconds > 0) {
                restoreDeadlineNanos = nanoTime.getAsLong() + Duration.ofSeconds(seconds).toNanos();
                lastAnnouncedSecond = seconds;
                try {
                    countdownFuture = scheduler.scheduleAtFixedRate(
                        () -> tickCountdown(handle),
                        1L,
                        1L,
                        TimeUnit.SECONDS);
                } catch (java.util.concurrent.RejectedExecutionException exception) {
                    failRestore(handle, OperationFailure.Code.CLIENT_CLOSED, "Operation scheduler is closed");
                    return handle;
                }
            }
        }

        if (seconds > 0) {
            notifyCountdown("started", () -> countdownListener.onStarted(handle, seconds));
        } else {
            submitRestore(handle);
        }
        return handle;
    }

    synchronized Optional<InternalRestoreHandle> pendingRestore() {
        if (active instanceof RestoreOperationHandle restore
                && restore.phase() == OperationPhase.COUNTING_DOWN) {
            return Optional.of(restore);
        }
        return Optional.empty();
    }

    synchronized Optional<OperationSnapshot> activeSnapshot() {
        if (active == null || active.phase().isTerminal()) {
            return Optional.empty();
        }
        OperationType type = active instanceof BranchCheckoutHandle ? OperationType.BRANCH_CHECKOUT : active instanceof RestoreOperationHandle
                ? OperationType.RESTORE
                : active instanceof BackupProtectionHandle ? OperationType.BACKUP_PROTECTION
                : active instanceof CatalogOperationHandle
                        ? OperationType.CATALOG
                        : OperationType.BACKUP;
        return Optional.of(new OperationSnapshot(
                active.id(), active.callerId(), type, active.phase()));
    }

    synchronized boolean isBusy() {
        return hasActiveOperation();
    }

    CompletionStage<BackupCatalogResult> listCurrentBackups(BackupCatalogRequest request) {
        Objects.requireNonNull(request, "request");
        if (interop != null) {
            return listCurrentBackupDetails(request).thenApply(result -> new BackupCatalogResult(
                    result.outcome(),
                    result.entries().stream().map(entry -> new BackupEntry(
                            entry.backupId(), entry.createdAt(), OptionalLong.empty(), entry.label())).toList(),
                    result.failure()));
        }
        CatalogOperationHandle handle;
        synchronized (this) {
            if (closed || !serverAvailable.getAsBoolean()) {
                return java.util.concurrent.CompletableFuture.completedFuture(
                        BackupCatalogResult.failed(
                                BackupCatalogResult.Outcome.REJECTED,
                                new OperationFailure(
                                        OperationFailure.Code.NO_ACTIVE_SERVER,
                                        "No active Minecraft server")));
            }
            if (hasActiveOperation()) {
                return java.util.concurrent.CompletableFuture.completedFuture(
                        BackupCatalogResult.failed(
                                BackupCatalogResult.Outcome.BUSY,
                                new OperationFailure(
                                        OperationFailure.Code.BUSY,
                                        "Another current-world operation is active")));
            }
            handle = new CatalogOperationHandle(
                    UUID.randomUUID(), request.callerId(), OperationPhase.SUBMITTING);
            active = handle;
        }
        safeQuery(KnotLinkRequest.command("LIST_BACKUPS")
                        .conversation(handle.id())
                        .field("current_save", true))
                .whenComplete((response, error) -> {
                    BackupCatalogResult result;
                    if (error != null) {
                        result = BackupCatalogResult.failed(
                                BackupCatalogResult.Outcome.FAILED,
                                KnotLinkCommunicationException.failure(error));
                    } else if ((response == null || !response.isOk())) {
                        result = BackupCatalogResult.failed(
                                BackupCatalogResult.Outcome.FAILED,
                                new OperationFailure(
                                        OperationFailure.Code.BACKEND_REJECTED,
                                        (response == null ? "Missing backend response" : response.displayMessage())));
                    } else {
                        try {
                            result = BackupCatalogResult.success(
                                    BackupCatalogParser.parseLegacy(response.data()));
                        } catch (IllegalArgumentException exception) {
                            result = BackupCatalogResult.failed(
                                    BackupCatalogResult.Outcome.FAILED,
                                    new OperationFailure(
                                            OperationFailure.Code.PROTOCOL_ERROR,
                                            exception.getMessage()));
                        }
                    }
                    OperationPhase phase = result.outcome() == BackupCatalogResult.Outcome.SUCCESS
                            ? OperationPhase.SUCCEEDED
                            : OperationPhase.FAILED;
                    finishHandle(handle, phase, result);
                });
        return handle.completion();
    }

    CompletionStage<BackupCatalogDetailsResult> listCurrentBackupDetails(BackupCatalogRequest request) {
        Objects.requireNonNull(request, "request");
        if (interop == null) {
            return listCurrentBackups(request).thenApply(result -> new BackupCatalogDetailsResult(
                    result.outcome(),
                    result.entries().stream().map(entry -> new BackupDetail(
                            entry.backupId(), entry.createdAt(), Optional.empty(),
                            Optional.of(entry.backupId().value()))).toList(),
                    result.failure()));
        }
        var client = interop.client();
        if (client.world() == null) {
            return CompletableFuture.completedFuture(catalogFailure(
                    new OperationFailure(OperationFailure.Code.NO_ACTIVE_SERVER, "No active Minecraft server")));
        }
        var binding = client.binding();
        if (binding == null) {
            return CompletableFuture.completedFuture(catalogFailure(interop.unavailableBackup()));
        }
        if (binding.id() == null) {
            return CompletableFuture.completedFuture(catalogFailure(
                    new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "target_not_found")));
        }
        return client.catalog(binding, "backups", InteropWire.object("targetRef", binding.choice().target()))
                .handle((rows, error) -> {
                    if (error != null) {
                        return catalogFailure(KnotLinkCommunicationException.failure(error));
                    }
                    if (client.binding() != binding) {
                        return catalogFailure(
                                new OperationFailure(OperationFailure.Code.NO_ACTIVE_SERVER, "stale_binding"));
                    }
                    try {
                        return new BackupCatalogDetailsResult(BackupCatalogResult.Outcome.SUCCESS,
                                BackupCatalogParser.parseInterop(rows), Optional.empty());
                    } catch (IllegalArgumentException | IllegalStateException exception) {
                        return catalogFailure(
                                new OperationFailure(OperationFailure.Code.PROTOCOL_ERROR, "Invalid backup catalog"));
                    }
                });
    }

    private static BackupCatalogDetailsResult catalogFailure(OperationFailure failure) {
        return new BackupCatalogDetailsResult(BackupCatalogResult.Outcome.FAILED, List.of(), Optional.of(failure));
    }

    InternalRestoreHandle rejectRestoreRequest(
            RestoreRequest request,
            OperationFailure.Code code,
            String message) {
        return rejectedRestore(request, code, message);
    }

    synchronized Optional<InternalRestoreHandle> activeRestore() {
        return active instanceof InternalRestoreHandle restore
                ? Optional.of(restore)
                : Optional.empty();
    }

    boolean adoptRemoteRestore(UUID requestId) {
        RestoreOperationHandle handle;
        RestoreRequest request = RestoreRequest.latest("folderrewind:remote").immediate();
        synchronized (this) {
            if (closed || !serverAvailable.getAsBoolean() || hasActiveOperation()) {
                return false;
            }
            handle = new RestoreOperationHandle(requestId, request, OperationPhase.RUNNING);
            handle.bindControls(
                    () -> Duration.ZERO,
                    () -> RestoreControlResult.ALREADY_SUBMITTED,
                    () -> RestoreControlResult.ALREADY_SUBMITTED);
            active = handle;
            startSession(handle, true);
        }
        return true;
    }

    void completeDedicatedHandoff() {
        RestoreOperationHandle restore;
        synchronized (this) {
            if (active instanceof BranchCheckoutHandle checkout) {
                completeCheckout(checkout, checkout.result(BranchCheckoutResult.Outcome.RESTART_HANDOFF_ACCEPTED, null));
                return;
            }
            restore = active instanceof RestoreOperationHandle candidate ? candidate : null;
        }
        if (restore != null) {
            finishRestore(restore, RestoreResult.Outcome.RESTART_HANDOFF_ACCEPTED, null);
        }
    }

    synchronized String requestedBackup(UUID id) {
        if (active instanceof RestoreOperationHandle restore && restore.id().equals(id))
            return restore.pinnedRef != null ? restore.pinnedRef : restore.request().backupId().map(BackupId::value).orElse("");
        return "";
    }

    synchronized OperationPresentation activePresentation() {
        if (active instanceof BranchCheckoutHandle checkout) return checkout.request.presentation();
        if (active instanceof RestoreOperationHandle restore) {
            return restore.request().presentation();
        }
        if (active instanceof BackupOperationHandle backup) {
            return backup.request().presentation();
        }
        return OperationPresentation.defaults();
    }

    synchronized boolean handleSignal(Map<String, String> fields) {
        Objects.requireNonNull(fields, "fields");
        if (session == null || active == null || ending.contains(active)) return false;
        String event = fields.get("event");
        if (session.backupTerminal(fields)) {
            if (active instanceof BackupOperationHandle backup) {
                if (backup.protectedBackup && "backup_success".equals(event)) return false;
                handleBackupSignal(backup, fields, event);
            } else if (active instanceof RestoreOperationHandle restore) {
                if ("backup_failed".equals(event) || "command_failed".equals(event)) {
                    failRestore(restore, OperationFailure.Code.RESTORE_FAILED, "Restore safety backup failed");
                } else {
                    var previous = session;
                    var token = session.token();
                    session.finishing();
                    cleanup.finish(token, activePresentation(), null, () -> {
                        synchronized (this) {
                            if (session == previous && active == restore && !ending.contains(restore))
                                session.backupStageFinished();
                        }
                    });
                }
            }
            return true;
        }
        if (active instanceof RestoreOperationHandle restore && session.restoreTerminal(fields)) {
            handleRestoreSignal(restore, fields, event);
            return true;
        }
        return false;
    }

    void failActiveBackupTimeout() {
        failActiveBackup(
                OperationFailure.Code.SAVE_TIMEOUT,
                "Timed out waiting for a hot backup to finish");
    }

    void failActiveBackup(OperationFailure.Code code, String message) {
        BackupOperationHandle backup;
        synchronized (this) {
            if (!(active instanceof BackupOperationHandle current)) {
                return;
            }
            backup = current;
        }
        failBackup(backup, code, message);
    }

    void failActiveRestore(OperationFailure.Code code, String message) {
        RestoreOperationHandle restore;
        synchronized (this) {
            if (!(active instanceof RestoreOperationHandle current)) {
                return;
            }
            restore = current;
        }
        failRestore(restore, code, message);
    }

    void completeClientRejoin(boolean success, String reason) {
        RestoreOperationHandle restore;
        synchronized (this) {
            if (!(active instanceof RestoreOperationHandle current)
                    || current.phase().isTerminal()) {
                return;
            }
            restore = current;
        }
        if (success) {
            finishRestore(restore, RestoreResult.Outcome.RESTORED, null);
        } else {
            OperationFailure failure = new OperationFailure(
                    OperationFailure.Code.REJOIN_FAILED,
                    reason == null ? "World restored, but rejoin failed" : reason);
            finishRestore(restore, RestoreResult.Outcome.RESTORED_REJOIN_FAILED, failure);
        }
    }

    void serverStopping(boolean preserveActiveRestore) {
        AbstractOperationHandle<?> current;
        synchronized (this) {
            current = active;
        }
        if (current instanceof BranchCheckoutHandle && preserveActiveRestore) return;
        if (current instanceof RestoreOperationHandle restore
                && preserveActiveRestore
                && (restore.phase() == OperationPhase.SUBMITTING
                    || restore.phase() == OperationPhase.RUNNING)) {
            return;
        }
        failForShutdown(current, "Minecraft server stopped");
    }

    private java.util.concurrent.CompletableFuture<KnotLinkResponse> safeQuery(KnotLinkRequest request) {
        try {
            request.serialize();
            return Objects.requireNonNull(knotLink.query(request), "query future");
        } catch (RuntimeException exception) {
            return java.util.concurrent.CompletableFuture.failedFuture(exception);
        }
    }

    private static KnotLinkRequest backupCommand(UUID id, BackupRequest request, boolean protect) {
        var command = KnotLinkRequest.command("BACKUP").conversation(id).field("current_save", true);
        request.comment().ifPresent(value -> command.field("comment", value));
        request.parameters().forEach(command::parameter);
        if (protect) command.field("protect", true);
        return command;
    }

    private static KnotLinkRequest restoreCommand(UUID id, RestoreRequest request) {
        var command = KnotLinkRequest.command("RESTORE").conversation(id).field("current_save", true);
        request.backupId().ifPresent(value -> command.field("file", value.value()));
        request.comment().ifPresent(value -> command.field("comment", value));
        request.parameters().forEach(command::parameter);
        return command;
    }

    private void submitBackup(BackupOperationHandle handle, KnotLinkRequest command) {
        synchronized (this) {
            if (active != handle || handle.phase().isTerminal() || ending.contains(handle)) return;
        }
        safeQuery(command).whenComplete((response, error) -> {
            if (error != null) {
                OperationFailure failure = KnotLinkCommunicationException.failure(error);
                if (awaitUncertainSubmission(handle, failure)) return;
                failBackup(handle, failure.code(), failure.message());
            } else if ((response == null || !response.isOk())) {
                failBackup(handle, OperationFailure.Code.BACKEND_REJECTED, (response == null ? "Missing backend response" : response.displayMessage()));
            } else {
                handle.transition(OperationPhase.RUNNING);
            }
        });
    }

    private void submitRestore(RestoreOperationHandle handle) {
        synchronized (this) {
            if (active != handle
                    || handle.phase().isTerminal()
                    || handle.resolvingLatest
                    || !handle.claimSubmission()) {
                return;
            }
            if (handle.phase() == OperationPhase.COUNTING_DOWN) {
                handle.transition(OperationPhase.SUBMITTING);
            }
            cancelCountdownLocked();
            if (!signalConnected.getAsBoolean()) {
                failRestore(handle, OperationFailure.Code.CONNECTION_CLOSED, "KnotLink signal channel is not connected");
                return;
            }
            if (handle.selectedBinding != null && interop.client().binding() != handle.selectedBinding) {
                finishRestore(handle, RestoreResult.Outcome.REJECTED,
                        new OperationFailure(OperationFailure.Code.BACKEND_REJECTED, "stale_binding"));
                return;
            }
            startSession(handle, true);
            if (active != handle || handle.phase().isTerminal()) return;
        }
        notifyCountdown("submitted", () -> countdownListener.onSubmitted(handle));

        KnotLinkRequest command = restoreCommand(handle.id(), handle.request());
        if (handle.pinnedRef != null) command.field("file", handle.pinnedRef);
        var submission = handle.selectedBinding == null ? safeQuery(command) : interop.query(command, handle.selectedBinding);
        submission.whenComplete((response, error) -> {
            if (error != null) {
                OperationFailure failure = KnotLinkCommunicationException.failure(error);
                if (awaitUncertainSubmission(handle, failure)) return;
                failRestore(handle, failure.code(), failure.message());
            } else if ((response == null || !response.isOk())) {
                failRestore(handle, OperationFailure.Code.BACKEND_REJECTED, (response == null ? "Missing backend response" : response.displayMessage()));
            } else {
                handle.transition(OperationPhase.RUNNING);
            }
        });
    }

    private void tickCountdown(RestoreOperationHandle handle) {
        int remaining;
        boolean expired;
        synchronized (this) {
            if (active != handle) return;
            if (handle.phase() != OperationPhase.COUNTING_DOWN) {
                cancelCountdownLocked();
                return;
            }
            remaining = remainingSecondsLocked();
            expired = remaining <= 0;
            if (!expired && remaining == lastAnnouncedSecond) {
                return;
            }
            lastAnnouncedSecond = remaining;
        }
        if (expired) {
            submitRestore(handle);
        } else {
            notifyCountdown("tick", () -> countdownListener.onTick(handle, remaining));
        }
    }

    private RestoreControlResult confirm(RestoreOperationHandle handle) {
        synchronized (this) {
            if (active != handle) {
                return RestoreControlResult.NOT_PENDING;
            }
            if (handle.phase() != OperationPhase.COUNTING_DOWN) {
                return RestoreControlResult.ALREADY_SUBMITTED;
            }
            handle.transition(OperationPhase.SUBMITTING);
            cancelCountdownLocked();
        }
        notifyCountdown("confirmed", () -> countdownListener.onConfirmed(handle));
        submitRestore(handle);
        return RestoreControlResult.CONFIRMED;
    }

    RestoreCancelResult cancelRestore(RestoreCancelRequest request) {
        Objects.requireNonNull(request, "request");
        return switch (cancelMatching(request.requestId())) {
            case CANCELLED -> RestoreCancelResult.CANCELLED;
            case ALREADY_SUBMITTED -> RestoreCancelResult.ALREADY_SUBMITTED;
            default -> RestoreCancelResult.NOT_PENDING;
        };
    }

    private RestoreControlResult cancel(RestoreOperationHandle handle) {
        return cancelMatching(handle.id());
    }

    private RestoreControlResult cancelMatching(UUID requestId) {
        RestoreOperationHandle handle;
        synchronized (this) {
            if (!(active instanceof RestoreOperationHandle restore) || !restore.id().equals(requestId)) {
                return RestoreControlResult.NOT_PENDING;
            }
            handle = restore;
            if (handle.phase().isTerminal()) return RestoreControlResult.NOT_PENDING;
            if (handle.phase() != OperationPhase.COUNTING_DOWN) {
                return RestoreControlResult.ALREADY_SUBMITTED;
            }
            cancelCountdownLocked();
            finishHandle(handle, OperationPhase.CANCELLED, new RestoreResult(
                    RestoreResult.Outcome.CANCELLED, handle.request().backupId(), Optional.empty()));
        }
        notifyCountdown("cancelled", () -> countdownListener.onCancelled(handle));
        return RestoreControlResult.CANCELLED;
    }

    private Duration remaining(RestoreOperationHandle handle) {
        synchronized (this) {
            if (active != handle || handle.phase() != OperationPhase.COUNTING_DOWN) {
                return Duration.ZERO;
            }
            return Duration.ofSeconds(remainingSecondsLocked());
        }
    }

    private int remainingSecondsLocked() {
        long remainingNanos = Math.max(0L, restoreDeadlineNanos - nanoTime.getAsLong());
        return (int) Math.ceil(remainingNanos / 1_000_000_000.0);
    }

    private synchronized void handleBackupSignal(
            BackupOperationHandle handle,
            Map<String, String> fields,
            String event) {
        if (handle.protectedBackup) {
            if (handle.phase().isTerminal()) return;
            if (!handle.id().toString().equals(fields.get("request_id"))
                    || !KnotLinkRequest.CALLER_ID.equals(fields.get("from"))) return;
            if ("command_failed".equals(event) && commandMatches(fields, "BACKUP")
                    && "canceled".equals(fields.get("reason"))) {
                finishBackup(handle, BackupResult.Outcome.CANCELLED, null,
                        new OperationFailure(OperationFailure.Code.BACKEND_CANCELLED, "Protected backup cancelled"));
                return;
            }
            if ("backup_success".equals(event)) return; // Per-source event precedes the protected transaction receipt.
            if ("command_completed".equals(event) && commandMatches(fields, "BACKUP")) {
                String result = fields.get("result");
                if (!"true".equals(fields.get("important")) || fields.getOrDefault("file", "").isBlank()
                        || !("created".equals(result) || "reused".equals(result))) {
                    failBackup(handle, OperationFailure.Code.PROTOCOL_ERROR, "Protected backup was not confirmed");
                } else {
                    handle.protectionConfirmed = true; handle.reused = "reused".equals(result);
                    finishBackup(handle, BackupResult.Outcome.CREATED, fields.get("file"), null);
                }
                return;
            }
        }
        if ("backup_success".equals(event)) {
            finishBackup(handle, BackupResult.Outcome.CREATED, fields.get("file"), null);
            return;
        }
        if ("backup_failed".equals(event)) {
            failBackup(
                    handle,
                    OperationFailure.Code.BACKEND_REJECTED,
                    firstNonBlank(fields.get("error"), fields.get("message")));
            return;
        }
        if ("command_failed".equals(event) && commandMatches(fields, "BACKUP")) {
            failBackup(
                    handle,
                    OperationFailure.Code.BACKEND_REJECTED,
                    firstNonBlank(fields.get("error"), fields.get("message")));
            return;
        }
        if ("command_completed".equals(event) && commandMatches(fields, "BACKUP")) {
            if ("no_changes".equalsIgnoreCase(fields.get("result"))) {
                finishBackup(handle, BackupResult.Outcome.NO_CHANGES, null, null);
            } else {
                finishBackup(handle, BackupResult.Outcome.CREATED, fields.get("file"), null);
            }
        }
    }

    private void handleRestoreSignal(
            RestoreOperationHandle handle,
            Map<String, String> fields,
            String event) {
        if ("restore_cancelled".equals(event)) {
            failRestore(
                    handle,
                    OperationFailure.Code.BACKEND_CANCELLED,
                    firstNonBlank(fields.get("reason"), fields.get("message")));
            return;
        }
        if ("restore_finished".equals(event)
                && !"success".equalsIgnoreCase(fields.getOrDefault("status", "failure"))) {
            failRestore(
                    handle,
                    OperationFailure.Code.RESTORE_FAILED,
                    firstNonBlank(fields.get("reason"), fields.get("error")));
            return;
        }
        if ("command_failed".equals(event) && commandMatches(fields, "RESTORE")) {
            failRestore(
                    handle,
                    OperationFailure.Code.BACKEND_REJECTED,
                    firstNonBlank(fields.get("error"), fields.get("message")));
            return;
        }
        if ("hot_restore_complete".equals(event)) {
            String status = fields.getOrDefault("status", "restore_ok_rejoin_failed");
            if ("full_success".equalsIgnoreCase(status)) {
                finishRestore(handle, RestoreResult.Outcome.RESTORED, null);
            } else {
                finishRestore(
                        handle,
                        RestoreResult.Outcome.RESTORED_REJOIN_FAILED,
                        new OperationFailure(OperationFailure.Code.REJOIN_FAILED, status));
            }
        }
    }

    private boolean commandMatches(Map<String, String> fields, String expected) {
        String command = fields.get("command");
        return expected.equalsIgnoreCase(command);
    }

    private void finishBackup(
            BackupOperationHandle handle,
            BackupResult.Outcome outcome,
            String file,
            OperationFailure failure) {
        OperationPhase phase = outcome == BackupResult.Outcome.CANCELLED
                ? OperationPhase.CANCELLED
                : failure == null ? OperationPhase.SUCCEEDED : OperationPhase.FAILED;
        Optional<BackupId> backupId;
        try {
            backupId = Optional.ofNullable(file).map(BackupId::of);
        } catch (IllegalArgumentException exception) {
            failBackup(handle, OperationFailure.Code.PROTOCOL_ERROR, exception.getMessage());
            return;
        }
        BackupResult result = new BackupResult(outcome, backupId, Optional.ofNullable(failure));
        finishHandle(handle, phase, result);
    }

    private void failBackup(
            BackupOperationHandle handle,
            OperationFailure.Code code,
            String message) {
        OperationFailure failure = new OperationFailure(code, safeMessage(message, code));
        BackupResult.Outcome outcome = code == OperationFailure.Code.BUSY
                || code == OperationFailure.Code.NO_ACTIVE_SERVER
                ? BackupResult.Outcome.REJECTED
                : BackupResult.Outcome.FAILED;
        OperationPhase phase = outcome == BackupResult.Outcome.REJECTED
                ? OperationPhase.REJECTED
                : OperationPhase.FAILED;
        BackupResult result = new BackupResult(outcome, Optional.empty(), Optional.of(failure));
        finishHandle(handle, phase, result);
    }

    private void finishRestore(
            RestoreOperationHandle handle,
            RestoreResult.Outcome outcome,
            OperationFailure failure) {
        OperationPhase phase = switch (outcome) {
            case RESTORED, RESTORED_REJOIN_FAILED, RESTART_HANDOFF_ACCEPTED -> OperationPhase.SUCCEEDED;
            case CANCELLED -> OperationPhase.CANCELLED;
            case REJECTED -> OperationPhase.REJECTED;
            case FAILED -> OperationPhase.FAILED;
        };
        RestoreResult result = new RestoreResult(
                outcome,
                handle.request().backupId(),
                Optional.ofNullable(failure));
        finishHandle(handle, phase, result);
    }

    private void failRestore(
            RestoreOperationHandle handle,
            OperationFailure.Code code,
            String message) {
        OperationFailure failure = new OperationFailure(code, safeMessage(message, code));
        RestoreResult result = new RestoreResult(
                RestoreResult.Outcome.FAILED,
                handle.request().backupId(),
                Optional.of(failure));
        finishHandle(handle, OperationPhase.FAILED, result);
    }

    private BackupOperationHandle rejectedBackup(
            BackupRequest request,
            OperationFailure.Code code,
            String message) {
        BackupOperationHandle handle = new BackupOperationHandle(
                UUID.randomUUID(),
                request,
                OperationPhase.SUBMITTING);
        OperationFailure failure = new OperationFailure(code, message);
        handle.finish(
                OperationPhase.REJECTED,
                new BackupResult(
                        BackupResult.Outcome.REJECTED,
                        Optional.empty(),
                        Optional.of(failure)));
        return handle;
    }

    private RestoreOperationHandle rejectedRestore(
            RestoreRequest request,
            OperationFailure.Code code,
            String message) {
        return rejectedRestore(UUID.randomUUID(), request, code, message);
    }

    RestoreOperationHandle rejectedRestore(UUID id, RestoreRequest request,
            OperationFailure.Code code, String message) {
        RestoreOperationHandle handle = new RestoreOperationHandle(
                id,
                request,
                OperationPhase.SUBMITTING);
        handle.bindControls(
                () -> Duration.ZERO,
                () -> RestoreControlResult.NOT_PENDING,
                () -> RestoreControlResult.NOT_PENDING);
        OperationFailure failure = new OperationFailure(code, message);
        handle.finish(
                OperationPhase.REJECTED,
                new RestoreResult(
                        RestoreResult.Outcome.REJECTED,
                        request.backupId(),
                        Optional.of(failure)));
        return handle;
    }

    private void failForShutdown(AbstractOperationHandle<?> current, String message) {
        if (current instanceof BranchCheckoutHandle checkout) { unconfirmed(checkout.id()); return; }
        if (current instanceof BackupOperationHandle backup) {
            if(interop!=null){unconfirmed(backup.id());return;}
            failBackup(backup, OperationFailure.Code.SERVER_STOPPED, message);
        } else if (current instanceof RestoreOperationHandle restore) {
            if(interop!=null && restore.phase()!=OperationPhase.COUNTING_DOWN){unconfirmed(restore.id());return;}
            failRestore(restore, OperationFailure.Code.SERVER_STOPPED, message);
        } else if (current instanceof BackupProtectionHandle protection) {
            failProtection(protection, OperationFailure.Code.SERVER_STOPPED, message);
        } else if (current instanceof CatalogOperationHandle catalog) {
            BackupCatalogResult result = BackupCatalogResult.failed(
                    BackupCatalogResult.Outcome.FAILED,
                    new OperationFailure(OperationFailure.Code.SERVER_STOPPED, message));
            finishHandle(catalog, OperationPhase.FAILED, result);
        }
    }

    OperationHandle<BackupProtectionResult> protection(BackupProtectionRequest request, boolean set) {
        Objects.requireNonNull(request);
        var handle = new BackupProtectionHandle(request);
        synchronized (this) {
            if (closed || !serverAvailable.getAsBoolean()) {
                failProtection(handle, OperationFailure.Code.NO_ACTIVE_SERVER, "No active Minecraft server"); return handle;
            }
            if (hasActiveOperation()) {
                failProtection(handle, OperationFailure.Code.BUSY, "Another current-world operation is active"); return handle;
            }
            if (set && !signalConnected.getAsBoolean()) {
                failProtection(handle, OperationFailure.Code.CONNECTION_CLOSED, "KnotLink signal channel is not connected"); return handle;
            }
            active = handle;
        }
        String command = set ? "MARK_IMPORTANT" : "GET_IMPORTANCE";
        discoverProtection(handle, command, false, () -> {
            var wire = KnotLinkRequest.command(command).conversation(handle.id()).field("current_save", true)
                    .field("file", request.backupId().value());
            if (set) wire.field("important", request.important());
            safeQuery(wire).whenComplete((response, error) -> {
                synchronized (this) {
                    if (handle.phase().isTerminal()) return;
                    if (error != null) { var f = KnotLinkCommunicationException.failure(error); failProtection(handle, f.code(), f.message()); return; }
                    if (response == null || (response == null || !response.isOk())) { failProtection(handle, OperationFailure.Code.BACKEND_REJECTED, response == null ? "Missing response" : (response == null ? "Missing backend response" : response.displayMessage())); return; }
                    var fields = response.fields();
                    var flag = fields.get("important");
                    if (!handle.id().toString().equals(fields.get("request_id"))
                            || !KnotLinkRequest.CALLER_ID.equals(fields.get("from"))
                            || !request.backupId().value().equals(fields.get("file"))
                            || !("true".equals(flag) || "false".equals(flag))
                            || set && Boolean.parseBoolean(flag) != request.important()) {
                        failProtection(handle, OperationFailure.Code.PROTOCOL_ERROR, "Invalid protection receipt"); return;
                    }
                    finishHandle(handle, OperationPhase.SUCCEEDED, new BackupProtectionResult(BackupProtectionResult.Outcome.SUCCESS,
                            request.backupId(), Optional.of(Boolean.parseBoolean(flag)), Optional.empty()));
                }
            });
        });
        return handle;
    }

    private void discoverProtection(AbstractOperationHandle<?> handle, String command, boolean requireProtect, Runnable submit) {
        try {
        capabilities.get().whenComplete((response, error) -> {
            synchronized (this) {
                if (handle.phase().isTerminal() || active != handle) return;
                try {
                    if (error != null) { var f = KnotLinkCommunicationException.failure(error); failProtectionOperation(handle, f.code(), f.message()); return; }
                    if (response == null || response.outcome() != com.leafuke.minebackup.api.v2.BackendCapabilitiesResult.Outcome.SUCCESS) { failProtectionOperation(handle, response != null && response.outcome() == com.leafuke.minebackup.api.v2.BackendCapabilitiesResult.Outcome.FAILED ? OperationFailure.Code.COMMUNICATION_ERROR : OperationFailure.Code.UNSUPPORTED, response == null ? "Missing capability response" : response.detail()); return; }
                    var declaration = response.commands().get(command);
                    if (declaration == null || requireProtect && !declaration.parameters().containsKey("protect")) {
                        failProtectionOperation(handle, OperationFailure.Code.UNSUPPORTED, "Backend does not support " + command + " protection"); return;
                    }
                    submit.run();
                } catch (RuntimeException invalid) { failProtectionOperation(handle, OperationFailure.Code.PROTOCOL_ERROR, invalid.getMessage()); }
            }
        });
        } catch (RuntimeException unavailable) {
            failProtectionOperation(handle, OperationFailure.Code.COMMUNICATION_ERROR, unavailable.getMessage());
        }
    }

    private void failProtectionOperation(AbstractOperationHandle<?> handle, OperationFailure.Code code, String message) {
        if (handle instanceof BackupOperationHandle backup) failBackup(backup, code, message);
        else failProtection((BackupProtectionHandle) handle, code, message);
    }

    private void failProtection(BackupProtectionHandle handle, OperationFailure.Code code, String message) {
        var outcome = code == OperationFailure.Code.UNSUPPORTED ? BackupProtectionResult.Outcome.UNSUPPORTED
                : code == OperationFailure.Code.BUSY || code == OperationFailure.Code.NO_ACTIVE_SERVER
                ? BackupProtectionResult.Outcome.REJECTED : BackupProtectionResult.Outcome.FAILED;
        finishHandle(handle, outcome == BackupProtectionResult.Outcome.REJECTED || outcome == BackupProtectionResult.Outcome.UNSUPPORTED
                ? OperationPhase.REJECTED : OperationPhase.FAILED,
                new BackupProtectionResult(outcome, handle.request.backupId(), Optional.empty(), Optional.of(new OperationFailure(code, message))));
    }

    private synchronized boolean hasActiveOperation() {
        return active != null && !active.phase().isTerminal();
    }

    private synchronized boolean awaitUncertainSubmission(AbstractOperationHandle<?> handle, OperationFailure failure) {
        return active == handle && session != null && !ending.contains(handle)
                && (failure.code() == OperationFailure.Code.CONNECTION_CLOSED
                    || failure.code() == OperationFailure.Code.RESPONSE_TIMEOUT);
    }

    private void release(AbstractOperationHandle<?> handle) {
        synchronized (this) {
            if (active == handle) {
                cancelCountdownLocked();
                if (sessionWatch != null) sessionWatch.cancel(false);
                sessionWatch = null;
                if (session != null && session.wireRequestId() != null) {
                    completedWireIds.add(session.wireRequestId());
                    if (completedWireIds.size() > 128) completedWireIds.remove(completedWireIds.iterator().next());
                }
                session = null;
                active = null;
            }
        }
    }

    private void cancelCountdownLocked() {
        ScheduledFuture<?> future = countdownFuture;
        countdownFuture = null;
        restoreDeadlineNanos = 0L;
        lastAnnouncedSecond = -1;
        if (future != null) {
            future.cancel(false);
        }
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second;
    }

    private static String safeMessage(String message, OperationFailure.Code code) {
        return message == null || message.isBlank() ? code.name() : message;
    }

    @Override
    public void close() {
        AbstractOperationHandle<?> current;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            cancelCountdownLocked();
            current = active;
        }
        failForShutdown(current, "MineBackup runtime closed");
    }

    private static void notifyCountdown(String phase, Runnable notification) {
        try {
            notification.run();
        } catch (RuntimeException | LinkageError exception) {
            MineBackup.LOGGER.warn("Failed to deliver restore countdown {} notification; continuing operation.", phase, exception);
        }
    }
}
