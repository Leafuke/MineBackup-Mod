# MineBackup-Mod 4.1.0

## 升级时先选对文件

**Fabric 1.21.4 请安装 `minebackup-fabric-1.21.2-1.21.4-4.1.0.jar` 和对应游戏版本的 Fabric API。** 先完成未决还原和重进，关闭游戏或服务器，移走旧 MineBackup JAR，保留已有配置。每个实例仅安装一个匹配的包。

| 加载器 | 每个区间对应一个独立 JAR |
| --- | --- |
| Fabric | 1.21–1.21.1、1.21.2–1.21.4、1.21.5–1.21.8、1.21.11、26.1–26.1.2、26.2、26.3、26.4.x |
| NeoForge | 1.21–1.21.1、1.21.2–1.21.4、1.21.5–1.21.8、26.1–26.1.2 |
| Forge | 1.20–1.20.1 |

**Forge 1.20.2–1.20.4 停止维护。** 即使旧模组提示有更新，也请跳过 4.1.0。请勿为安装模组而将现有世界直接降级。Fabric 1.21.9–1.21.10 仍然归档。

## 修复与改进

- 修复 Fabric 1.21.4 等版本进入世界时欢迎消息触发的 `NoSuchMethodError`，同步修正提醒、倒计时与还原提示。修复 NeoForge 1.21.8 的客户端重连提示调用。
- 按版本适配聊天事件和异步存盘。可选消息发送失败时记录日志，世界操作仍按自身状态和回执处理。
- 13 个构建共用核心操作、配置、API v2 和语言资源。旧版 `BackupView.Entry` 四参数构造器继续可用。
- 桌面端支持并启用自动下载时，可在 `/mb list backups` 或 `/mb restore` 补全中选择可下载的备份。主程序先下载并校验，准备就绪后再请求保存与退出。无参还原沿用后端的默认选点。
- 发布检查对每个正式版逐一核对最终 JAR 的静态引用。可用 `SHA256SUMS` 核对下载文件。

## English

Finish pending restores and rejoins, shut down the instance, and replace the old MineBackup JAR. Keep your configuration. Install **one** file for your loader and the matching range in the table. Fabric also needs the corresponding Fabric API. Forge 1.20.2–1.20.4 is no longer maintained. Skip this update there, even if an old build offers it.

This release fixes the world-entry crash on Fabric 1.21.4 and a rejoin message incompatibility on NeoForge 1.21.8. The builds share their core logic, translations and API v2, including the original four-argument `BackupView.Entry` constructor. With automatic downloads enabled on a capable desktop backend, select an eligible cloud backup in `/mb list backups` or `/mb restore` completion. The world stays online during download and verification. The backend still selects the default backup when you omit the argument.
