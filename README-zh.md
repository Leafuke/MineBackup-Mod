![Forge](https://img.shields.io/badge/Forge-blue?logo=minecraft)
![Fabric](https://img.shields.io/badge/Fabric-blue?logo=minecraft)
![NeoForge](https://img.shields.io/badge/NeoForge-blue?logo=minecraft)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![English README](https://img.shields.io/badge/README-English-blue)](README.md)

---

# MineBackup-Mod

MineBackup-Mod 让你在 Minecraft 聊天框里备份当前世界、查找还原点，也可以为每个世界设置定时备份或提醒。模组会在备份前保存世界。备份文件由房主或服务器上的 FolderRewind 或 MineBackup 管理。

[下载模组](https://github.com/Leafuke/MineBackup-Mod/releases) · [维护版本](#维护版本) · [指令参考](#指令参考) · [模组使用教程](https://folderrewind.top/docs/guides/minecraft/minebackup-mod)

## 安装并备份第一个世界

1. **在托管世界的 Windows 电脑上打开 FolderRewind。** 进入「设置 → 预设」，展开「入门预设」，点击「Minecraft 入门预设」中的「一键安装」。预设会启用 MineRewind 插件（模组 4.1 需要 1.11.0+）。如果缺少用于连接游戏的 KnotLink 服务，按提示打开并完成安装器即可。[下载 FolderRewind](https://folderrewind.top/download/)
2. 回到 FolderRewind 首页，选择「新建备份项目 → Minecraft」，勾选正在玩的 Java 世界。核对存档路径，选一个存档目录以外的位置保存备份，再创建项目。要在游戏里挑选历史还原点，备份方式请选择「版本备份」。[查找世界与创建项目](https://folderrewind.top/docs/guides/minecraft/quick-start)
3. 按下表选好 Minecraft 版本和加载器，下载对应的模组 JAR。单机或 LAN 房主把它放进游戏实例的 `mods` 目录，专用服使用服务端的 `mods` 目录。Fabric 同时安装对应游戏版本的 **Fabric API**。[下载 MineBackup-Mod](https://github.com/Leafuke/MineBackup-Mod/releases)
4. 保持备份软件运行。打开世界，输入 `/mb status` 查看项目，再输入 `/mb backup 准备打末影龙`。未固定项目时会自动使用唯一匹配的在线项目；多个项目匹配时，按聊天提示选择。看到备份成功后，输入 `/mb list backups`，就能按日期和备注找到这次备份。

**Windows 版本搭配。** FolderRewind 1.11.4 改用新的共享目录，MineBackup-Mod 从 4.0.2 起支持该目录，4.1.0 保留了这项支持。找不到新目录中的 FolderRewind 时，模组仍可联动一代 MineBackup。请在升级前完成未决还原，过渡期每个世界使用一套备份软件。

**使用第一代 MineBackup（1.17.0+）的玩家**可以从首次设置向导选择存档和备份位置，并按提示安装 KnotLink 服务。完成向导后，从第 3 步安装游戏模组。Spigot 或 Paper 服主请使用 MineBackupPlugin。[下载 MineBackup](https://github.com/Leafuke/MineBackup/releases) · [Spigot/Paper 安装指南](https://folderrewind.top/docs/guides/minecraft/minebackup-plugin)

<a href="https://apps.microsoft.com/detail/9nwsdgxdqws4?referrer=appbadge&mode=direct">
	<img alt="从 Microsoft Store 获取 FolderRewind" src="https://get.microsoft.com/images/en-us%20dark.svg" width="200"/>
</a>

## 维护版本

| 加载器 | Minecraft | Mapping | Java |
| --- | --- | --- | ---: |
| Fabric | 1.21–1.21.1 | Yarn | 21 |
| Fabric | 1.21.2–1.21.4 | Yarn | 21 |
| Fabric | 1.21.5–1.21.8 | Yarn | 21 |
| Fabric | 1.21.11 | Mojang | 21 |
| Fabric | 26.1–26.1.2 | Mojang，无混淆 | 25 |
| Fabric | 26.2 | Mojang，无混淆 | 25 |
| Fabric | 26.3 | Mojang，无混淆 | 25 |
| Fabric | 26.4.x | Mojang，无混淆 | 25 |
| NeoForge | 1.21–1.21.1 | Parchment | 21 |
| NeoForge | 1.21.2–1.21.4 | Mojang | 21 |
| NeoForge | 1.21.5–1.21.8 | Mojang | 21 |
| NeoForge | 26.1–26.1.2 | Mojang，无混淆 | 25 |
| Forge | 1.20–1.20.1 | Mojang | 17 |

**从 4.0.x 升级到 4.1.0**

完成未决还原和重进，关闭游戏或服务器，移走旧的 MineBackup JAR，保留配置。按加载器与上表区间安装一个文件。例如 Fabric 1.21.4 对应 `minebackup-fabric-1.21.2-1.21.4-4.1.0.jar`。Forge 1.20.2–1.20.4 已停止维护，旧版即使提示有更新也请勿安装 4.1.0。

桌面端支持云端还原且已启用自动下载时，可通过 `/mb list backups` 或 `/mb restore` 补全选择可下载的备份。下载和校验在世界在线时完成，失败时请先检查桌面端的提示。

Fabric 1.21.9–1.21.10 已归档，仓库保留 3.3.2 源码。[维护版本的发布工作流](.github/workflows/release-maintained-builds.yml)

## 指令参考

在游戏里输入 `/mb help` 可以查看自己有权使用的指令。分支切换需要支持该功能的 FolderRewind 项目，云操作需要先在备份软件中配置云存储。[项目选择、权限与云备份](https://folderrewind.top/docs/guides/minecraft/minebackup-mod)

| 指令 | 用途 |
| --- | --- |
| `/mb` | 显示当前可用的指令。 |
| `/mb help [指令]` | 查看用法和示例。 |
| `/mbconfig` | 打开客户端的 MineBackup 设置。 |
| `/mb status` | 查看游戏连接的备份软件及匹配当前世界的项目。 |
| `/mb backup [备注]` | 备份当前世界，可附上备注。 |
| `/mb list backups [current [页码]]` | 按页浏览当前世界的备份。 |
| `/mb restore [备份]` | 还原指定备份，省略参数时还原最新备份。 |
| `/mb confirm` | 跳过剩余倒计时，立即提交还原。 |
| `/mb stop` | 取消仍在倒计时的还原。 |
| `/mb save` | 把玩家和世界数据保存到磁盘。 |
| `/mb auto start <分钟> [backup\|remind]` | 定时备份或发送提醒，默认执行备份。 |
| `/mb auto status` | 查看当前世界的计划和下次触发时间。 |
| `/mb auto stop` | 停止当前世界的计划。 |
| `/mb status select <候选键>` | 为本次世界会话选择项目。 |
| `/mb status fix <候选键>` | 固定项目，下次打开该世界时继续使用。 |
| `/mb status ask` | 解除固定，下次遇到多个匹配项目时再选。 |
| `/mb list configs` | 列出备份软件中的项目。 |
| `/mb list folders <config_id>` | 列出指定项目的备份来源。 |
| `/mb list backups <config_id> <folder>` | 查看指定来源的备份。 |
| `/mb target backup <config_id> <folder> [备注]` | 备份指定来源。 |
| `/mb target restore <config_id> <folder> <备份>` | 在单机或 LAN 世界还原指定来源。专用服用 `/mb restore` 还原当前世界。 |
| `/mb checkout [分支]` | 列出分支，或预览切换到指定分支。 |
| `/mb cloud upload [备份]` | 选择要上传的备份，或直接上传指定版本。 |
| `/mb cloud sync-history` | 将项目的云端历史记录合入本地。 |
| `/mb cloud status <后端域> <任务编号>` | 玩家可直接点击聊天里的「查询任务」，控制台可执行回显的完整命令。 |

## 教程与开发

- 需要手动安装联动组件时，可以从发布页下载。[MineRewind 插件](https://github.com/Leafuke/FolderRewind-Plugin-Minecraft/releases) · [KnotLink 服务](https://github.com/KnotLink-Protocol/KnotLinkService/releases)
- [从聊天列表还原世界](https://folderrewind.top/docs/guides/minecraft/minebackup-mod#restore-world) · [配置专用服重启脚本](https://folderrewind.top/docs/guides/minecraft/minebackup-mod#server-restore) · [排查连接与还原问题](https://folderrewind.top/docs/guides/minecraft/troubleshooting)
- [Minecraft 专题总览](https://folderrewind.top/docs/guides/minecraft/overview) · [Death Rewind 死亡回溯](https://folderrewind.top/docs/guides/minecraft/death-rewind) · [Just Enough Accidents 险兆备份](https://folderrewind.top/docs/guides/minecraft/just-enough-accidents)
- 构建时，在目标子目录使用表中对应的 JDK 运行 `.\gradlew.bat build`（Windows）或 `./gradlew build`。附属模组通过 API v2 调用备份和还原。[API v2 参考](Fabric/Fabric-26.1/docs/API-v2.md)
- [共享源码结构、构建和验收](docs/MAINTENANCE.md)

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
