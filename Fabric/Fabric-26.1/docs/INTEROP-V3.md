# Fabric 26.1 联动候选 / Fabric 26.1 interoperability candidate

本目标使用 Minecraft 联动 v3。每次打开世界后，首次执行 `/mb backup [备注]` 会重新匹配。唯一项目直接开始；多个项目时，聊天列出软件、项目、来源范围。房主或有项目选择权限的发起人点击后，原备注一并提交。选择在当前服务端世界会话内共享。`/mbconfig → 常规 → 联动状态` 可指定长期固定的项目，或恢复每次询问。上次使用会作为参考显示。固定项目不可用时会提示原选择。没有匹配的世界时，可使用已选后端的目录查询和显式目标命令。

在备份软件中确认已启用联动，并为当前世界配置确切来源。FolderRewind 还需要提供 v3 能力的 MineRewind 插件。对旧路由的探测限于只读能力查询。保护备份以软件证实的精确备份和持久保护标记为准。

热备份先主动保存并等待已排队的 POI 和存档数据写入，再让备份软件读取。读取期间区块自动保存、POI 定时写入和实体卸载持久化会推迟，游戏继续运行。玩家退出和第三方模组仍可写入自己的数据。强制存盘会结束本次协调，备份是否完成以软件返回的结果为准。

还原期间请保持目标世界关闭。完成变更后，游戏按当前步骤领取一次重开许可；若结果未确认，先在原软件查看事务，避免重新提交还原。专用服务器的脚本启动成功表示子进程已创建；管理器可能自行重启 JVM 的部署应先取消这类抢先启动行为。交接记录位于世界外的 `config/minebackup/restart/v3/`，原交接所有者或后端确认后更新，正常诊断无需编辑记录。

手动备份会向当前世界的玩家报告保存进度和备份结果。定时备份平时只报告结果。备份完成提示优先使用备份软件提供的名称，查不到名称时给出备份编号。还原时请以文件结果和重进提示分别核对磁盘与游戏状态。参见[玩家提示人工验收](MANUAL-FEEDBACK-zh.md)。

装有模组的客户端在 `/mb restore` 补全中显示日期、时间与历史注释，两代主程序共用这一格式。聊天中的 `/mb list backups` 同样按时间从新到旧排列，原版客户端可以直接用这个列表。将鼠标移到还原补全、备份条目或其还原按钮上，只显示归档文件名。聊天列表的相邻备份之间留有空行。极长的注释在游戏里显示预览。旧主程序缺少时间时，尝试从标准归档名读取，无法识别的排在最后。可以用日期、注释或文件名片段缩小补全范围，片段含空格时用双引号括起来。

聊天列表把还原按钮排在每行左侧，多页时才显示页码和可用的翻页按钮。主程序未联动时，游戏提示启动 MineBackup 或 FolderRewind。若本机 KnotLink 服务无法连接，先检查其是否在运行。Windows 还未安装服务时，可在 FolderRewind「设置 → 预设 → Minecraft 入门预设」安装，或使用[官方发布页](https://github.com/KnotLink-Protocol/KnotLinkService/releases)。

Fabric 26.1 matches the server’s world against both local v3 products. A unique project starts immediately. When several match, the first manual backup in each server-world session asks the caller to choose. Selecting starts that backup with its original comment. General → Link status can pin a project across sessions. Server administrators can use the same page remotely or run `/mb status select <choice>`, `/mb status fix <choice>` and `/mb status ask`. A missing pinned project must be restored or explicitly changed.

Hot backup saves the world and waits for queued POI and saved-data writes before the backup software reads it. Chunk autosaves, periodic POI writes, and entity unload saves are deferred while the game continues to run. Player departures and third-party mods can still write their data. A forced save ends this coordination, and the backup software reports the final result.

A backup may continue after the observation channel disconnects. Keep the world closed if a restore result is unknown. Check the original operation in the selected software before attempting another restore or starting a server. A sidecar reporting that its script started does not establish that the server is accepting players.

The host advertises `folderCopy` in hello. This client sends `folderCopy:true` when binding to a host that advertises it. A changed folder copy completes with `effect=copied` and no backup reference. Bulk results report the number of changed sources in `counts.updated`. The host reports partial installation as failed and preserves the installed count in `updatedFiles`. Protection and restore require a version-backed project.

Wire fixtures are pinned to FolderRewind commit `877b31e103d60985b5e372781b41720b65582bee`, file `tests/Fixtures/MinecraftInteropV3/wire.json`, SHA-256 `0964d7491c11d6fe5c1405820a0a47d83013bc1574b62e0f3fc17cf2e215512d`. The target-local resource is used in offline tests. The seven other maintained targets continue on their current protocols.

## 云备份和分支目录

二代直接绑定单个世界、使用版本历史时，`/mb restore` 和 `/mb cloud upload` 的 Tab 补全默认跟随世界的活动分支。`/mb list backups` 显示活动分支、浏览分支和对应版本。多个末端的历史合并显示，同一个版本只占一行。浏览分支只影响发起人的列表；切换世界分支使用已有 checkout 预览。其他分支上的还原按钮会显示将被覆盖的世界与保留的活动分支。指定项目和目录的管理命令仍查询来源目录。

- `/mb cloud upload` 打开可上传备份列表；`/mb cloud upload <备份>` 上传精确选中的版本。一代按桌面单条上传规则处理归档和附属元数据，Smart 备份仍需相应前序归档才能还原。索引发布取决于项目设置。二代在云任务完成后报告版本及所需依赖的发布结果。
- `/mb cloud sync-history` 将当前绑定项目的历史元数据合入本地。世界照常运行。历史记录可能先于备份数据到达；需准备的版本在列表中有标记。一代按历史记录计数，二代按历史包计数。
- `/mb cloud status <后端域> <任务编号>` 在原绑定目标查询回执。连接中断或结果待核对时，可点击受理消息中的查询入口，或在主程序检查原任务。
- 管理员可分别授予 `minebackup:command/cloud_upload` 和 `minebackup:command/cloud_history_pull`。浏览、上传、拉取历史和还原的权限独立。配置云连接及凭据时使用主程序。

Older FolderRewind hosts show the full source catalog. MineBackup has a flat catalog. Cloud commands require the corresponding target capability. Upload selects one existing backup. Sync-history pulls project metadata, leaving the running world's branch and files in place.
