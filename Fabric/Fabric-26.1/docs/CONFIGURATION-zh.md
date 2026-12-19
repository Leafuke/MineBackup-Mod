# MineBackup-Mod 配置与权限参考

本文适用于 MineBackup-Mod 4.1.0 的十三个维护目标。备份来源、云服务和凭据在主程序中配置。

## 游戏内设置

在世界内输入 `/mbconfig`，或在控制设置中为「打开 MineBackup 设置」分配按键。默认无按键绑定。

| 客户端加载器 | 菜单入口 |
| --- | --- |
| Fabric | 安装 Mod Menu 时从其模组列表打开，未安装时选择「选项 → MineBackup 设置」。 |
| NeoForge、Forge | 加载器模组列表的 MineBackup 配置入口。 |

点击页签可直接切换常规、还原、局域网和高级设置。常规页提供「联动状态」和「当前世界自动化」入口。控件提示会说明作用域和生效时机。“本页默认值”修改草稿，“保存”提交所有已编辑的全局分类。“当前世界自动化”有独立的保存与取消按钮，返回时会保留全局草稿。主菜单可调整本机未来世界的设置。进入自己的世界后可编辑世界计划；加入他人 LAN 或远程服时可编辑自己的客户端偏好，有权限的玩家仍可使用服务器指令。

读取全局文件失败时请恢复文件访问权限，再点击“重新读取”。如有冲突，逐项比较当前值和输入值，确认后保存。正常情况下“重新读取”获取已加载的快照。更新检查在下次启动客户端时生效；还原倒计时在该次请求开始时确定。重开 LAN 和客户端重连的计时参数在各自会话开始时读取，关闭自动重连会停止后续尝试。总时限早于首次尝试时，界面会显示提示。

## 当前世界的备份项目

「常规 → 联动状态」读取当前服务器的备份项目。查看需要浏览权限，改选需要浏览和目标还原权限。配置页选择的项目用于之后的请求。控制台和没有设置界面的客户端可通过以下命令管理。

| 命令 | 作用 |
| --- | --- |
| `/mb status select <候选键>` | 为本次世界会话选择项目，下次打开世界仍遵循原来的固定设置。 |
| `/mb status fix <候选键>` | 长期固定该项目，供手动、定时和附属备份使用。 |
| `/mb status ask` | 解除固定，多个项目匹配时恢复询问。 |

默认在多个项目匹配时，于每次打开世界后的首次手动备份询问。聊天选项有效两分钟，点选会检查备份、浏览和目标还原权限，并沿用原备注。取消、换世界或发起人断线会使选项失效。仅有备份权限的玩家请管理员选择后重新执行。后台请求立即结束，定时计划按原间隔继续。旧偏好作为「上次使用」显示。专服按服务端世界会话计算，玩家重连会继续沿用该会话的选择。

## 文件位置与加载时机

- 全局配置：`config/minebackup.properties`。
- 世界自动化：`config/minebackup/worlds/<SHA-256>.properties`。
- 专服还原状态与辅助文件：`config/minebackup/restart/v3/`。

客户端初始化时读取全局配置。Minecraft 服务端启动时加载全局配置和当前世界配置；单机打开存档时也会启动集成服务端。
手动修改全局文件后需要重启服务端或重新打开存档。`/mb auto start` 和
`/mb auto stop` 会立即写入并应用世界配置。

MineBackup 加载时会把已知全局配置重写成标准形式，因此不要在
`minebackup.properties` 中存放无关的自定义键。

## 全局配置

