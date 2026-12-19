# MineBackup API v2

API v2 is shipped in `com.leafuke.minebackup.api.v2` on all thirteen maintained
MineBackup-Mod builds. Its public types are independent of Minecraft,
loaders, KnotLink, and chat components. Completion callbacks may run on a
worker thread. Dispatch game and UI work to the appropriate game thread.

When several verified projects cover a world and it has no current selection,
`backupCurrent` and `backupProtectedCurrent` complete as rejected with
`OperationFailure.Code.TARGET_SELECTION_REQUIRED`. This condition does not
reserve an operation or schedule a retry. An administrator can select or pin a
project through the game settings or server commands. A later request uses the
selection. Scheduled backups keep their usual interval.

Current-world mutations require a connected signal channel before submission.
Operation completion is bounded; a timeout is a failed, unconfirmed result, not
proof that the backend stopped or that an archive is safe. Hot-backup timeout
resumes automatic saving. No automatic retry is performed, and a late receipt
cannot change an already-completed handle. Cleanup releases the originating
session before invoking completion callbacks. Existing API v2 signatures and
result types remain compatible. See the [interoperability guide](INTEROP-V3.md)
and [manual validation matrix](MANUAL-MATRIX-zh.md).

```java
MineBackupApi api = MineBackupApi.getInstance();
BackupRequest request = BackupRequest.create(
        "just_enough_accidents:incident",
        "Creeper explosion")
        .withPresentation(OperationPresentation.callerManaged())
        .withParameter("compression_method", "zstd");

api.backupCurrent(request).completion().thenAccept(result -> {
    result.backupId().ifPresent(id -> {
        RestoreRequest restore = RestoreRequest.backup(
                "just_enough_accidents:incident", id);
        // Schedule Minecraft UI work onto the appropriate game thread.
    });
});
```

Caller identifiers are normalized to lower case, are at most 64 characters,
and may contain `a-z`, digits, `.`, `_`, `-`, and `:`. `BackupId` accepts only
one safe file-name segment; path separators, control characters, `.` and `..`
are rejected when a request is constructed.

## Feedback ownership

`FeedbackPolicy.DEFAULT` keeps MineBackup's normal broadcasts.
`CALLER_MANAGED` suppresses optional progress broadcasts for that request so an
integration can send its own messages. Safety-required kick and rejoin
surfaces remain active. An integration may override those surfaces with an
`OperationPresentation` template; missing templates use MineBackup defaults.

Stable slot arguments are:

| Slot | Arguments |
|---|---|
| `BACKUP_STARTED` | world |
| `BACKUP_SUCCEEDED` | world, backup |
| `BACKUP_FAILED` | world, error |
| `BACKUP_NO_CHANGES` | world |
| `RESTORE_COUNTDOWN_STARTED`, `RESTORE_COUNTDOWN_TICK` | seconds |
| `RESTORE_CONFIRM`, `RESTORE_CANCEL` | none |
| `RESTORE_PREPARING` | world, backup |
| `RESTORE_KICK`, `RESTORE_REJOIN` | world, backup |
| `RESTORE_SUCCEEDED` | world, backup |
| `RESTORE_FAILED` | world, backup, error |

## Read-only queries

MineBackup-Mod 4.0.0 reads the bound target's v3 backup catalog. Use the exact
`BackupId` for restore or protection. The adapter exposes the catalog label
in `BackupEntry.comment()` and the creation time when supplied. Catalog order
is undefined. A folder-copy target can complete without an archive ID.

`listCurrentBackupDetails(BackupCatalogRequest)` is the read-only catalog
method for callers that need the original history comment. It returns a
`CompletionStage<BackupCatalogDetailsResult>` with the same outcomes and
failures as the existing catalog. Each `BackupDetail` contains the exact
`BackupId` plus optional `createdAt`, `comment`, and `label` fields. A
present empty comment means the backend supplied an empty comment.
`label` is the complete archive name or backend display name. The default
implementation provides only ID and time from the existing catalog.
Require a build that exposes this method or probe for the method when
supporting older builds. Callers schedule game-thread work from the
asynchronous completion. Entry order is unspecified. The catalog reports a
failure when its combined pages exceed the runtime's read budget.

