package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.dedicated.DedicatedRestoreManager;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.knotlink.KnotLinkCommunicationException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** One API implementation. Platform lifecycles own the concrete services and server. */
abstract class CoreRuntime implements MineBackupApi {
    volatile boolean operationsAvailable;
    volatile boolean dedicatedServer;

    abstract boolean hasServer();
    abstract CurrentWorldOperationCoordinator operations();
    abstract AutoBackupScheduler automation();
    abstract CloudOperations cloud();
    abstract DedicatedRestoreManager dedicatedRestore();
    abstract void rememberLocal(OperationHandle<?> handle);
    public abstract InteropRequests knotLink();

    @Override
    public CompletionStage<LinkedOperationStatus> observeOperation(
            UUID domain, UUID id) {
        return knotLink().client().observe(domain, id)
                .handle(
                        (s, err) -> {
                            if (err != null)
                                return new LinkedOperationStatus(
                                        domain,
                                        id,
                                        Optional.empty(),
                                        Optional.of(KnotLinkCommunicationException.failure(err)));
                            Optional<CloudOperationResult> cloudResult = Optional.empty();
                            if (s.result() != null && Set.of("cloudUpload", "cloudHistoryPull").contains(s.kind())) {
                                try { cloudResult = Optional.of(CloudOperations.result(s, null)); }
                                catch (java.io.IOException | IllegalArgumentException invalid) {
                                    return new LinkedOperationStatus(domain, id, Optional.empty(),
                                            Optional.of(new OperationFailure(OperationFailure.Code.PROTOCOL_ERROR, "invalid_message")));
                                }
                            }
                            return new LinkedOperationStatus(
                                    domain,
                                    id,
                                    Optional.of(
                                            new LinkedOperationStatus.Snapshot(
                                                    s.kind(),
                                                    s.target(),
                                                    s.rev(),
                                                    s.state(),
                                                    s.result() == null
                                                            ? Optional.empty()
                                                            : Optional.of(
                                                                    s.result()
                                                                            .get("outcome")
                                                                            .getAsString()),
                                                    Optional.ofNullable(s.disk()),
                                                    s.recoveryPending(),
                                                    Optional.ofNullable(s.reopen()),
                                                    Optional.ofNullable(s.followUp()),
                                                    s.branchId() == null ? Optional.empty() : Optional.of(new BranchTip(
                                                            new BranchRef(domain, s.target(), s.branchId()), s.branchUpdateId())),
                                                    s.handoffConfirmed(), cloudResult,
                                                    "restore".equals(s.kind()) && s.result() != null
                                                            && "succeeded".equals(s.result().get("outcome").getAsString())
                                                            ? Optional.of(BackupId.of(s.result().get("backupRef").getAsString()))
                                                            : Optional.empty())),
                                    Optional.empty());
                        });
    }

    @Override
    public Optional<UUID> linkedDomainId(){return Optional.ofNullable(knotLink().client().binding()).map(b->b.endpoint().domain());}

    @Override
    public Optional<String> linkedTargetRef() {
        return Optional.ofNullable(knotLink().client().binding()).filter(b -> b.id() != null)
                .map(b -> b.choice().target());
    }

    @Override
    public int apiVersion() {
        return MineBackupApi.API_VERSION;
    }

    @Override
    public OperationHandle<BackupResult> backupCurrent(BackupRequest request) {
        return backupSelected(request, null);
    }

    public OperationHandle<BackupResult> backupSelected(BackupRequest request, InteropClient.Binding expected) {
        OperationHandle<BackupResult> handle = operations().startBackup(request, false, expected);
        rememberLocal(handle);
        automation().observeExternalBackup(handle);
        return handle;
    }

    @Override
    public OperationHandle<ProtectedBackupResult> backupProtectedCurrent(BackupRequest request) {
        var handle = operations().startBackup(request, true);
        rememberLocal(handle);
        automation().observeExternalBackup(handle);
        return handle.protectedView();
    }

