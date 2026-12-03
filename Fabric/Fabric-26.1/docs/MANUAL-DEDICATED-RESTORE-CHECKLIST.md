# Disposable dedicated-server restore checklist

## MineBackup-Mod 4.0.0

Run with a disposable dedicated server, world, v3 backend, and start script. Record the backend domain, operation ID and handoff ID. Fill in the result for the matching loader and Minecraft version. [Maintained build matrix](MANUAL-MATRIX-zh.md)

- [ ] Try no script, multiple scripts, an unwritable handoff directory, and a Sidecar that never becomes ready. Check that preflight or preparation fails while the server remains online.
- [ ] Exercise a restore countdown with `/mb confirm` and `/mb stop`. Verify player feedback and collect the original operation ID from the backend.
- [ ] Confirm the readiness and commit records match the active handoff. Check that players are disconnected only after save and readiness.
- [ ] Verify that the release acknowledgement follows parent JVM exit and three stable probes. Interrupt the relay or backend, and confirm the same operation is observed without submitting another restore.
- [ ] Exercise a successful restore and a confirmed rollback. Verify that the Sidecar needs an eligible reopen permit and that expiry or a blocked outcome keeps the server offline.
- [ ] Run a script that starts slowly, a script that fails to launch, and a normal restart. Compare script-creation status and the new server's actual availability. Check that the recorded launch is executed at most once.
- [ ] Repeat with a capable FolderRewind branch switch. Confirm that the Sidecar verifies the selected branch and update IDs and that the new session acknowledges the handoff.
- [ ] Restart manually after the backend confirms the original operation and file state. Verify that startup preserves retained results without replaying the script.

## 3.x historical acceptance

The checked entries below record testing of the earlier protocol. See [current Sidecar setup](DEDICATED-RESTORE.md) for 4.0.0.

- [x] With no script candidate, `/mb restore` is rejected and the server stays online.
- [x] With multiple candidates, restore is rejected until one explicit path is configured.
- [x] If the sidecar cannot become ready, no player is kicked and the server stays online.
- [x] Countdown, `/mb confirm`, and `/mb stop` behave as on an integrated server.
- [x] Default feedback reaches all connected dedicated-server players.
- [x] Every player disconnect is initiated before the server halt begins.
- [x] `WORLD_SAVE_AND_EXIT_COMPLETE` is sent only after three stable release probes.
- [x] The script starts only after explicit success, failure, or cancellation.
- [x] Successful restore boots the selected world.
- [x] Explicit failure boots the original world or FolderRewind rollback.
- [x] A slow Minecraft startup still satisfies old-protocol rejoin because script creation is acknowledged.
- [x] Killing the sidecar or KnotLink yields `UNCERTAIN` and does not start Minecraft.
- [x] A broken script records `RESTART_FAILED` and is not retried.
- [x] Restarting manually does not replay a retained session or script.
- [x] JEA accident backup shows only JEA feedback under `CALLER_MANAGED`.
- [x] Single-player restore, LAN reopen/rejoin, hot-backup freeze timeout, and `/mb auto` still work.
