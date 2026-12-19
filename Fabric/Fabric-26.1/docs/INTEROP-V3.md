# Minecraft 联动 v3 / Minecraft interoperability v3

MineBackup-Mod 4.1.0 的十三个维护目标使用 Minecraft 应用层联动 v3。请在托管世界的机器上运行 KnotLink 和提供 v3 的备份软件。一代使用 MineBackup 主程序，二代使用 FolderRewind 与提供相应能力的 MineRewind 插件。按主程序说明启用联动并配置准确的世界来源。KnotLink 服务和 Minecraft 应用层联动各有版本，请以本次后端实际声明的联动能力为准。[一代主程序发布页](https://github.com/Leafuke/MineBackup/releases) · [二代主程序下载页](https://folderrewind.top/download/) · [MineRewind 发布页](https://github.com/Leafuke/FolderRewind-Plugin-Minecraft/releases)

Version 4.1.0 uses Minecraft interoperability v3 on every maintained mod build. Install a capable first-generation MineBackup desktop build or FolderRewind with a v3-capable MineRewind plugin. Run the backend and local KnotLink service on the world host. Use the exact world directory as the project source.

## 按世界选项目

打开世界后，首次执行 `/mb backup [备注]` 会重新匹配。4.0.1 会跳过已确认离线的实例记录。未固定项目时，唯一匹配的在线项目直接开始。多项匹配时，聊天展示软件、项目和来源范围。有权的发起人选择后，原备注随本次备份一同提交。选择在同一个服务端世界会话内共享。打开「常规 → 联动状态」可固定项目或恢复每次询问，也可用 `/mb status select <候选键>`、`/mb status fix <候选键>` 和 `/mb status ask`。固定项目离线时会保留选择。可以启动原软件，或用 `/mb status ask` 解除固定并重新匹配。没有匹配来源时，可查看已选后端目录及指定来源的命令。[配置与权限](CONFIGURATION-zh.md#当前世界的备份项目)

In 4.0.1, confirmed offline instances are skipped. Without a pin, a single matching online project starts immediately. With several matches, the first manual backup asks an authorized caller to choose and retains the comment. The selection is shared for the server-world session. Pinning persists across sessions. If a pinned project is unavailable, restore it or explicitly select another one.

在 Windows 上，4.1.0 的十三个目标优先从 `%USERPROFILE%\FolderRewind\interop-v3` 查找后端。新目录不存在端点或端点已确认离线时，才回退到 `%LOCALAPPDATA%\FolderRewind\interop-v3`；超时或无法验证的记录不会触发回退。绑定中的会话、未决回执、世界重开与专服交接保留原目录；旧记录没有目录标记时按旧目录处理。升级前完成未决还原，过渡期每个世界使用一套备份软件。

On Windows, the thirteen 4.1.0 targets look under `%USERPROFILE%\FolderRewind\interop-v3` first. They check the previous `%LOCALAPPDATA%\FolderRewind\interop-v3` location only when the new location has no endpoint or the endpoint is confirmed offline. Timeouts and unverified records do not trigger fallback. Existing bindings, pending receipts, world reopening and dedicated handoffs retain their original location; records without a location use the legacy location. Finish pending restores before upgrading and use one backup application per world during the transition.

## 热备、还原与副本

热备份先保存并等待已排队的 POI 和存档数据写入，再允许备份软件读取。读取期间延后区块自动保存、POI 定时写入和实体卸载持久化。玩家退出和第三方模组仍可写入自己的数据。强制存盘会结束本次协调，最终结果由后端确认。

还原期间保持目标世界关闭。后端确认磁盘结果并允许重开时，游戏按当前步骤领取一次许可。单机和 LAN 用重进提示确认游戏状态，专用服务端用 Sidecar 交接与脚本结果。[专用服务端还原](DEDICATED-RESTORE.md)

声明 `folderCopy` 的后端可绑定副本来源。变更成功时返回副本更新结果，多来源结果以更新来源数计，部分安装失败时保留已安装文件数。保护备份与还原需要支持版本记录的项目。保护结果以软件证实的精确备份和持久保护标记为准。

Hot backup drains queued POI and saved-data writes before the backend reads the world. The game keeps running, and player departures or third-party mods may still write their own data. For restores, the disk outcome and the result of opening the world are separate observations. A folder-copy result reports updated sources rather than creating a version reference.

## 诊断与回执

- `/mb status` 或「联动状态」显示当前世界的端点、项目匹配、绑定和已有操作回执。查询和信号通道各有状态。
- 旧端点可接受只读能力探测。识别到旧协议时，用提供 Minecraft 联动 v3 的主程序建立绑定。KnotLink 帧沿用原编码。
- 若本机 KnotLink 服务无法连接，检查它与主程序是否在运行。Windows 可在 FolderRewind「设置 → 预设 → Minecraft 入门预设」安装，也可查看[服务发布页](https://github.com/KnotLink-Protocol/KnotLinkService/releases)。
- 接收回执中断时，应按原后端域和任务编号查询原事务。未知还原结果期间保持世界关闭。附属模组可用 `observeOperation(domainId, operationId)`。玩家可点击云任务消息中的「查询任务」，悬停查看完整命令。控制台可直接使用回显的 `/mb cloud status <后端域> <任务编号>`。[API v2](API-v2.md)

手动备份向当前世界的玩家报告保存进度和结果。定时备份平时只报告结果。成功时优先显示备份软件给出的名称，查不到时显示备份编号。文件结果与重进提示分别确认磁盘和游戏状态。[玩家反馈人工验收](MANUAL-MATRIX-zh.md#玩家反馈)

## 分支目录与云操作

二代的版本项目在后端声明相应能力时，可按分支浏览当前世界的版本。聊天列表按时间从新到旧显示，时间未知的条目排在最后。装有模组的客户端可在 `/mb restore` 和 `/mb cloud upload` 补全看到日期、时间和备注，默认跟随活动分支。悬停显示归档文件名。日期、备注和文件名片段可用于筛选，含空格的输入用双引号。聊天用的 `/mb list backups` 也支持原版客户端。

活动分支和浏览分支分别显示。多个末端的历史合并去重，浏览范围仅对当前发起人有效。还原其他分支中的版本时，确认页显示将被覆盖的世界和保留的活动分支。要切换世界分支，可用 `/mb checkout` 查找分支并预览切换。未提供分支目录能力的二代后端显示来源目录，一代使用平铺目录。[分支切换人工验收](BRANCH-CHECKOUT-zh.md)

- `/mb cloud upload` 打开上传列表，带备份参数时上传精确选中的版本。一代按桌面单条上传规则处理归档和附属元数据，按项目设置发布索引。Smart 备份还原需要相应的前序归档。二代报告版本及依赖的发布结果。
- `/mb cloud sync-history` 拉取并合入项目的云历史元数据，世界继续运行。记录可先于备份数据到达，需要准备载荷的版本带有标记。计数沿用后端单位，一代为历史记录，二代为历史包。
- 支持云端还原的 MineBackup 或 FolderRewind 桌面端启用自动下载后，玩家可以在 `/mb list backups` 或 `/mb restore` 补全中选择可下载的版本。主程序会在世界在线时下载并校验所需归档，成功后才请求保存退出。无参 `/mb restore` 沿用主程序的默认选点规则。
- 上传与拉取历史各自要求目标声明能力及调用者拥有相应权限。云连接和凭据在主程序中管理。[配置与权限](CONFIGURATION-zh.md#权限)

On capable FolderRewind version projects, the backup browser follows the active branch by default and can inspect another branch. Switching branches uses the separate checkout preview. MineBackup shows a flat catalog. Cloud upload selects one existing backup. History sync imports metadata while the world keeps running. The desktop application manages cloud credentials.

With a supported MineBackup or FolderRewind desktop backend and automatic restore downloads enabled, select an eligible cloud version in `/mb list backups` or `/mb restore` completion. The desktop app downloads and verifies the required archives while the world stays online. It requests save and exit after verification succeeds. Omitting the backup retains the backend's default selection.

## 云端还原人工验收

1. 两代桌面端分别用隔离世界验证纯云端完整备份和缺少本地前序归档的增量备份。同步历史后从桌面历史页选中版本，确认一次还原即可下载并恢复。
2. 保持游戏在线，从列表按钮和 `/mb restore` 补全分别选中可下载版本。检查下载期间仍可游戏，专服在归档通过校验及 Sidecar 就绪后才停服，恢复后只启动一次重启脚本。
3. 关闭自动下载、移除一个云端依赖、制造下载超时或校验失败。检查提示、游戏继续运行及世界文件未被还原。下载期间退出并打开另一世界，确认原操作无法推进新世界的退出或还原。
4. 用旧后端检查本地备份的列表、补全和还原。用支持云端还原的后端核对无参指令的选点规则、二代的活动分支范围，以及云历史同步后的候选版本。

## 验证资料

[共享离线协议样本](../../../tests/shared/resources/interop-v3/wire.json)取自 FolderRewind 提交 `877b31e103d60985b5e372781b41720b65582bee` 的 `tests/Fixtures/MinecraftInteropV3/wire.json`。LF 换行时 SHA-256 为 `3939ecd142721c17d547876fe6588467cb32901b75f3741949e32cf30be915a9`，CRLF 换行时为 `0964d7491c11d6fe5c1405820a0a47d83013bc1574b62e0f3fc17cf2e215512d`。各维护目标的真实后端验收状态见[维护矩阵](MANUAL-MATRIX-zh.md)。