In a feedback template the backup argument contains the exact reference when
available. The default chat message looks up its display name within the same
backend and target. If the name is unavailable, chat identifies the value as a
backup ID. A catalog lookup only reads metadata.

`runtimeStatus()` reports the environment, current operation, read-only
automatic-backup schedule, dedicated restore availability, and the last
persisted dedicated handoff result. This API reads the automation plan. Use
the server's `/mb auto` commands to change that plan.

`currentWorldAutomation()` is the complete read-only automation view. It
returns `CurrentWorldAutomationState`, including current-world availability,
the optional display name, `CurrentWorldAutomationMode` (`OFF`, `BACKUP`, or
`REMIND`), the interval, and the next trigger time. The method has a default
implementation so API v2 implementations compiled before this addition remain
binary compatible.

The older `RuntimeStatus.automaticBackup()` and `AutoBackupState` members remain
unchanged. They report enabled only for `BACKUP`; `REMIND` deliberately appears
disabled in this legacy view. Consumers that need to distinguish reminders
must call `currentWorldAutomation()`.

```java
CurrentWorldAutomationState automation = api.currentWorldAutomation();
if (automation.mode() == CurrentWorldAutomationMode.REMIND) {
    automation.nextRun().ifPresent(next -> renderReminderTime(next));
}
```

`RestoreResult.Outcome.RESTART_HANDOFF_ACCEPTED` is dedicated-server-only. It
means MineBackup safely handed ownership to the sidecar; it does not mean the
world has been restored or the new server is online.

## Restoring a previously selected backup

The thirteen 4.1.0 targets expose `prepareRestore` for integrations
that must bind a restore to an exact `BackupReference`. Recheck the selected
branch, revision, local availability and readiness before preparing. The
reference's domain, target and backup ID must match the current world binding
and the request; an empty result means preparation is unavailable or stale.

Preparation allocates an operation ID without writing or taking the world
operation lock. Persist that ID and the original reference outside the world,
then call `submit()` once. Closing an unused preparation abandons it; closing
after submission does not cancel the operation. Submission can still be
rejected, and the original binding is checked again before a countdown is
submitted. Use the existing cancellation API for a pending countdown.

After an uncertain outcome or dedicated handoff, use `observeOperation` with
the original domain and ID. Check the operation identity, kind, terminal
outcome, `Snapshot.restoredBackup()`, disk and recovery state, and the handoff
confirmation when applicable. `linkedDomainId()` and `linkedTargetRef()` help
verify the current source after re-entry. A restart script starting does not
prove the restore succeeded, and an observation timeout must not trigger another
write. API v2 remains version 2; probe for the actual methods and types before
loading an adapter, since older JARs do not provide this extension.

## Cloud downloads in 4.1.0

All 13 builds retain the four-argument `BackupView.Entry` constructor. It
sets `cloudRestorable()` to false. The new flag is separate from `ready()`.
It requires a live binding with `restoreCloud`, the restore capability for
the current environment, and an eligible row. Check both the target and the
operation capability before offering a cloud restore.

A player selecting a specific backup through the current-world command
allows the desktop backend to prepare it when supported. API callers must
explicitly opt in with `request.withParameter("allow_cloud_download", "true")`
on a selected current-world backup. Check the RESTORE parameter declaration
first. Leave the parameter absent for a local request. Explicit other-target
operations cannot request downloads. The desktop app owns credentials,
download and verification. A timeout does not authorize another restore.

## Planned integration patterns

DeathRewind can own concise feedback while scheduling ordinary API calls:

```java
BackupRequest periodic = BackupRequest.create("deathrewind:periodic")
        .withPresentation(OperationPresentation.callerManaged());
scheduler.scheduleAtFixedRate(
        () -> api.backupCurrent(periodic),
        5, 5, TimeUnit.MINUTES);
```

This does not modify the administrator's world-bound `/mb auto` plan. The caller owns
its timer and must avoid claiming a restore point when the result is
`NO_CHANGES`, `BUSY`, or failed.

Time Machine can populate a read-only browser without gaining access to
arbitrary FolderRewind targets:

```java
api.listCurrentBackups(BackupCatalogRequest.create("time_machine:browser"))
        .thenAccept(result -> {
            if (result.outcome() == BackupCatalogResult.Outcome.SUCCESS) {
                result.entries().forEach(entry -> render(entry.backupId()));
            }
        });
```