| 配置键 | 默认值 | 合法值 | 适用环境 | 作用 |
|---|---:|---|---|---|
| `automation.joinStatusNotification.mode` | `ALWAYS` | `ALWAYS`、`ENABLED_ONLY`、`NEVER` | 单机、LAN、专用服务端 | 仅控制玩家加入时的自动化状态通知。 |
| `restore.countdownSeconds` | `10` | 整数 `0..300` | 全部 | 提交当前世界还原前的倒计时；`0` 表示关闭倒计时。 |
| `lan.hostReopen.enabled` | `true` | `true` 或 `false` | LAN 房主 | 集成服务端还原后重新开放局域网。 |
| `lan.hostReopen.retryCount` | `6` | 整数 `1..30` | LAN 房主 | 尝试重新使用原 LAN 端口的次数。 |
| `lan.hostReopen.retryIntervalTicks` | `40` | 整数 `10..200` | LAN 房主 | 两次重试之间的服务端 tick 数。 |
| `lan.hostReopen.allowRandomPortFallback` | `true` | `true` 或 `false` | LAN 房主 | 原端口不可用时允许改用随机可用端口。 |
| `lan.clientReconnect.enabled` | `true` | `true` 或 `false` | LAN 客户端 | 房主还原并重新开放 LAN 后自动重连。 |
| `lan.clientReconnect.initialDelayTicks` | `200` | 整数 `40..600` | LAN 客户端 | 首次重连前的等待 tick 数。 |
| `lan.clientReconnect.retryIntervalTicks` | `100` | 整数 `20..200` | LAN 客户端 | 重连尝试间隔。 |
| `lan.clientReconnect.maxDurationTicks` | `1800` | 整数 `200..7200` | LAN 客户端 | 自动重连的最长尝试时间。 |
| `updateCheck.enabled` | `true` | `true` 或 `false` | 客户端 | 启动客户端时检查 MineBackup-Mod 新版本。 |
| `dedicatedRestore.mode` | `SIDECAR` | `SIDECAR` 或 `DISABLED` | 专用服务端 | 启用内置 Sidecar 的安全还原交接。 |
| `dedicatedRestore.restartScript` | 空 | 路径字符串 | 专用服务端 | 明确指定重启脚本；留空时从服务端工作目录自动查找。 |
| `dedicatedRestore.sidecarStartTimeoutSeconds` | `5` | 整数 `1..60` | 专用服务端 | 停服前等待 Sidecar 核对当前交接并报告就绪的时间。 |
| `dedicatedRestore.worldReleaseTimeoutSeconds` | `8` | 整数 `1..120` | 专用服务端 | 等待世界文件可释放的时间。 |
| `dedicatedRestore.operationTimeoutSeconds` | `3600` | 整数 `30..86400` | 专用服务端 | 已交接还原操作的最长等待时间。 |

越界整数会被限制到合法范围；缺失、空白或格式错误的值使用默认值。重启脚本和进程管理器要求见
[专用服务端还原](DEDICATED-RESTORE.md)。

## 入服状态通知

```properties
automation.joinStatusNotification.mode=ALWAYS
```

| 值 | 自动化关闭 | 自动备份模式 | 备份提醒模式 |
|---|---|---|---|
| `ALWAYS`（默认） | 显示 | 显示 | 显示 |
| `ENABLED_ONLY` | 隐藏 | 显示 | 显示 |
| `NEVER` | 隐藏 | 隐藏 | 隐藏 |

取值不区分大小写，并忽略首尾空格；缺失、空白或非法值回退为 `ALWAYS`，保存时写入标准大写值。
旧配置会自动补齐新键，旧自动化计划迁移时也会保留通知选择。

该设置由实例服务端统一控制，单机/LAN 使用集成服务端的配置，修改后重新打开存档或重启专用服务端。
本版不提供世界级、玩家级覆盖。定时提醒、备份结果、失败反馈和还原安全提示保持现有行为。

当通知模式允许显示时，全部玩家都可看到状态文字。只有通过 `AUTOMATION` 权限检查的玩家
才能看到启用、关闭和重新配置按钮，权限判断与 `/mb auto` 一致；仅有备份权限不足以管理计划。
提醒模式会明确显示“不会自动创建备份”。

## 世界自动化

使用以下指令配置当前世界：

```text
/mb auto start <分钟>
/mb auto start <分钟> backup
/mb auto start <分钟> remind
/mb auto status
/mb auto stop
```

第一种写法默认选择 `BACKUP`。间隔必须是 `1..525600` 的整数分钟。
`BACKUP` 到期后提交当前世界热备份；`REMIND` 不调用 KnotLink，只向全部在线玩家发出提醒，
拥有备份权限的玩家还会看到可点击的“立即备份”。无人在线时只写日志。

每个世界文件由 MineBackup 管理，包含：

| 配置键 | 值 | 编辑说明 |
|---|---|---|
| `world.identity` | 标准化的相对或绝对世界路径 | 自动生成的身份，不应手改。 |
| `world.displayName` | 世界名称 | 仅用于诊断显示，不参与身份判断。 |
| `automation.mode` | `OFF`、`BACKUP` 或 `REMIND` | 可通过世界自动化页或 `/mb auto` 修改。 |
| `automation.intervalMinutes` | 整数 `1..525600` | 仅在 `BACKUP` 或 `REMIND` 时存在。 |

