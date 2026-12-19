# API v2 bound restore extension

This extension accompanies Time Machine 1.5.0 and is implemented in the nine synchronized MineBackup-Mod 4.0.2 targets. Detect the methods on the installed API. The original 4.0.1 JAR lacks this extension.

1. Read the current branch with `listBackupView(caller, Optional.empty())`. After confirmation, check the original reference, branch, revision, local availability and readiness again.
2. Pass the exact `BackupReference` and a request with the same backup ID to `prepareRestore`. An empty result means unavailable or stale. Preparation allocates a UUID without acquiring the world operation gate.
3. Persist the domain, target, backup and `PreparedRestore.id()` outside the world before calling `submit()` once. Closing an unused preparation abandons it. Closing after submission has no cancellation effect. The coordinator checks the original binding on entry and at countdown expiry. Submission may be rejected. Cancel a waiting operation with its UUID and observe the original completion.
4. After an uncertain outcome or handoff, call `observeOperation(domain, id)`. Check identity, kind, final state, actual `Snapshot.restoredBackup()`, disk state and recovery flag. `linkedTargetRef()` and `linkedDomainId()` expose the current verified source for re-entry checks. For dedicated arrival also verify successor handoff. A script launch alone does not prove a restore. An observation timeout must never trigger a second write.

Earlier constructors leave the new receipt field empty. Existing request types and the wire protocol remain unchanged.
