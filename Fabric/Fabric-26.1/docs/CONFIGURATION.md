# MineBackup-Mod configuration and permissions

This reference covers the thirteen maintained MineBackup-Mod 4.1.0 builds. Configure
backup sources, credentials, and cloud providers in the desktop application.

## In-game settings

In a world, type `/mbconfig` in chat or assign the unbound **Open MineBackup settings** key in Controls.

| Client loader | Settings entry in the menus |
| --- | --- |
| Fabric | MineBackup's entry in Mod Menu when installed, or **Options → MineBackup Settings** without it. |
| NeoForge and Forge | The MineBackup configuration entry in the loader's mod list. |

Select General, Restore, LAN or Advanced directly. General includes Link status and Current world automation. Hover over a control for its scope and timing. **Defaults** resets the current category in the draft. **Save** applies all edited global categories. **Current world automation** has its own Save and Cancel buttons. Returning from that page preserves the global draft. Use a local world to edit its plan. On another player's LAN or a remote server, your client preferences are editable. Server administrators can use the existing server commands there.

If the global file was unreadable, restore file access and select **Refresh settings**. On a conflict, review the current and edited values before saving. A normal refresh uses the loaded snapshot. Update checks run on the next client launch. A restore captures its countdown at admission. LAN reopening and reconnect attempts capture their timing when each session starts. Turning client reconnect off stops further attempts. A time limit that expires before the first attempt displays a warning.

## Backup project for this world

Open **General → Link status**. The page reads the server’s projects in singleplayer, LAN and dedicated multiplayer. The server requires browse access to view the projects, and both browse and target-restore access to change the selection. For clients without the settings page, use the commands below. Selecting in settings applies to subsequent requests.

| Command | Effect |
| --- | --- |
| `/mb status select <choice>` | Use the verified project for this session. An existing pin applies again next session. |
| `/mb status fix <choice>` | Use the project automatically across restarts, including scheduled and addon backups. |
| `/mb status ask` | Clear the fixed choice and ask when several projects match. |

The default asks on the first manual backup of a world session if multiple projects match. Choose in chat within two minutes to continue with the original comment. That choice uses backup, browse, and target-restore access. Players who only have backup permission can retry once an administrator selects. Background requests that require selection end immediately. The normal schedule continues. Existing world preferences appear as last used. The current session belongs to the server, including when individual players reconnect.

## Files and loading

- Global settings: `config/minebackup.properties`.
- World automation: `config/minebackup/worlds/<SHA-256>.properties`.
- Dedicated restore state and helper files: `config/minebackup/restart/v3/`.

The client loads global settings at startup. Global settings and the current world's automation file are loaded when the
Minecraft server starts. In singleplayer, opening a world starts its integrated
server. Restart the server or reopen the world after editing a global file.
`/mb auto start` and `/mb auto stop` write and apply the world file immediately.

MineBackup rewrites known global settings into canonical form. Do not store
unrelated custom keys in `minebackup.properties`.

## Global settings