    @Override
    public OperationHandle<BackupProtectionResult> setBackupProtection(
            BackupProtectionRequest request) { return operations().protection(request, true); }

    @Override
    public CompletionStage<BackupProtectionResult> queryBackupProtection(
            BackupProtectionRequest request) { return operations().protection(request, false).completion(); }

    @Override
    public CompletionStage<BackupView> listBackupView(String callerId, Optional<BranchRef> branch) {
        CallerId.normalize(callerId);
        return BackupViews.read(knotLink(), java.util.Objects.requireNonNull(branch));
    }

    @Override
    public CloudOperationHandle uploadBackup(String callerId, BackupReference backup) {
        return cloud().start(callerId, java.util.Objects.requireNonNull(backup), knotLink().client().binding());
    }

    @Override
    public CloudOperationHandle pullCloudHistory(String callerId) {
        return cloud().start(callerId, null, knotLink().client().binding());
    }

    public CloudOperationHandle cloudSelected(String callerId, BackupReference backup, InteropClient.Binding expected) {
        return cloud().start(callerId, backup, expected);
    }

    @Override
    public CompletionStage<BranchCatalogResult> listCurrentBranches(BranchCatalogRequest request) {
        return BranchCatalog.read(knotLink(), java.util.Objects.requireNonNull(request)).thenApply(result -> {
            if (!dedicatedServer || request.tip().isEmpty() || result.entries().stream().noneMatch(entry ->
                    entry.selection().isPresent() && entry.state() != BranchEntry.State.ALREADY_CURRENT)) return result;
            var restart = dedicatedRestore().availability(Config.get().dedicatedRestore(), Path.of("").toAbsolutePath());
            return restart.available() ? result : BranchCatalogResult.failed(
                    new OperationFailure(OperationFailure.Code.RESTART_UNAVAILABLE, restart.reason()));
        });
    }

    @Override
    public OperationHandle<BranchCheckoutResult> checkoutCurrentBranch(BranchCheckoutRequest request) {
        java.util.Objects.requireNonNull(request);
        var handle = operations().checkout(request);
        rememberLocal(handle);
        return handle;
    }

    @Override
    public OperationHandle<RestoreResult> restoreCurrent(RestoreRequest request) {
        return restoreSelected(request, null);
    }

    @Override
    public Optional<PreparedRestore> prepareRestore(BackupReference source, RestoreRequest request) {
        var binding = knotLink().client().binding();
        if (binding == null || binding.id() == null || binding.world() != knotLink().client().world()
                || !source.domainId().equals(binding.endpoint().domain())
                || !source.targetRef().equals(binding.choice().target())
                || !request.backupId().filter(source.backupId()::equals).isPresent()) return Optional.empty();
        UUID id = UUID.randomUUID();
        return Optional.of(new PreparedRestore(id, () -> restoreSelected(request, binding, id)));
    }

    public OperationHandle<RestoreResult> restoreSelected(RestoreRequest request, InteropClient.Binding expected) {
        return restoreSelected(request, expected, UUID.randomUUID());
    }

    private OperationHandle<RestoreResult> restoreSelected(RestoreRequest request,
            InteropClient.Binding expected, UUID id) {
        if (dedicatedServer && operationsAvailable) {
            DedicatedRestoreManager.Availability availability = dedicatedRestore().availability(
                    Config.get().dedicatedRestore(),
                    Path.of("").toAbsolutePath());
            if (!availability.available()) {
                return operations().rejectedRestore(id, request,
                        OperationFailure.Code.RESTART_UNAVAILABLE,
                        availability.reason());
            }
        }
        var handle = operations().restoreCurrent(request, expected, id);
        rememberLocal(handle);
        return handle;
    }

    public Optional<InternalRestoreHandle> pendingRestore() {
        return operations().pendingRestore();
    }