Catalog order is undefined under the current protocol. Integrations should sort
for display and tolerate absent time, size, and comment metadata.

## Backend capabilities, diagnostics, and countdown cancellation

All thirteen maintained mod builds expose `backendCapabilities`, `backendStatus`, and `cancelRestore`. These additions first appeared in 3.4.0. `API_VERSION` stays 2 and the existing public record constructors remain available. The default methods return `UNSUPPORTED` for implementations without those features.

In 4.0.0 `backendCapabilities` projects the selected v3 target's advertised capabilities into the existing API result. A request created with `refreshed()` refreshes discovery first. `backendStatus` reads the v3 status catalog, with separate observations for query and signal. Fields can be absent. Capability and transport results are advisory; still handle rejection when submitting the operation. Older protocol routes are probed for read-only diagnostics.

`cancelRestore(RestoreCancelRequest.create(callerId, operationUuid))` atomically cancels a matching restore only in `COUNTING_DOWN`. UUID possession is sufficient; callerId is attribution, not ownership. The result is `CANCELLED`, `NOT_PENDING`, `ALREADY_SUBMITTED`, or `UNSUPPORTED`. Cancellation never stops a submitted backend restore. Administrators retain the existing `/mb stop` behavior.

Localize the structured `OperationFailure.code()` in user interfaces and retain `OperationFailure.message()` for diagnostics. Use the [interoperability guide](INTEROP-V3.md) for 4.0.0 and [3.4.0 diagnostics notes](BACKEND-CAPABILITIES.md) for the earlier wire contract.


## Protected backups

The thirteen maintained targets expose these additive API v2 methods:

```java
api.setBackupProtection(BackupProtectionRequest.set("addon:pin", backupId, true));
api.queryBackupProtection(BackupProtectionRequest.query("addon:pin", backupId));
api.backupProtectedCurrent(BackupRequest.create("addon:record", "Before the expedition"));
```

`setBackupProtection` returns `OperationHandle<BackupProtectionResult>`; query returns `CompletionStage<BackupProtectionResult>`. A successful result has an explicit `important` value. Rejection, unsupported implementations, communication errors and missing targets never become `false`. These methods operate only on the current bound world, share its operation gate, and query backend capabilities first. Callers enforce player authorization. Cancellation attribution does not confer authorization.

`backupProtectedCurrent` returns `OperationHandle<ProtectedBackupResult>`. `CREATED` and `REUSED` require a version reference and confirmed protection. Other outcomes are `CANCELLED`, `REJECTED`, `FAILED`, and `UNSUPPORTED`. A reused backup keeps its original name and comment. The effective source must be complete and unfiltered. A successful folder-copy update returns `BackupResult.Outcome.COPIED` with an empty backup ID. Use the protected API for the `protect` option.

In 4.0.0 protection is confirmed by the correlated v3 receipt for the exact backup reference and its persistent protection flag. Querying a protection flag reports the version's retention annotation. Check backup readiness separately before requesting a restore.

New methods have default unsupported implementations. An old JAR may not contain the new types at all: check method availability before loading an adapter that references them, as Time-Machine does. The same 3.4.0 number does not prove support.

Use the exact opaque backup reference from the backend. Labels and archive names are for display.


## Per-request countdown and capability discovery

```java
var request = RestoreRequest.backup("addon:travel", backupId).withCountdownSeconds(5);
api.restoreCurrent(request);
api.backendCapabilities(BackendCapabilitiesRequest.create("addon:preview"));
api.backendCapabilities(BackendCapabilitiesRequest.create("addon:refresh").refreshed());
```

`RestoreRequest.countdownSeconds()` is optional. Its original six-argument constructor and factories remain available. An absent value uses the configured countdown; accepted operations freeze the effective value. Overrides accept 0–300 whole seconds, with zero submitting immediately. `immediate()` clears the override; a subsequent `withCountdownSeconds(...)` switches back to the specified countdown. Other copy methods preserve it. This is a local scheduling option, never a FolderRewind parameter or a global configuration edit.

Successful capability snapshots carry a nonzero `generation()` for the current
world and v3 binding. Ordinary reads share that generation. A completed explicit
refresh advances it even when the backend advertises the same options. Changing
world, project, or backend connection also invalidates the earlier generation.
Concurrent callers share an in-flight discovery. Cancelling one caller's future
leaves that discovery available to the others.