| Key | Default | Accepted value | Applies to | Purpose |
|---|---:|---|---|---|
| `automation.joinStatusNotification.mode` | `ALWAYS` | `ALWAYS`, `ENABLED_ONLY`, `NEVER` | hosted singleplayer, LAN, dedicated server | Control only the automation status message sent on player join. |
| `restore.countdownSeconds` | `10` | integer `0..300` | all environments | Delay before a current-world restore is submitted; `0` disables the countdown. |
| `lan.hostReopen.enabled` | `true` | `true` or `false` | LAN host | Reopen LAN after an integrated-server restore. |
| `lan.hostReopen.retryCount` | `6` | integer `1..30` | LAN host | Number of attempts to reopen the original LAN port. |
| `lan.hostReopen.retryIntervalTicks` | `40` | integer `10..200` | LAN host | Delay between reopen attempts, in server ticks. |
| `lan.hostReopen.allowRandomPortFallback` | `true` | `true` or `false` | LAN host | Try an available random port if the original port cannot be reopened. |
| `lan.clientReconnect.enabled` | `true` | `true` or `false` | LAN guest client | Automatically reconnect after the host restores and reopens LAN. |
| `lan.clientReconnect.initialDelayTicks` | `200` | integer `40..600` | LAN guest client | Delay before the first reconnect attempt. |
| `lan.clientReconnect.retryIntervalTicks` | `100` | integer `20..200` | LAN guest client | Delay between reconnect attempts. |
| `lan.clientReconnect.maxDurationTicks` | `1800` | integer `200..7200` | LAN guest client | Maximum reconnect attempt window. |
| `updateCheck.enabled` | `true` | `true` or `false` | client | Check for a newer MineBackup-Mod release on client startup. |
| `dedicatedRestore.mode` | `SIDECAR` | `SIDECAR` or `DISABLED` | dedicated server | Enable safe restore handoff to the bundled restart sidecar. |
| `dedicatedRestore.restartScript` | empty | path string | dedicated server | Explicit restart script. Empty uses automatic discovery in the server working directory. |
| `dedicatedRestore.sidecarStartTimeoutSeconds` | `5` | integer `1..60` | dedicated server | Time allowed for the Sidecar to verify the active handoff before shutdown. |
| `dedicatedRestore.worldReleaseTimeoutSeconds` | `8` | integer `1..120` | dedicated server | Time allowed for world files to become releasable. |
| `dedicatedRestore.operationTimeoutSeconds` | `3600` | integer `30..86400` | dedicated server | Maximum time for the handed-off restore operation. |

Out-of-range integers are clamped to the documented range. Missing, blank, or
malformed values use their defaults. See [Dedicated Restore](DEDICATED-RESTORE.md)
for restart script and process-manager requirements.

## Join-status notifications

```properties
automation.joinStatusNotification.mode=ALWAYS
```

| Value | Automation off | Automatic backup | Backup reminders |
|---|---|---|---|
| `ALWAYS` (default) | show | show | show |
| `ENABLED_ONLY` | hide | show | show |
| `NEVER` | hide | hide | hide |

Values ignore case and surrounding whitespace. Missing, blank, or invalid values
use `ALWAYS`; saving writes the canonical uppercase value. Existing configurations
gain this key automatically, and legacy schedule migration preserves it.

This is an instance-wide server setting, including the integrated server for
singleplayer/LAN. Reopen the world or restart the dedicated server after editing.
There is no per-world or per-player override. Scheduled reminders, backup results,
failures, and restore safety messages are unaffected.

Every player may receive the status text when the chosen mode allows it. Only
players with `AUTOMATION` permission see enable/disable/reconfigure actions; these
use the same permission check as `/mb auto`. Backup permission alone is insufficient.
Reminder mode explicitly says that no automatic backups will be created.

## World automation

Configure the hosted world with:

```text
/mb auto start <minutes>
/mb auto start <minutes> backup
/mb auto start <minutes> remind
/mb auto status
/mb auto stop
```

The first form selects `BACKUP`. The interval is a whole number of minutes from
`1` through `525600`. `BACKUP` submits a current-world hot backup. `REMIND`
sends all online players a chat reminder without contacting KnotLink; players
with backup permission also receive a clickable **Back up now** action. With no
players online, the reminder is logged only.

Each world file is managed by MineBackup and contains:

| Key | Value | Editing guidance |
|---|---|---|
| `world.identity` | normalized relative or absolute world path | Generated identity; do not edit. |
| `world.displayName` | world name | Diagnostic label only; it does not identify the world. |
| `automation.mode` | `OFF`, `BACKUP`, or `REMIND` | Prefer `/mb auto` commands. |
| `automation.intervalMinutes` | integer `1..525600` | Present only for `BACKUP` and `REMIND`. |

