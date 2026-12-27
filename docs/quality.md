# 构建质量与设备验收

## CI / build

推送到 main、面向 main 的 PR 和手动运行使用 API 34 模拟器。每日 UTC 18:17 在 API 35 上再跑一轮。四个任务并行执行，任何任务失败、取消或跳过都会阻止汇总检查通过。分支保护继续要求 `CI / build`。

| 任务 | 检查内容 |
| --- | --- |
| tools | 版本和更新日志、历史 Schema、仪器测试分组、工作流脚本与样本一致性、Go、ACP、发布工具回归 |
| quality | Android Lint、运行时模块依赖、四个核心模块和 app JVM 测试、Room 迁移及编译后 Schema 差异 |
| android | 从上版标签构建旧应用，覆盖安装新应用，执行 WebView、工作台、SSH 等设备测试 |
| release | 构建 R8 压缩的 ARM64 APK，校验版本、资源、启动摘要、16 KB 对齐和原生库 |

Actions 缓存 Gradle 依赖与构建结果、npm、pip 和 Linux 运行时下载。恢复下载后仍逐个检查摘要。x86_64 任务不打包 Alpine。CI 汇总页列出各任务结果、测试数量、Lint 统计、设备和 APK 数据。详细报告在 `quality-jvm`、`quality-device`、`quality-release` 中保留 7 天。

## 本地质量检查

在仓库根目录运行。设备测试与签名有各自的入口。

```bash
python3 -B tools/quality.py
python3 -B tools/test_quality.py
./gradlew --build-cache -PtestAbi=x86_64 :app:lintDebug :app:checkRuntimeDependencies :app:testDebugUnitTest :core:model:test :core:llm:test :core:agent:test :core:diff:test
python3 -B tools/quality.py --jvm
git status --short -- app/schemas
```

首次运行 JVM 测试时，Gradle 会准备 Robolectric 的 Android 14 测试环境和 Android 15 编译资源。可以先联网执行 `./gradlew :app:prepareRobolectricSdks`。测试进程只从 `app/build/robolectric` 读取这两个 SDK。升级 Robolectric 或变更测试 API 时，同步核对 `app/build.gradle.kts` 的 `robolectricSdks`。

`build/quality/quality.md` 和 `quality.json` 分开列出 JVM 实测结果和设备用例清单。带 `--tests` 的局部运行会覆盖 Gradle 报告，生成正式报告前运行完整任务。所有模块必须产出结果，失败、跳过或缺少迁移用例都会被拦截。新增 Room 版本保留旧 JSON，补齐迁移注册和旧数据回归，提交 KSP 新生成的快照。需要核对提交历史时，加 `--base <基线提交的完整 SHA>`。

Lint 错误必须清零。`config/lint-limits.json` 按规则记录已有警告上限，未列出的规则上限为零。AppStrings 通过反射加载的 `str_*` 资源单独统计，要求默认与英文资源键完全一致，其他新增未使用资源会失败。清理后同步降低相应数字。该门禁按数量比较，同一规则下新旧警告相互抵消时需要结合 HTML 报告审查。

联网运行 Lint 时，Gradle、Android Gradle 插件和依赖库的更新提示可能比离线检查更多。对 `AndroidGradlePluginVersion` 和 `NewerVersionAvailable`，质量报告按规则、文件、行、列和提示内容去重。每个已核对的声明只允许一条更新提示，限额绑定声明文件、组件名和当前版本。升级时删除旧版本的限额，新增提示须单独核对。

升级至 AGP 8.13.2 后，Lint 开始报告 74 处既有 `UseKtx` 建议，涉及偏好存储、URI、位图和数据库等调用。按规则保留该数量为上限。后续迁移时需保留同步提交结果检查及事务语义，并同步降低上限。Mochi 的组件和交互规则保持零警告。

## 设备分组

仅使用空白专用设备，先用 `adb devices` 确认序列号。脚本检测到已安装的 AndMX 或测试包会停止，不清除数据。每次运行可组合多个组。首次运行前准备 README 中列出的构建依赖和上版 Git 标签。