    public RestoreControlResult confirmPendingRestore() {
        return operations().pendingRestore()
                .map(InternalRestoreHandle::confirm)
                .orElse(RestoreControlResult.NOT_PENDING);
    }

    public RestoreControlResult cancelPendingRestore() {
        return operations().pendingRestore()
                .map(InternalRestoreHandle::cancel)
                .orElse(RestoreControlResult.NOT_PENDING);
    }

    public AutoBackupUpdateResult startAutomaticBackup(Duration interval) {
        return legacyResult(automation().start(interval, CurrentWorldAutomationMode.BACKUP));
    }

    public AutoBackupUpdateResult stopAutomaticBackup() {
        return legacyResult(automation().stop());
    }

    public AutomationUpdateResult startCurrentWorldAutomation(
            Duration interval,
            CurrentWorldAutomationMode mode) {
        return automation().start(interval, mode);
    }

    public AutomationUpdateResult stopCurrentWorldAutomation() {
        return automation().stop();
    }

    public AutoBackupState automaticBackupState() {
        return automation().state();
    }

    @Override
    public CurrentWorldAutomationState currentWorldAutomation() {
        return automation().automationState();
    }

    @Override
    public CompletionStage<BackupCatalogResult> listCurrentBackups(BackupCatalogRequest request) {
        return operations().listCurrentBackups(request);
    }

    @Override
    public CompletionStage<BackupCatalogDetailsResult> listCurrentBackupDetails(BackupCatalogRequest request) {
        return operations().listCurrentBackupDetails(request);
    }

    private final BackendQueries sharedBackendQueries =
            new BackendQueries(
                    request -> knotLink().query(request),
                    () -> this,
                    () ->
                            knotLink().client().signalConnected()
                                    ? BackendStatusResult.ChannelState
                                            .CONNECTED
                                    : BackendStatusResult.ChannelState
                                            .UNKNOWN);

    @Override
    public CompletionStage<BackendCapabilitiesResult> backendCapabilities(
            BackendCapabilitiesRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return knotLink().capabilities(request.refresh());
    }

    @Override
    public CompletionStage<BackendStatusResult> backendStatus(
            BackendStatusRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return sharedBackendQueries.status();
    }

    @Override
    public RestoreCancelResult cancelRestore(
            RestoreCancelRequest request) {
        var result = operations().cancelRestore(request);
        org.slf4j.LoggerFactory.getLogger("minebackup").debug("Restore cancellation by {} for {}: {}",
                request.callerId(), request.requestId(), result);
        return result;
    }

    @Override
    public RuntimeStatus runtimeStatus() {
        RuntimeEnvironment environment = !hasServer()
                ? RuntimeEnvironment.NONE
                : dedicatedServer ? RuntimeEnvironment.DEDICATED : RuntimeEnvironment.INTEGRATED;
        DedicatedRestoreManager.Availability availability = dedicatedServer
                ? dedicatedRestore().availability(
                        Config.get().dedicatedRestore(),
                        Path.of("").toAbsolutePath())
                : new DedicatedRestoreManager.Availability(
                        false,
                        "Not running on a dedicated server",
                        new com.leafuke.minebackup.dedicated.RestartScriptResolver.Resolution(
                                false, null, java.util.List.of(), "Not dedicated"));
        return new RuntimeStatus(
                environment,
                operationsAvailable,
                dedicatedServer && availability.available(),
                dedicatedServer && availability.available()
                        ? Optional.empty()
                        : Optional.of(availability.reason()),
                operations().activeSnapshot(),
                automation().state(),
                dedicatedRestore().lastStatus());
    }

    private static AutoBackupUpdateResult legacyResult(AutomationUpdateResult result) {
        CurrentWorldAutomationState state = result.state();
        AutoBackupState legacy = state.mode() == CurrentWorldAutomationMode.BACKUP
                ? new AutoBackupState(true, state.interval(), state.nextRun())
                : AutoBackupState.disabled();
        return new AutoBackupUpdateResult(result.success(), legacy, result.failure());
    }
}