Worlds below the game directory use a normalized relative path, so moving the
whole instance preserves the plan. External worlds use a real absolute path.
Renaming or moving only the world creates a new identity whose automation is
off; the old file is retained. Invalid or mismatched files are disabled.

Only the current world's plan is scheduled. Server startup starts a fresh
interval; an absolute next-run time is never persisted. A successful
current-world backup, including a `NO_CHANGES` result, restarts the interval
from its completion time. Failed, cancelled, busy, or rejected backups do not.

Reminder mode is intended for worlds where an automatic backup might coincide
with an unload-sensitive redstone machine. MineBackup cannot determine a safe
machine state, and restoring a world necessarily unloads it. Reminder mode does
not make such machines restore-safe; it lets a player choose a suitable moment.

## Permissions

Fabric 1.21.11, Fabric 26.x, and NeoForge 26.1–26.1.2 use native Minecraft permission
atoms. The integrated-server world owner has access automatically. Other callers
use `minebackup:command/admin`, the corresponding capability, or vanilla moderator
permission (OP level 2). The dedicated server console has moderator access.

The Fabric and NeoForge builds for 1.21–1.21.8 and the Forge build for 1.20–1.20.1 authorize the integrated-server
world owner and use OP level 2 for dedicated server commands. The permission atoms
below apply to the builds using native nodes.

| Permission atom | Commands |
|---|---|
| `minebackup:command/backup` | `/mb save`, `/mb backup` |
| `minebackup:command/restore` | `/mb checkout <branch>`, `/mb restore`, `/mb confirm`, `/mb stop` |
| `minebackup:command/browse` | `/mb status`, `/mb checkout`, `/mb list configs`, `/mb list folders`, `/mb list backups` |
| `minebackup:command/target_backup` | `/mb target backup` |
| `minebackup:command/target_restore` | `/mb target restore` and, with browse access, changing the selected project |
| `minebackup:command/automation` | `/mb auto start`, `/mb auto stop`, `/mb auto status` |
| `minebackup:command/cloud_upload` | `/mb cloud upload` and upload receipts |
| `minebackup:command/cloud_history_pull` | `/mb cloud sync-history` and history-pull receipts |
| `minebackup:command/admin` | all MineBackup commands |

Help, command discovery, and completion are filtered by capability. Backup list
entries show a restore action only to callers with current-world restore
permission. MineBackup does not include a player-role or ACL editor; permission
management remains the server's responsibility.

## Upgrade behavior

The old `auto.currentWorld.intervalMinutes` global key is migrated once, after a
world is successfully opened. If that world has no plan, it becomes a `BACKUP`
plan; an existing world plan wins. The key is removed only after the world file
is written successfully. Older target-based keys such as `auto.configId` and
`auto.folder` remain disabled and produce a migration notice.

If `config/minebackup.properties` does not exist but the former
`config/minebackup-auto.properties` does, the former file is moved to the new
name before loading.

## Manual acceptance checklist

- Exercise all three join notification preferences with automation off, automatic backups, and reminders.
- Confirm unauthorized players receive status text without management actions, including players granted backup permission alone.
- Leave or reconnect within the one-second welcome delay, and switch worlds; no message should reach a stale session.
- With `NEVER`, confirm scheduled reminders, backup failures and restore safety messages still work.
- Confirm the singleplayer owner can use commands without OP.
- Confirm a LAN owner, LAN OP, and LAN ordinary player receive the expected capabilities.
- Confirm dedicated-server console, OP2, and non-OP behavior.
- Start automation in world A, open world B and verify it remains off, then reopen A and verify its plan returns.
- Exercise both `BACKUP` and `REMIND`, including reminders with no players online.
- Complete a manual backup and verify `/mb auto status` shows a newly calculated next run.

See the [maintained build matrix](MANUAL-MATRIX-zh.md) for per-loader results and the [branch-switch checklist](BRANCH-CHECKOUT-zh.md) for checkout and cloud verification.