For a preview, store its generation and advertised options. At confirmation,
read the current snapshot and require both to match. For checkout also use the
exact branch selection returned by the preview. A query whose world has closed
returns `UNAVAILABLE`. The original four-argument result constructor and
one-argument request constructor remain available.

For older JARs, probe method presence before loading a typed countdown adapter.

## Branch checkout

The current FolderRewind binding must be a single world in a version-history project. Discover both Java methods and the backend declarations `LIST_BRANCHES` and `CHECKOUT`. Other API v2 implementations may return `UNSUPPORTED`. Addons that also load against older JARs must isolate references to the new types until their presence is established.

`listCurrentBranches(BranchCatalogRequest.list(caller))` returns the project, source, active branch/update IDs and immutable branch entries. Names are for display. Keep the selected entry's `BranchTip`, which includes the backend domain, managed target, branch ID and update ID. Preview that exact tip when the player selects it. For a concrete manual integration, the following three methods can be called from a development addon's list, preview and confirmation controls respectively.

```java
import com.leafuke.minebackup.api.v2.*;
import java.util.concurrent.CompletionStage;

final class TravelBranches {
    private static final String CALLER = "timemachine:branch";

    static CompletionStage<BranchCatalogResult> list() {
        return MineBackupApi.getInstance().listCurrentBranches(BranchCatalogRequest.list(CALLER));
    }

    static CompletionStage<BranchCatalogResult> preview(BranchEntry entry) {
        return MineBackupApi.getInstance().listCurrentBranches(
                BranchCatalogRequest.preview(CALLER, entry.tip().orElseThrow()));
    }

    static OperationHandle<BranchCheckoutResult> confirm(BranchSelection selection) {
        return MineBackupApi.getInstance().checkoutCurrentBranch(
                BranchCheckoutRequest.create(CALLER, selection));
    }
}
```

Check `failure()` before reading entries. Show the preview's branch, target version and whether preparation is required. Empty or multi-tip branches have no selectable tip. Blocked previews have no selection. An already-current preview can be dismissed immediately. For a real switch, invoke `confirm` only after the player confirms in the caller's UI. Keep the exact selection received from the preview. Callbacks can run on a worker thread: dispatch UI actions to the game thread.

Persist `selection.tip().branch().domainId()` and `handle.id()` outside the world before it closes if the caller needs to observe the operation after JVM restart. `RESTART_HANDOFF_ACCEPTED` means the Sidecar owns the next step. Query `observeOperation(domainId, operationId)` for the actual disk result, branch tip, reopen status and successor handshake (`handoffConfirmed`). `SWITCHED_REJOIN_FAILED` records a successful branch change followed by a failed or unconfirmed return. `UNCONFIRMED` requires observing the same operation. A stale preview requires renewed user selection and confirmation. Branch checkout uses FolderRewind's independent safety snapshots to protect unbacked changes.

### Cloud tasks and branch-scoped backup catalogs

`listBackupView(callerId, Optional.empty())` selects the active branch on a capable host. Pass a `BranchRef` from `listCurrentBranches` to inspect another branch. Check `failure()` first. The result includes its scope, active and viewed branch identities, divergence, revision and entries. Each entry identifies the backend domain, source and backup, with local presence and readiness reported separately. Earlier hosts return a flat or source-wide view. An explicit branch requires branch catalog support.

Pass an entry's `reference()` to `uploadBackup(callerId, reference)`. Call `pullCloudHistory(callerId)` to merge the bound project's remote history metadata. A cloud handle exposes `accepted()`, `completion()` and its operation ID. Capture `linkedDomainId()` when submitting so that `observeOperation(domain, operationId)` can read the original receipt. Terminal cloud snapshots carry `cloudResult()`. First-generation upload results distinguish archive publication, auxiliary metadata and history index publication. Pull results use backend-native units, with optional counters for duplicates and unmatched entries. Dispatch game callbacks on the game thread.

Probe `LIST_BRANCH_BACKUPS`, `CLOUD_UPLOAD` and `CLOUD_HISTORY_PULL` separately. Existing catalog methods retain their original source-wide semantics and earlier API implementations return unsupported for the new methods.
