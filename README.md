![Forge](https://img.shields.io/badge/Forge-blue?logo=minecraft)
![Fabric](https://img.shields.io/badge/Fabric-blue?logo=minecraft)
![NeoForge](https://img.shields.io/badge/NeoForge-blue?logo=minecraft)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![中文说明](https://img.shields.io/badge/README-中文-blue)](README-zh.md)

---

# MineBackup-Mod

Back up the world you're playing in, find a restore point in chat, or schedule a backup or reminder for each world. MineBackup-Mod saves the world before a backup. FolderRewind or MineBackup manages the backup files on the computer hosting the world.

[Download the mod](https://github.com/Leafuke/MineBackup-Mod/releases) · [Supported versions](#supported-minecraft-versions) · [Commands](#commands) · [Mod guide](https://folderrewind.top/en/docs/guides/minecraft/minebackup-mod)

## Install and make your first backup

1. **Open FolderRewind on the Windows computer that hosts the world.** In **Settings → Presets**, expand **Starter presets** and click **Install preset** under **Minecraft starter preset**. The preset enables the MineRewind plugin. MineBackup-Mod 4.1 requires MineRewind 1.11.0 or later when used with FolderRewind. If the local KnotLink service is missing, follow the prompts to open and finish its installer. This service connects the game to FolderRewind. [Download FolderRewind](https://folderrewind.top/en/download/)
2. From Home, choose **New backup project → Minecraft** and select the Java world you play in. Check the save path, choose a backup destination outside the world folder, and create the project. Choose **Version history** as the backup method to keep individual restore points. [Find your world and create a project](https://folderrewind.top/en/docs/guides/minecraft/quick-start)
3. Choose the mod JAR for your Minecraft version and loader from the table below. Put it in the `mods` directory of the instance hosting the world. For singleplayer or LAN, use the host's game instance. On a dedicated server, use the server instance. Fabric also requires **Fabric API** for that Minecraft version. [Download MineBackup-Mod](https://github.com/Leafuke/MineBackup-Mod/releases)
4. Leave your backup application running. Enter the world and run `/mb status` to check the project, then `/mb backup Before the Ender Dragon fight`. With no pin, the mod uses the only matching online project, or asks you to choose if several match. After the success message, use `/mb list backups` to find the entry by date and comment.

**Windows compatibility.** FolderRewind 1.11.4 uses a new shared folder. MineBackup-Mod 4.0.2 introduced support for that location, and 4.1.0 keeps it. The mod can still find the original MineBackup when the new FolderRewind endpoint is absent. Finish any pending restore before upgrading and use one backup application per world during the transition.

**Using the original MineBackup application (1.17.0+)?** Its first-run wizard lets you select your saves, choose a backup destination, and install KnotLink. After the wizard, continue at step 3 to install the game mod. Spigot and Paper servers use MineBackupPlugin. [Download MineBackup](https://github.com/Leafuke/MineBackup/releases) · [Spigot/Paper installation guide](https://folderrewind.top/en/docs/guides/minecraft/minebackup-plugin)

<a href="https://apps.microsoft.com/detail/9nwsdgxdqws4?referrer=appbadge&mode=direct">
	<img alt="Get FolderRewind from the Microsoft Store" src="https://get.microsoft.com/images/en-us%20dark.svg" width="200"/>
</a>

## Supported Minecraft versions

| Loader | Minecraft | Mappings | Java |
| --- | --- | --- | ---: |
| Fabric | 1.21–1.21.1 | Yarn | 21 |
| Fabric | 1.21.2–1.21.4 | Yarn | 21 |
| Fabric | 1.21.5–1.21.8 | Yarn | 21 |
| Fabric | 1.21.11 | Mojang | 21 |
| Fabric | 26.1–26.1.2 | Mojang, unobfuscated | 25 |
| Fabric | 26.2 | Mojang, unobfuscated | 25 |
| Fabric | 26.3 | Mojang, unobfuscated | 25 |
| Fabric | 26.4.x | Mojang, unobfuscated | 25 |
| NeoForge | 1.21–1.21.1 | Parchment | 21 |
| NeoForge | 1.21.2–1.21.4 | Mojang | 21 |
| NeoForge | 1.21.5–1.21.8 | Mojang | 21 |
| NeoForge | 26.1–26.1.2 | Mojang, unobfuscated | 25 |
| Forge | 1.20–1.20.1 | Mojang | 17 |

**Upgrading from 4.0.x to 4.1.0**

Finish any pending restore and rejoin. Stop the game or server, remove the old MineBackup JAR and keep your settings. Install one file matching your loader and version range. For example, Fabric 1.21.4 uses `minebackup-fabric-1.21.2-1.21.4-4.1.0.jar`. Forge 1.20.2–1.20.4 is no longer maintained. Skip the update on those versions even if an older build offers it.

When your desktop backend supports cloud restore and automatic downloads are enabled, choose an eligible backup in `/mb list backups` or `/mb restore` completion. Download and verification happen while the world stays online. Check the desktop app if preparation fails.

Fabric 1.21.9–1.21.10 is archived. The repository retains its 3.3.2 source. [Release workflow for maintained builds](.github/workflows/release-maintained-builds.yml)

## Commands

Run `/mb help` in game to see the commands available to you. Branch switching requires a compatible FolderRewind project. Configure cloud storage in the backup application before using the cloud commands. [Projects, permissions, and cloud backups](https://folderrewind.top/en/docs/guides/minecraft/minebackup-mod)

| Command | Use |
| --- | --- |
| `/mb` | Show the commands you can use. |
| `/mb help [command]` | Show usage and examples. |
| `/mbconfig` | Open MineBackup settings on a modded client. |
| `/mb status` | Check the connection and see which projects include this world. |
| `/mb backup [comment]` | Back up the current world with an optional comment. |
| `/mb list backups [current [page]]` | Browse backups of the current world by page. |
| `/mb restore [backup]` | Restore the selected backup, or the latest backup if omitted. Fabric 26.1 can download files for a selected cloud version when the desktop backend supports it. |
| `/mb confirm` | Submit the pending restore immediately. |
| `/mb stop` | Cancel a restore during its countdown. |
| `/mb save` | Save player and world data to disk. |
| `/mb auto start <minutes> [backup\|remind]` | Schedule backups (the default) or send reminders. |
| `/mb auto status` | Show this world's schedule and its next run. |
| `/mb auto stop` | Stop this world's schedule. |
| `/mb status select <choice>` | Select a project for this world session. |
| `/mb status fix <choice>` | Pin a project for future sessions in this world. |
| `/mb status ask` | Unpin the project and ask again when several match. |
| `/mb list configs` | List the projects in the connected backup application. |
| `/mb list folders <config_id>` | List the sources in a project. |
| `/mb list backups <config_id> <folder>` | List backups for a particular source. |
| `/mb target backup <config_id> <folder> [comment]` | Back up a particular source. |
| `/mb target restore <config_id> <folder> <backup>` | Restore a particular source in singleplayer or LAN. Dedicated servers use `/mb restore` for the current world. |
| `/mb checkout [branch]` | List branches or preview a switch to the named branch. |
| `/mb cloud upload [backup]` | Choose a backup to upload or submit the specified version. |
| `/mb cloud sync-history` | Import the project's cloud history into local history. |
| `/mb cloud status <domain> <operation>` | Click **Check task** in chat, or run the full command printed in the server console. |

## Guides and development

- For a manual component install, use the release packages. [MineRewind plugin](https://github.com/Leafuke/FolderRewind-Plugin-Minecraft/releases) · [KnotLink service](https://github.com/KnotLink-Protocol/KnotLinkService/releases)
- [Restore a world from chat](https://folderrewind.top/en/docs/guides/minecraft/minebackup-mod#restore-world) · [Configure a dedicated server's restart script](https://folderrewind.top/en/docs/guides/minecraft/minebackup-mod#server-restore) · [Troubleshoot connection and restore problems](https://folderrewind.top/en/docs/guides/minecraft/troubleshooting)
- [Minecraft guides](https://folderrewind.top/en/docs/guides/minecraft/overview) · [Death Rewind](https://folderrewind.top/en/docs/guides/minecraft/death-rewind) · [Just Enough Accidents](https://folderrewind.top/en/docs/guides/minecraft/just-enough-accidents)
- To build, open the target project's directory and run `.\gradlew.bat build` on Windows or `./gradlew build` on Linux or macOS with the JDK listed above. Addons can request backups and restores through API v2. [API v2 reference](Fabric/Fabric-26.1/docs/API-v2.md)
- [Shared source layout, build and verification](docs/MAINTENANCE.md)

## License

This project uses the [MIT License](LICENSE).
