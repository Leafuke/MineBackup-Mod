package com.leafuke.minebackup.api.v2;

import com.leafuke.minebackup.MineBackup;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

/** Stable in-process integration API v2; 3.4 adds compatible read-only diagnostics and restore cancellation. */
public interface MineBackupApi {
    int API_VERSION = 2;

    static MineBackupApi getInstance() {
        return MineBackup.api();
    }

    int apiVersion();

    /** Capture this id with a submitted handle to recheck its original backend even after switching worlds. */
    default java.util.Optional<java.util.UUID> linkedDomainId(){return java.util.Optional.empty();}

    /** Current verified source, for checking a previously captured reference after re-entry. */
    default Optional<String> linkedTargetRef() { return Optional.empty(); }

    /**
     * Allows callers to recheck a previously issued handle after an uncertain local observation.
     */
    default java.util.concurrent.CompletionStage<LinkedOperationStatus> observeOperation(
            java.util.UUID domainId, java.util.UUID operationId) {
        return java.util.concurrent.CompletableFuture.completedFuture(
                new LinkedOperationStatus(
                        domainId,
                        operationId,
                        java.util.Optional.empty(),
                        java.util.Optional.of(
                                new OperationFailure(
                                        OperationFailure.Code.UNSUPPORTED, "unsupported"))));
    }

    OperationHandle<BackupResult> backupCurrent(BackupRequest request);

    default OperationHandle<ProtectedBackupResult> backupProtectedCurrent(BackupRequest request) {
        java.util.Objects.requireNonNull(request);
        return new CompletedOperationHandle<>(request.callerId(), ProtectedBackupResult.unsupported());
    }

    default OperationHandle<BackupProtectionResult> setBackupProtection(BackupProtectionRequest request) {
        java.util.Objects.requireNonNull(request);
        return new CompletedOperationHandle<>(request.callerId(), BackupProtectionResult.unsupported(request.backupId()));
    }

    default CompletionStage<BackupProtectionResult> queryBackupProtection(BackupProtectionRequest request) {
        java.util.Objects.requireNonNull(request);
        return java.util.concurrent.CompletableFuture.completedFuture(BackupProtectionResult.unsupported(request.backupId()));
    }

    OperationHandle<RestoreResult> restoreCurrent(RestoreRequest request);

    /** Empty when unsupported, the backup differs, or the selected source is no longer bound. */
    default Optional<PreparedRestore> prepareRestore(BackupReference source, RestoreRequest request) {
        return Optional.empty();
    }

    CompletionStage<BackupCatalogResult> listCurrentBackups(BackupCatalogRequest request);

    /** Reads the current world's backup metadata. The returned ID can be used for restore. */
    default CompletionStage<BackupCatalogDetailsResult> listCurrentBackupDetails(BackupCatalogRequest request) {
        return listCurrentBackups(request).thenApply(result -> new BackupCatalogDetailsResult(
                result.outcome(),
                result.entries().stream()
                        .map(entry -> new BackupDetail(entry.backupId(), entry.createdAt(),
                                Optional.empty(), Optional.empty()))
                        .toList(),
                result.failure()));
    }

    /** Empty branch selects the active branch, or the source catalog on older backends. */
    default CompletionStage<BackupView> listBackupView(String callerId, Optional<BranchRef> branch) {
        return java.util.concurrent.CompletableFuture.completedFuture(BackupView.failed(
                new OperationFailure(OperationFailure.Code.UNSUPPORTED, "unsupported_option")));
    }

    default CloudOperationHandle uploadBackup(String callerId, BackupReference backup) {
        return CloudOperationHandle.unsupported(callerId);
    }

    /** Pulls the bound project's history metadata. Completion does not imply local payload availability. */
    default CloudOperationHandle pullCloudHistory(String callerId) {
        return CloudOperationHandle.unsupported(callerId);
    }

    /** Read branches for the current source, or preview one exact tip without issuing a world operation. */
    default CompletionStage<BranchCatalogResult> listCurrentBranches(BranchCatalogRequest request) {
        java.util.Objects.requireNonNull(request);
        return java.util.concurrent.CompletableFuture.completedFuture(BranchCatalogResult.failed(
                new OperationFailure(OperationFailure.Code.UNSUPPORTED, "unsupported_option")));
    }

    /** The caller owns user confirmation. Submit the selection obtained from a preview. */
    default OperationHandle<BranchCheckoutResult> checkoutCurrentBranch(BranchCheckoutRequest request) {
        return new CompletedOperationHandle<>(request.callerId(), BranchCheckoutResult.refused(request.selection().tip(),
                new OperationFailure(OperationFailure.Code.UNSUPPORTED, "unsupported_option")));
    }

    RuntimeStatus runtimeStatus();

    default CompletionStage<BackendCapabilitiesResult> backendCapabilities(BackendCapabilitiesRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return java.util.concurrent.CompletableFuture.completedFuture(
                BackendCapabilitiesResult.unavailable(BackendCapabilitiesResult.Outcome.UNSUPPORTED,
                        "This MineBackup implementation does not expose backend capabilities"));
    }

    default CompletionStage<BackendStatusResult> backendStatus(BackendStatusRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return java.util.concurrent.CompletableFuture.completedFuture(
                BackendStatusResult.unavailable(BackendStatusResult.Outcome.UNSUPPORTED, null));
    }

    /** A UUID is sufficient; callerId attributes the cancellation without enforcing ownership. */
    default RestoreCancelResult cancelRestore(RestoreCancelRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        return RestoreCancelResult.UNSUPPORTED;
    }

    default CurrentWorldAutomationState currentWorldAutomation() {
        RuntimeStatus status = runtimeStatus();
        if (!status.currentWorldAvailable()) {
            return CurrentWorldAutomationState.unavailable();
        }
        AutoBackupState legacy = status.automaticBackup();
        if (legacy.enabled()) {
            return new CurrentWorldAutomationState(
                    true,
                    Optional.empty(),
                    CurrentWorldAutomationMode.BACKUP,
                    legacy.interval(),
                    legacy.nextRun());
        }
        return status.currentWorldAvailable()
                ? CurrentWorldAutomationState.disabled(null)
                : CurrentWorldAutomationState.unavailable();
    }
}