```bash
python3 -m pip install -r tools/requirements-device.txt
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
tools/build-upgrade-base.sh arm64-v8a
python3 -B tools/device_tests.py "$SERIAL" --page-size 4096 upgrade arm64 smoke ui ssh
```

16 KB 设备将页大小改为 `16384`。ARM64 真机另加 `--physical`，拒绝常用模拟器。x86_64 模拟器在 Gradle 命令加 `-PtestAbi=x86_64`，基线构建改用 `x86_64`，设备组选择 `upgrade smoke ui ssh`。

| 分组 | 覆盖范围和附加条件 |
| --- | --- |
| upgrade | 用同一调试密钥构建上个标签和当前源码。旧版只补入 `tools/upgrade-base/UpgradeSeedTest.kt`，创建随机会话、消息和偏好。覆盖安装后由新版 `UpgradeInstallTest` 核对版本、原始数据、搜索和分页。新版 API 的断言只放在新版测试中 |
| smoke | 核心 UI、工作流、生命周期、队列、工作区和真实 WebView JavaScript 引擎 |
| ui | 外观、聊天、手势、存储、协作看板、工作台和控制自检 |
| ssh | 使用 Paramiko、临时 Git 仓库、回环地址和 adb reverse，不连接业务主机 |
| arm64 | 逐项启动独立测试进程，验证 Alpine 离线启动、终端与项目共享、磁盘保护 |
| network | 仅限可切换网络的 ARM64 测试机，初始连接 Wi-Fi 且有备用网络。测试会切换 Wi-Fi 并联网安装 Git |
| consent | 需要人工响应系统录屏授权。按提示允许两次重新启动，旋转用例在测试运行期间启用 AndMX 无障碍服务并选择整个屏幕，结束后关闭服务 |

新增设备用例时维护 `tools/device_tests.py` 中的分组。清单检查拒绝重复或遗漏。脚本校验 AndroidJUnitRunner 的原始状态码、开始与完成数和最终结果，假设跳过也会失败。

设备任务分别在独立的 Gradle 进程内编译旧版和候选版，编译完成后释放 JVM 再启动模拟器。若 ADB 中途断开或超时，`device.log` 会保留中断前已收到的测试输出。设备任务失败时还会记录宿主机内存、磁盘、可用的内存事件和相关内核日志，便于区分模拟器退出与应用进程退出。

### 排查 WebView 测试进程退出

GitHub Actions 的模拟器自动采集失败诊断。测试失败时，下载 `quality-device` 中的 `device.log`，找到最后一个开始但未完成的测试。按时间和进程号核对 Android 的 `exit-info`、崩溃堆栈、Chromium 日志和 WebView 版本。单独出现 `Renderer process ... crash detected` 也可能是最后一个 WebView 被释放。若同一进程紧接着记录 `killing application`，再核对应用退出信号和关联 WebView 的退出回调。诊断不会重试或改写失败结果。本地仅在专用测试设备上加 `--diagnostics`，日志可能包含其他进程信息。

若 `exit-info` 显示 `DEPENDENCY DIED`，在 ActivityManager 的 `Killing ... depends on provider` 记录中查找服务名。Google Play 服务重启时，依赖其 `FontsProvider` 的应用可能被系统一起终止。Debug 和 Release 都使用系统表情字体，旧系统能显示的表情取决于设备字体。打包后，`tools/verify_release.py` 检查 APK 内的清单，确认没有注册 EmojiCompat 的自动下载入口，同时保留进程生命周期和性能配置初始化器。

`rendererExitPausesRunAndResumesOnlyTheUnfinishedAsk` 在第二次请求挂起时主动终止渲染进程，要求应用继续存活、工作流暂停、运行记录保留。显式恢复后，已完成的第一步只能执行一次。

## ARM64 发布验收

手动工作流 `ARM64 qualification` 仅允许 main，使用 `andmx-device-lab` 专用 runner 组和 `arm64-lab` 环境。为该组限制可运行的工作流，为环境限制 main 并设置审批。使用临时 Linux runner 和可重置的专用设备，分别配置环境变量 `ANDMX_PHYSICAL_SERIAL`、`ANDMX_4K_SERIAL`、`ANDMX_16K_SERIAL`，选择对应目标运行。每轮开始前由设备池提供空白设备。没有设备池时在本地按上节执行，并保存验收日志。

