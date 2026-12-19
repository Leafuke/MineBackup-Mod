# MineBackup 4.1 维护手册

[发布矩阵](../.github/workflows/release-maintained-builds.yml)中的每一行对应一个独立 Gradle 工程和一个发布 JAR。`minecraft` 是编译版本，`runtimes` 列出实际声明支持的每个正式版。4.1.0 共 13 个工程、30 个加载器与游戏版本组合。[支持表](../README-zh.md#维护版本)列出范围、Mapping 和 JDK。

## 为什么按区间拆包

Fabric 4.0.2 在进入 1.21.4 世界时，欢迎消息的 `player::sendMessage` 引用了已消失的 `class_3222.method_43496(class_2561)`。JVM 创建方法引用时就需要解析该符号，即便 `Optional` 为空也可能崩溃。因此关闭欢迎消息无法可靠规避。1.21.2 开始的存盘等待、1.21.5 开始的聊天事件构造也要按版本处理。

- Fabric 和 NeoForge 都按 1.21–1.21.1、1.21.2–1.21.4、1.21.5–1.21.8 分组。工程目录沿用区间下界。Fabric 的玩家消息显式使用双参数签名，NeoForge 客户端回执使用 `displayClientMessage(message, false)`，避免 1.21.8 的旧方法缺失。
- Forge 仅维护 1.20–1.20.1，Forge 主版本范围为 `[46,48)`。1.20.2 起的文件校验与加载路径需独立适配。如需恢复支持，先单独构建并验证该系列。
- 每次扩展区间都要逐版检查最终字节码。优先采用区间内共同存在且语义一致的签名。遇到签名或线程、事件、存盘语义变化就拆包。不要靠扩大元数据范围、反射猜测或吞掉链接错误来兼容。
- `OptionalFeedback` 的保护范围限于可选提示。另行验证必需的断线、重进和操作结果。存盘、切换世界、后端请求和状态清理必须保留明确的失败语义。

## 改动放在哪里

1. [common](../common/src/main) 面向全部工程，使用 Java 17 可编译的语法。API v2、协议、协调器、通用运行时、配置、备份选择、帮助、欢迎提示模型、自动化草稿和中英文资源放在这里。核心代码不依赖具体 Minecraft 类型。功能先对照 Fabric 26.1 与共享契约测试。
2. [platform](../platform) 保存对游戏和加载器的调用。项目在 `build.gradle` 的 `minebackupLayers` 中按优先级显式声明依赖的目录。`fabric-yarn`、`fabric-mojang` 和 `mojang` 处理不同名称和原生组件，`fml` 处理共用加载逻辑，`fabric-yarn-async` 和 `neoforge-async` 处理异步存盘。目录名后缀只提示用途，实际选择以工程的列表为准。
3. 目标工程保留 wrapper、依赖版本、加载器元数据、Mixin 配置和特有实现。[源码装配脚本](../gradle/shared-sources.gradle)按相对路径优先选工程本地文件，再按声明顺序选平台文件。`common` 始终参与编译，避免在其他层重复定义同名类和资源。26.4 不再直接引用 26.3 的源码。
4. [共享测试](../tests/shared/java)随每个目标编译，专属测试留在该目标的 `src/test`。修改公共层时验证所有目标。公开 API 保留已有构造器、方法与结果语义，增加字段时覆盖旧调用方式。能力取自绑定后端，凭项目或版本号不能推断可下载、可切换分支或可重启。

世界、界面和线程切换交给平台层。阻塞 I/O 与子进程等待留在后台。会话代际、操作 ID 和一次性终态由核心层检查。超时后继续保留结果不确定的语义，禁止自动重发写请求。专服在预检、保存和 Sidecar 就绪后才能停服，满足释放条件后才能放行。未知状态禁止自动重启。详见 [API](../Fabric/Fabric-26.1/docs/API-v2.md)、[联动协议](../Fabric/Fabric-26.1/docs/INTEROP-V3.md)和 [Sidecar](../Fabric/Fabric-26.1/docs/DEDICATED-RESTORE.md)。

## 本地验证

从仓库根目录运行，使用 Python 3.11+ 和可在 PATH 中找到的 `javac`。切换到目标工程对应的 JDK，Forge 1.20 用 17，1.21.x 用 21，26.x 用 25。下面以 Fabric 1.21.4 对应的构建为例。

```powershell
python scripts/verify_release.py --preflight
python scripts/check_join_notification_parity.py
Push-Location Fabric/Fabric-1.21.2
try {
    .\gradlew.bat clean build --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }
} finally {
    Pop-Location
}
python scripts/verify_release.py --target fabric-1.21.2 --output build/release-4.1.0
```

Linux 和 macOS 在工程内用 `./gradlew clean build --no-daemon`。`python scripts/verify_release.py --matrix` 可读取完整构建参数。各目标都构建完毕后，在根目录执行以下命令。

```powershell
python scripts/verify_release.py --output build/release-4.1.0
python scripts/verify_release.py --inventory build/release-4.1.0
```

- **预检**核对编译版本、连续区间、范围重叠、共用版本号、wrapper 和依赖锁，并运行验证器自身的回归样本。入服提示另检配置与语言占位符。
- **构建和测试**使用目标自己的 Gradle wrapper，执行共享和专属测试。Sidecar 用生产 JAR 独立启动到无效交接的拒绝路径。真实主程序联动测试按环境单独启用。测试报告位于目标工程的 `build/reports/tests/test`。
- **生产 JAR 检查**要求 `build/libs` 恰有一个非开发、非源码、非文档 JAR。检查元数据、Java 字节码版本、翻译资源与占位符、API 构造器、Mixin 的目标和 INVOKE 调用位置。解析常量池、方法句柄、继承与描述符，逐版本比对游戏和选定加载器 API。4.0.2 的两处失效调用作为负例保留，验证器必须能识别。`--output` 复制校验过的同一文件并复核哈希。`--inventory` 再核对完整文件集合、元数据和所有包的 API v2 类层次与公开或受保护的成员签名。
- **人工验收**参见[逐版本清单](../Fabric/Fabric-26.1/docs/MANUAL-MATRIX-zh.md)。静态输入来自包含集成服类的客户端、映射及指定版本的加载器 API，覆盖范围见 [symbols.py](../scripts/compat/symbols.py)。它不执行完整加载器补丁、Mixin 织入、任意反射、真实专服类隔离、图形界面或桌面端操作，不能保证任意第三方模组组合。

## 增加版本或调整依赖

1. 核对目标的游戏、加载器、Mapping、Java 和 Gradle 版本。先更新工程依赖和游戏版本范围，再修改发布矩阵。新工程应包含独立 wrapper，检查 `.gitignore` 是否允许提交 wrapper JAR 和 Windows 启动脚本。元数据中的上界须与最后一个允许版本一致。
2. 用 [inputs](../scripts/verify_release.py) 决定所需文件。将对应官方版本清单中的游戏客户端和所需 Mojang 映射、Fabric intermediary 与 Fabric API、NeoForge universal 或 Forge universal 与 MCP 配置的下载地址及 SHA-256 写到 [dependencies.json](../scripts/compat/dependencies.json)。对照上游公布的校验值核验来源，再用 `Get-FileHash -Algorithm SHA256` 记录本地文件摘要。去掉已无目标使用的输入。不要发布游戏文件。
3. 首次运行会下载校验输入至 `build/compat-cache`。后续可加 `--offline`，此时缺失或损坏的输入会导致检查失败。Gradle 自己的 `--offline` 另行控制编译依赖。新增的映射格式、访问器、Mixin 选择器或加载器注入扩展需要相应的验证器测试和来源说明。
4. 同步 README、教程、验收清单和升级说明。提交前检查 [CI](../.github/workflows/fabric-26.1-check.yml) 对应的全部任务。手动触发发布工作流会使用同一[验证步骤](../.github/actions/verify/action.yml)，汇总通过检查的 JAR，生成 `SHA256SUMS`，并读取根目录的 `RELEASE-<版本>.md`。生成本地文件不会触发发布。