游戏目录内的世界使用标准化相对路径，因此整体移动实例仍能保留计划；外部世界使用真实绝对路径。
仅重命名或移动世界会产生新身份，新世界默认关闭自动化，旧文件保留。损坏或身份不匹配的文件会被禁用。

调度器只运行当前世界的计划。每次服务端启动都从启动时刻重新计算，不保存绝对下次执行时间。
任何当前世界备份返回成功或 `NO_CHANGES` 后，都从完成时刻重新计时；失败、取消、忙碌或拒绝不重置。

提醒模式适合存在不抗卸载红石机器的世界，可避免自动备份恰好发生在不合适时刻。
MineBackup 无法识别机器的安全状态，而还原世界必然涉及卸载；提醒模式并不保证机器回档安全，
它只是把实际备份时机交给玩家选择。

## 权限

Fabric 1.21.11、Fabric 26.x 和 NeoForge 26.1–26.1.2 使用 Minecraft 原生权限节点。
集成服务端房主直接授权，其他调用者使用 `minebackup:command/admin`、具体能力节点或原版管理员权限（OP 等级 2）。专用服务端控制台具有管理员权限。

Fabric 1.21–1.21.8、NeoForge 1.21–1.21.8 及 Forge 1.20–1.20.1 授权集成服务端房主，专服指令使用 OP 等级 2。下表中的权限节点适用于使用原生节点的目标。

| 权限节点 | 对应指令 |
|---|---|
| `minebackup:command/backup` | `/mb save`、`/mb backup` |
| `minebackup:command/restore` | `/mb checkout <branch>`, `/mb restore`、`/mb confirm`、`/mb stop` |
| `minebackup:command/browse` | `/mb status`、`/mb checkout`、`/mb list configs`、`/mb list folders`、`/mb list backups` |
| `minebackup:command/target_backup` | `/mb target backup` |
| `minebackup:command/target_restore` | `/mb target restore`，与浏览权限一起授权改选项目 |
| `minebackup:command/automation` | `/mb auto start`、`/mb auto stop`、`/mb auto status` |
| `minebackup:command/cloud_upload` | `/mb cloud upload` 和上传回执 |
| `minebackup:command/cloud_history_pull` | `/mb cloud sync-history` 和历史拉取回执 |
| `minebackup:command/admin` | 全部 MineBackup 指令 |

帮助、指令发现和补全会按能力过滤。备份列表仅向拥有当前世界还原权限的调用者显示还原按钮。
MineBackup 不内置玩家角色表或 ACL 编辑器，权限管理仍由服务端负责。

## 升级迁移

旧全局键 `auto.currentWorld.intervalMinutes` 会在首次成功打开世界后迁移一次。
目标世界没有计划时创建 `BACKUP` 计划；已有世界计划时保留现有计划。只有世界文件写入成功后才删除旧键。
更早的 `auto.configId`、`auto.folder` 等目标式自动备份继续保持禁用，并显示迁移提示。

如果 `config/minebackup.properties` 不存在、但旧的
`config/minebackup-auto.properties` 存在，加载前会把旧文件移动为新名称。

## 人工验收清单

- 组合验证三种通知偏好与自动化关闭、自动备份、备份提醒三种状态。
- 验证无自动化管理权限或仅有备份权限的玩家只能看到状态文字。
- 在欢迎消息的一秒延迟内退出或重连，并切换世界，确认旧会话不会收到消息。
- 设置 `NEVER` 后确认定时提醒、备份失败反馈和还原安全提示仍正常。
- 验证单机房主无需 OP 即可使用指令。
- 分别验证 LAN 房主、LAN OP 和 LAN 普通玩家的能力范围。
- 分别验证专服控制台、OP2 和非 OP 玩家。
- 在世界 A 启动计划，打开世界 B 确认其默认关闭，再重开 A 确认计划恢复。
- 分别验证 `BACKUP`、`REMIND` 和无人在线时的提醒行为。
- 手动完成一次备份后，用 `/mb auto status` 确认下次时间已重新计算。

各目标验收结果见[维护矩阵](MANUAL-MATRIX-zh.md)。分支切换与云历史操作见[分支切换人工验收](BRANCH-CHECKOUT-zh.md)。