发布前还要用实际签名的两个 APK 做覆盖安装，见[签名发布](preview-release.md)。普通 PR 的绿色检查只证明 x86_64 运行结果和 ARM64 产物检查通过，真机验收单独记录。

## Agent 与长会话

完整 JVM 测试后执行 `python3 -B tools/agent_evals.py`。CI 将[十类离线场景](../evals/README.md)的结果写入构建摘要。场景必须有实际执行记录，不能用跳过代替通过。

### 重现历史与搜索基准

定时和手动触发的 CI 会重新执行 app 单元测试，并在构建摘要和 `quality.json` 中记录搜索回填时间与各组 P50、P95。漏跑或结果不完整会导致检查失败。普通推送和 PR 保留功能断言，不用共享运行器上的单次耗时判定回归。

在同一台机器、相近负载下运行。设置环境变量后加 `--rerun` 让测试任务忽略已有结果。此命令会覆盖 app 的完整 JVM 报告，单独比较性能时使用。

```bash
ANDMX_BENCHMARK=1 ./gradlew :app:testDebugUnitTest --rerun --tests com.andmx.data.HistorySearchTest.searchBenchmark
grep AndMXBenchmark app/build/test-results/testDebugUnitTest/TEST-com.andmx.data.HistorySearchTest.xml
```

基准使用 API 34 的 Robolectric 原生 SQLite 和实际 Room DAO。历史场景比较 1,000 条消息全量读取与 80 条首屏加一条探测记录。搜索场景生成 1,000 个会话，每个会话 100 条 512 字符的重复 ASCII 文本。每组预热一次后执行 20 次，输出 P50/P95 微秒值，另列索引回填耗时（毫秒）。`miss` 表示所有会话均未命中，`hit` 表示每个会话的最新消息都命中。它们衡量数据读取成本，不含首屏布局、帧率或真实设备功耗。

### 检查行为与资源

- Room 28 使用 FTS4 索引相邻字符，查询后再精确核对正文。单字符查询、最近创建的 6 个会话中至少 4 个末条正文命中、候选超过 1,024 条时按会话查找。尚未回填及超过 8,192 个 UTF-16 单元的消息也参与匹配。覆盖安装测试在升级后核对原消息、搜索和分页结果。
- 历史按消息 ID 向前读取，跳转到更早的命中或恢复上次位置时继续加载。工具输出超过 4,096 字符时先取预览，展开或复制日志再读取正文。模型回放独立于界面分页。
- 用 smoke 组验证搜索结果能跳转到首屏之外的折叠过程。用 arm64 组在空白专用模拟器上验证离线启动、挂载和磁盘保留。执行后用 `adb -s <序列号> logcat -d -s AndMXAlpine:I` 查看首次安装、冷启动和复用的耗时。比较启动时使用含 readyMs 且不含 commandMs 的记录，避免把命令耗时重复计入启动。
- 同进程、同工作区的 Write、Edit、apply_patch、Bash 和 git 调用排队。排队结束时再次校验任务绑定。跨进程改动和已脱离工具调用的后台命令不受这把锁控制，仍需通过重新读取和补丁前置条件识别冲突。

### 对比 Alpine 启动时间

新装时直接写入预置 Alpine 文件的稀疏磁盘模板。首次启动会校正文件属主，后续启动通过绑定挂载使用当前版本的运行时代理。已有安装保留原磁盘，旧版创建但尚未初始化的空盘仍可使用引导包里的 `payload.tgz`。为保留这条兼容路径，ARM64 包中同时包含压缩模板和原始安装包。

用同一版本的应用分别打包旧、新引导资源，在同一台空白 ARM64 模拟器上按旧、新、新、旧的顺序测量。每轮都从空白应用数据开始，分别在两个独立进程里执行一次 `AlpineRuntimeTest#offlineCheckCompletes`。第一次记录 `first-install`，第二次记录 `cold`。每次取启动日志的 `totalMs`，它包含准备资源、创建进程和等待系统就绪的时间。仅在可丢弃的测试环境执行清空数据操作。
