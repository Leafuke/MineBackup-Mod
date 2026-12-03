# Dedicated-server restore and branch-switch operations

MineBackup-Mod 4.0.0 coordinates `/mb restore` for the current world and branch switches on capable FolderRewind projects. The bundled Sidecar owns the restart after the server stops. Dedicated servers use the current-world command and its release gate.

## Configuration

The settings are in `config/minebackup.properties`. On first load, MineBackup moves the former `config/minebackup-auto.properties` file into place when the current file is missing.

```properties
dedicatedRestore.mode=SIDECAR
dedicatedRestore.restartScript=
dedicatedRestore.sidecarStartTimeoutSeconds=5
dedicatedRestore.worldReleaseTimeoutSeconds=8
dedicatedRestore.operationTimeoutSeconds=3600
```

Use `mode=DISABLED` to disable this workflow during preflight. An explicit path may be absolute or relative to the server's working directory, and must point to a regular file. With the path blank, exactly one script in that directory must match:

- Windows uses `start.bat`, `start.cmd`, `run.bat`, or `run.cmd`.
- Linux and macOS use `start.sh` or `run.sh`.

The Sidecar runs Windows batch files through `cmd.exe /c` and Unix shell scripts through `/bin/sh`. It runs other explicitly configured files directly, so they must be executable. A missing or ambiguous script prevents commit. Disable the immediate auto-restart function of a hosting panel or wrapper before using Sidecar to restart the JVM.

## Handoff and reopening

1. MineBackup verifies the active world and the configured Sidecar environment, then submits the operation to the bound v3 backend. On the matching save-and-exit step, the mod saves players and worlds before preparing the handoff.
2. A background worker writes the handoff record and starts the standalone Sidecar. The child reads the same operation, verifies its release step and writes a matching ready marker. The parent commits the handoff. After successful preparation, the game thread disconnects players and halts the server.
3. After the parent JVM exits, the committed Sidecar requires three consecutive world-release probes before acknowledging release to the original operation. If the backend instance changes, it verifies the original domain and observes the existing operation through its successor.
4. A definite disk result and an eligible reopen step allow the Sidecar to claim an expiring permit. It rechecks world release, creates the launch record under its lock, then starts the configured script once and acknowledges script creation or failure. Successful restoration, confirmed rollback or other safe terminal outcomes still require this reopen permission.
5. The new server establishes its own world session and can acknowledge the pending handoff during binding. Players reconnect after the server is ready.

An in-process `RESTART_HANDOFF_ACCEPTED` means the Sidecar has ownership. `RESTART_STARTED` reports that the script process was created. Verify actual Minecraft startup from the new server's logs and the backend operation. [API v2](API-v2.md) · [Manual acceptance checklist](MANUAL-DEDICATED-RESTORE-CHECKLIST.md)

## Files and recovery

Current handoff records live outside the world in `config/minebackup/restart/v3/<handoff-id>/`.

| File | Meaning |
| --- | --- |
| `handoff.json` | Original world, backend operation and launch arguments. |
| `ready.json` and `committed.json` | Child readiness and parent commit for this handoff. |
| `sidecar.lock` and `launch.json` | Exclusive ownership and one allowed script launch. |
| `result.json` | The Sidecar's `scriptStarted`, `failed`, or `unconfirmed` outcome. |
| `bound.json` | The successor world binding has acknowledged the handoff. |

The mod exposes the retained result through `runtimeStatus()`. Keep the files available for diagnostics and let the owning process finalize live records. A startup may also display a retained 3.x result.

If the state is `UNCERTAIN`, keep the server offline. Verify the original backend transaction and world consistency before reopening, especially if the backend is still doing recovery. For `RESTART_FAILED`, repair the script and start manually after confirming that the world is safe to open.

The standalone Sidecar uses the physical mod JAR and the game's Gson dependency. The server's Java installation and the Sidecar working directory must be available when the server stops.
