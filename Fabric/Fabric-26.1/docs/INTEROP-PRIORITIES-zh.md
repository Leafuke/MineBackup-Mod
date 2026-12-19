# MineBackup-Mod 与两代主程序的联动评估

2026-12-10。建议把下一阶段的主线定为**让服主在停服前知道一个还原点能否使用，并能把缺少的数据准备好**。第一项交付是游戏内检查指定还原点，第二项是按需准备云端版本。若只安排一个模组侧小版本，则优先在备份列表开放保护与解除保护，并把主程序已经返回的具体警告显示出来。

## 当前联动到哪一步

附属模组使用进程内 Java API v2。MineBackup-Mod 在世界所在机器上经 KnotLink 调用主程序的 Minecraft 联动 v3。一代由 MineBackup 桌面端或启用联动的 `serve` 应答，二代由 FolderRewind Host 应答，MineRewind 提供世界识别与协调。游戏一侧负责存盘、暂停部分写入、退出和重进，主程序持有归档、云连接和磁盘还原结果。游戏可以发起任务，主程序发起的任务也可以要求已绑定的游戏保存或退出。[模组联动指南](INTEROP-V3.md) · [软件发起的任务][g1-external] · [二代握手][g2-hello] · [官方组件分工](https://folderrewind.top/docs/guides/minecraft/minebackup-mod/)

| 场景 | 一代 MineBackup | 二代 FolderRewind + MineRewind | 游戏侧边界 |
| --- | --- | --- | --- |
| 找到当前世界 | 按实际世界目录匹配，检查归档存储冲突 | 区分直接世界来源和包含该世界的父目录，并按项目返回分支与云能力 | 唯一匹配可直接备份，多项可选择或固定。旧协议端点只用于只读诊断。[一代匹配][g1-match] · [二代匹配][g2-match] · [游戏流程](INTEROP-V3.md) |
| 热备份与定时任务 | 可创建版本、报告无变化、请求受保护备份 | 版本项目可创建或复用版本。文件夹副本项目可返回更新结果，无历史还原点 | 游戏存盘后协调读取与解冻。部分第三方写入仍可能发生。每世界定时备份或提醒由模组管理。[热备与副本](INTEROP-V3.md) · [两种存储方式的提交分支][g2-submit] · [游戏命令](../../../README-zh.md#指令参考) |
| 查历史与还原 | 平铺历史，按精确归档引用提交。目录报告归档在本机、备份范围和保护标记 | 版本项目可区分本机有文件与依赖就绪。直接世界可按分支浏览、预览并切换，普通还原保留活动分支 | 两代均支持集成服还原及专服 Sidecar 交接。专服先保存，确认 Sidecar 就绪再停服，释放世界后才允许写回。重启须另领许可，结果未知时保持离线。[一代目录][g1-catalog] · [二代目录][g2-entry] · [分支与还原](BRANCH-CHECKOUT-zh.md) · [专服交接](DEDICATED-RESTORE.md) |
| 上传与拉取云历史 | 上传所选归档并报告元数据和索引状态。历史拉取按记录计数，Smart 还原依赖前序归档 | 上传所选版本及其依赖。历史拉取按历史包计数，可报告分支冲突 | 已有上传、拉取历史和查询原云任务的命令。历史同步完成以后，归档内容仍可能需要下载。[模组云操作](INTEROP-V3.md) · [一代云回执][g1-cloud] · [二代云操作][g2-cloud] |
| 归档保护、区域和单次选项 | 声明保护、重要标记、选区备份、备份参数覆盖、还原保留路径和玩家数据。部分归档的清理还原要求额外确认 | 版本项目支持保护，在适用来源可用 MineRewind 的选区及玩家保留。副本模式限制保护及部分参数 | API 已有保护方法，且可传受支持的单次参数。普通 `/mb backup [备注]` 与玩家列表只开放其中一部分。两端也有项目批量备份协议及游戏回执，常用指令针对当前世界或指定来源。[一代声明][g1-caps] · [一代部分还原规则][g1-partial] · [二代声明][g2-caps] · [Java 参数映射][mod-options] · [保护契约](API-v2.md#protected-backups) |

一次操作要按后端域和任务编号追踪。信号只通知状态发生变化，磁盘结果、重开许可和实际重进分别确认。`/mb stop` 可取消仍在倒计时的还原。能力声明也有范围，例如二代的分支切换要求直接世界、版本项目和可用的协调器。后续功能仍应由当前绑定和后端的实际声明决定。[v3 请求与回执][spec] · [模组按目标筛选能力][mod-caps] · [取消契约](API-v2.md#backend-capabilities-diagnostics-and-countdown-cancellation)

## 下一阶段的取舍

排序依据是能否解决玩家或服主从游戏里走不完的操作、两代可复用多少，以及出错会不会影响在线世界。投入是根据现有调用链作的相对判断，缺少实际使用频率统计。

### 1. 在游戏里检查一个精确还原点

服主在 `/mb list backups` 选中版本后，应能在玩家继续游戏时查到备份范围、归档与依赖状态、将采用的还原模式，以及当前能采取的下一步。**“完整备份”“本机有文件”“已保护”“依赖已核验”要分别显示。** 一代的 `local` 只检查归档文件存在。模组遇到没有 `ready` 的响应会用 `local` 作为列表操作依据。一份缺前序归档的 Smart 备份就能说明两者的差别。二代已分别提供 `local` 和 `ready`，两代也都返回备份范围，但当前 Java 详情只保留引用、时间、备注和名称。[一代目录][g1-catalog] · [二代目录][g2-entry] · [目录解析][mod-parse] · [就绪判断][mod-ready]

**首版范围与成本。** 两代共同受益，投入中等。模组先显示已有事实，旧端缺证据时显示“未核验”。增加后端可选的只读检查，使玩家能区分缺基包、归档损坏、部分备份和来源已变。两端已有校验逻辑可复用。一代已有路径会按设置联网修复归档链，检查入口须关闭自动修复。一代部分备份执行清理还原需要额外确认，二代会把部分版本的有效模式改为覆盖。二代还有按版本和来源的评估，当前 v3 提交把多种失败统一为 `stale_ref`。应返回可翻译的原因和后端实际选定的模式。[一代还原时序][g1-restore] · [一代校验与修复][g1-repair] · [一代部分还原规则][g1-partial] · [二代模式选择][g2-partial] · [二代还原评估][g2-assess] · [二代提交][g2-restore]

**验收场景。** 一代保留 Smart 末包、移走所需基包，二代分别提供就绪版本、仅有历史的版本。检查应报告各自能证实的原因，检查期间世界继续运行。检查后切换项目或替换归档，正式还原应重新核验精确目标。专服仍沿用现有交接顺序。

### 2. 在世界在线时准备指定云端版本

现在的目录对未就绪条目显示“需准备”，该行没有准备入口。建议让有权限的玩家看见缺哪些依赖、预计下载量（可估计时）以及远端是否有可用副本，再决定是否下载。主程序负责取回和验证，成功后刷新目录。真正覆盖世界仍由玩家另行确认。这能补全换电脑或重装后“看到了昨天的备份，接下来如何恢复”的流程。[列表按钮][mod-buttons] · [二代桌面下载预览][g2-offline-preview] · [二代下载与验证][g2-offline]

**二代先交付，一代按实现接入。** 二代已有逐版本下载、依赖检查和离线缓存，可以先为配置了云连接的直接版本来源开放，投入中等。一代桌面已有下载历史条目及补 Smart 链的逻辑，但现有 v3 还原只接受本地归档，并且归档从远端变为本地后，文件身份会参与生成新的 `backupRef`。准备成功须返回或重新解析经验证的本地引用。一代 `serve` 还要补下载与校验适配，投入较高。二代分支切换本身已有准备步骤，这里针对普通历史版本独立提供准备操作。[一代补链][g1-fetch] · [一代归档引用][g1-ref] · [一代提交准入][g1-local] · [serve 回调][g1-serve] · [现有分支切换](BRANCH-CHECKOUT-zh.md)

**验收场景。** 覆盖远端缺包、临时空间不足、校验失败、任务中断与准备期间换绑。以原后端域和任务编号查询结果。下载完成后由后端确认依赖可读，再为对应版本提供还原入口。准备任务只写备份缓存或归档目录，世界全程在线。

### 3. 用现有协议交付两项游戏侧改进

- **从列表保护重要备份。** 打大型整合包更新前，服主可以给已知可用的版本加保护，事后也能解除。两代均已实现标记，模组 API 已有查询和修改方法，主要成本在权限、条目显示和回执核对。优先覆盖当前绑定、后端允许标记的精确版本，一代修改标记还要求归档在本地。成功后显示后端确认值，副本更新不提供版本保护入口。[保护 API](API-v2.md#protected-backups) · [已有玩家列表][mod-buttons] · [一代标记约束][g1-local]
- **告诉服主热备份为什么有警告。** 两代后端都会产生机器可读的 `warningCodes`。模组目前将其压为一个布尔值，因此不同原因在游戏里会显示相同提示。可先翻译“保存协调中断”等已知码，在任务详情保留其他原因和原任务编号。归档创建成功与读取期间发生的警告分别呈现，避免一次普通警告淹没真正需要处理的问题。两项改进都可先于跨仓协议扩展交付。[一代警告来源][g1-warnings] · [二代警告来源][g2-warnings] · [模组解析][mod-warnings] · [聊天反馈][mod-chat]

## 后续候选

**游戏内选区备份**适合建筑服。两代已有选区参数，游戏最适合提供当前维度和角点。优先级排在还原点检查之后，因为至少在 MineRewind 中，矩形会扩大到相交的 512 × 512 方块区域文件，还原会覆盖整个入选文件。先让玩家看清部分备份的实际覆盖范围，再开放便捷选区入口。[Java 参数映射][mod-options] · [MineRewind 选区规则](https://folderrewind.top/docs/guides/minecraft/selected-region-backup/)

**二代的命名分支、跨设备接力与世界合并**有独立价值。作为后续扩展，从精确检查点创建命名分支可复用桌面能力和现有切换确认。跨设备接力还要处理双方进度和未备份改动，语义合并还要审阅区块、实体和 POI 冲突。这些流程更适合接在版本准备能力之后，现阶段继续使用桌面的审阅界面。[二代创建分支][g2-newbranch] · [世界接力指南](https://folderrewind.top/docs/guides/minecraft/quick-start/) · [世界合并指南](https://folderrewind.top/docs/guides/minecraft/world-merge/)

## 核对范围

以 Fabric 26.1 的 MineBackup-Mod 4.0.1（`8e42af3`）追踪玩家命令、API、协议和结果显示，横向核对既有八个维护目标的云操作、分支目录、热保存和回执实现。工作区的发布矩阵另含开发中的 Fabric 26.4。后端核对一代 v1.17.0（`03dbacf3`）、二代 Host 工作树（`5ae1faab`，工程标注 1.11.2.0）及 MineRewind 工作树（`fb48126a`，清单标注 1.11.1）。二代引文固定到与本次所引文件内容相同的远端提交。结论属于源码和协议核对，本次未做游戏、专服重启或真实云连接的端到端实测。[维护矩阵](../../../.github/workflows/release-maintained-builds.yml) · [目录与云回执测试](../../../tests/shared/java/com/leafuke/minebackup/runtime/BackupViewTest.java) · [保护回执测试](../../../tests/shared/java/com/leafuke/minebackup/runtime/BackupProtectionTest.java)

[g1-external]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/InteropExecution.cpp#L268
[g1-match]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/MinecraftInterop.cpp#L393
[g1-catalog]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/MinecraftInterop.cpp#L264
[g1-cloud]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/InteropExecution.cpp#L431
[g1-caps]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/MinecraftInterop.cpp#L332
[g1-partial]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/RestoreService.cpp#L433
[g1-restore]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/InteropExecution.cpp#L485
[g1-repair]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/RestoreService.cpp#L596
[g1-fetch]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/desktop/adapters/CloudHistorySync.cpp#L262
[g1-ref]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/MinecraftInterop.cpp#L220
[g1-local]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/MinecraftInterop.cpp#L640
[g1-serve]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/ProfileRuntime.cpp#L270
[g1-warnings]: https://github.com/Leafuke/MineBackup/blob/03dbacf3460ab0935a723f7bbe18693162d8bf00/MineBackup/src/runtime/InteropExecution.cpp#L13
[g2-hello]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.cs#L270
[g2-match]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.cs#L410
[g2-caps]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.Catalog.cs#L19
[g2-submit]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.Operations.cs#L59
[g2-cloud]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.Operations.cs#L85
[g2-restore]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.Operations.cs#L148
[g2-entry]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind.Core/Interop/MinecraftBackupCatalog.cs#L12
[g2-assess]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/History/NativeHistoryApplicationService.RestoreTarget.cs#L21
[g2-partial]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind.Core/History/Domain/LegacyRecoveryPolicy.cs#L10
[g2-offline-preview]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/ViewModels/History/HistoryPageViewModel.Offline.cs#L25
[g2-offline]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/Cloud/CloudSyncService.Offline.cs#L35
[g2-warnings]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/Services/KnotLink/MinecraftInteropService.Operations.cs#L314
[g2-newbranch]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/src/FolderRewind/ViewModels/History/HistoryPageViewModel.cs#L820
[spec]: https://github.com/Leafuke/FolderRewind/blob/41c33f501b53c0264ac567cfabdab7d502b03a9d/docs/specifications/minecraft-interop-v3.md#L74
[mod-options]: ../../../common/src/main/java/com/leafuke/minebackup/runtime/InteropRequests.java
[mod-caps]: ../../../common/src/main/java/com/leafuke/minebackup/interop/InteropClient.java
[mod-parse]: ../../../common/src/main/java/com/leafuke/minebackup/runtime/BackupCatalogParser.java
[mod-ready]: ../../../common/src/main/java/com/leafuke/minebackup/runtime/BackupViews.java
[mod-buttons]: ../../../platform/fabric-mojang/src/main/java/com/leafuke/minebackup/command/BackupBrowser.java
[mod-warnings]: ../../../common/src/main/java/com/leafuke/minebackup/interop/InteropSnapshot.java
[mod-chat]: ../../../platform/mojang/src/main/java/com/leafuke/minebackup/runtime/OperationChat.java
