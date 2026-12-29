<div align="center">
  <h1>AndMX</h1>
  <p><img src="app/src/main/res/drawable-nodpi/andmx_block_m_mascot.webp" width="104" alt="AndMX 积木 M 图标"></p>
  <p><a href="https://github.com/shiaho777/andmx/actions/workflows/ci.yml"><img src="https://github.com/shiaho777/andmx/actions/workflows/ci.yml/badge.svg?branch=main" alt="查看 AndMX 主分支的最新 CI 构建"></a></p>
  <p><strong>AndMX 是一个独立的 Agent 项目，目标是在 Android 本地打造最强大的编程 Agent。</strong></p>
  <p>接入你选择的模型，Agent 就能在设备上读写项目文件、运行命令、构建应用并执行测试。你可以在同一任务中查看改动和验证结果。</p>
  <p><a href="#安装与快速开始">安装与快速开始</a> · <a href="#界面截图">界面截图</a> · <a href="README.md">English</a></p>
</div>

## 支持设备

AndMX 支持 **Android 8.0（API 26）及以上**。ARM64 APK 的目标 API 为 34，内置 Android Linux Runtime、Alpine 内核和基础系统，首次启动可离线完成。Agent 在内置环境中访问挂载到 `/root/project` 的项目。

## 界面截图

下列离线引导截图来自 ARM64 Android 模拟器上的 签名预览候选包。

<p align="center">
  <a href="static/screenshot/quick-start.webp"><img width="232" src="static/screenshot/quick-start.webp" alt="提供离线样例和模型配置入口的快速入门"></a>
  <a href="static/screenshot/sample-approval.webp"><img width="232" src="static/screenshot/sample-approval.webp" alt="应用私有样例等待编辑审批"></a>
  <a href="static/screenshot/sample-diff.webp"><img width="232" src="static/screenshot/sample-diff.webp" alt="样例改动写入后的逐行差异"></a>
</p>

下方的工作台截图来自 `main` 上的 [`509d1e2`](https://github.com/shiaho777/andmx/commit/509d1e206c30c6310f7c61dab87fdf45bb19c966)，运行于 Android 15 模拟器。示例任务使用演示模型和样例项目。点击图片可查看原尺寸。

**从发出任务到审阅结果。** 这组截图展示了需要审批的任务。新任务默认使用完全访问权限。

<p align="center">
  <a href="static/screenshot/conversation.webp"><img width="232" src="static/screenshot/conversation.webp" alt="已完成的对话任务，显示消息、工具调用组与文件改动"></a>
  <a href="static/screenshot/edit-approval.webp"><img width="232" src="static/screenshot/edit-approval.webp" alt="编辑审批面板，显示拟议改动与仅本次允许操作"></a>
  <a href="static/screenshot/file-diff.webp"><img width="232" src="static/screenshot/file-diff.webp" alt="已应用的文件差异，带行号和单独还原入口"></a>
</p>

<details>
<summary>新任务、项目和模型选择、侧栏与任务搜索</summary>

<p align="center">
  <a href="static/screenshot/new-task.webp"><img width="232" src="static/screenshot/new-task.webp" alt="新任务页，包含项目和模型选择、工具快捷入口"></a>
  <a href="static/screenshot/project-picker.webp"><img width="232" src="static/screenshot/project-picker.webp" alt="项目选择菜单，提供本地文件夹与远程连接入口"></a>
  <a href="static/screenshot/model-menu.webp"><img width="232" src="static/screenshot/model-menu.webp" alt="模型选择菜单，显示两个演示模型和模型管理入口"></a>
  <a href="static/screenshot/sidebar.webp"><img width="232" src="static/screenshot/sidebar.webp" alt="任务侧栏，显示常用操作与历史任务"></a>
  <a href="static/screenshot/task-search.webp"><img width="232" src="static/screenshot/task-search.webp" alt="侧栏任务搜索，显示命中历史任务正文的结果"></a>
  <a href="static/screenshot/message-match.webp"><img width="232" src="static/screenshot/message-match.webp" alt="任务内搜索跳转到原本折叠的过程记录"></a>
</p>

</details>

<details>
<summary>命令确认、执行输出、还原确认与文件浏览</summary>

<p align="center">
  <a href="static/screenshot/command-approval.webp"><img width="232" src="static/screenshot/command-approval.webp" alt="命令执行审批，显示完整 Shell 命令和单次授权入口"></a>
  <a href="static/screenshot/tool-output.webp"><img width="232" src="static/screenshot/tool-output.webp" alt="展开的工具结果，显示命令输出、耗时与退出码"></a>
  <a href="static/screenshot/revert-confirmation.webp"><img width="232" src="static/screenshot/revert-confirmation.webp" alt="还原单个文件前显示的确认面板"></a>
  <a href="static/screenshot/file-browser.webp"><img width="232" src="static/screenshot/file-browser.webp" alt="显示样例文档的工作区文件浏览器"></a>
</p>

</details>

<details>
<summary>模型管理、命令搜索、浏览器、设置与深色外观</summary>

<p align="center">
  <a href="static/screenshot/models.webp"><img width="232" src="static/screenshot/models.webp" alt="模型设置中已配置的演示供应商"></a>
  <a href="static/screenshot/settings.webp"><img width="232" src="static/screenshot/settings.webp" alt="应用设置中的 Agent、扩展与工作区分类"></a>
  <a href="static/screenshot/command-search.webp"><img width="232" src="static/screenshot/command-search.webp" alt="从侧栏打开的命令搜索，集中查找应用操作"></a>
  <a href="static/screenshot/browser.webp"><img width="232" src="static/screenshot/browser.webp" alt="AndMX 内置浏览器打开了项目 README"></a>
  <a href="static/screenshot/dark.webp"><img width="232" src="static/screenshot/dark.webp" alt="深色外观下的 AndMX 任务时间线"></a>
</p>

</details>

## 能做什么

| 场景 | 在 AndMX 中怎么做 |
| --- | --- |
| **操作项目** | 选择本地目录，用 `@` 引用文件，浏览工作区，调用文件编辑和 Git 工具。在 ARM64 设备上，Agent 可通过内置 Linux Shell 执行命令。 |
| **控制工具执行** | 新任务默认使用**完全访问权限**。Agent 可以直接修改或删除文件、执行命令和联网。项目中明确设置的拒绝和询问规则仍然有效。 |
| **审阅工作结果** | 展开工具卡片查看输入和输出，包括 Shell 命令的退出码。通过**文件改动**逐行审阅差异，并在确认后还原已跟踪的改动。 |
| **接着之前的任务做** | 从侧栏搜索任务标题和正文，跳转到折叠过程里的命中项。重新打开任务可接着上次位置阅读。 |
| **接入模型和工具** | 通过 OpenAI Chat Completions、OpenAI Responses 或 Anthropic Messages 接入供应商或可访问的自托管端点。在「扩展」中配置 MCP、技能和插件，在「工作环境 → 工具与权限 → 展开高级选项」中配置 Android Use。动态工作流工具默认关闭，可在「自动化 → 展开高级选项 → 实验功能」中开启。 |

功能需求和已知问题见 [Issue 列表](https://github.com/shiaho777/andmx/issues)。

## 安装与快速开始

首次安装后可以选择 **体验离线样例**，实际完成拒绝、批准、查看差异和还原。选择 **配置模型并试用真实文件** 时，可以导入一个不超过 32 KB 的 UTF-8 文本文件。确认模型端点后发送内容，审阅通过后可以用 Android 文件选择器另存副本。**设置 → 关于与更多 → 快速入门** 可随时重新打开这两个入口。

**设置 → 工作环境 → 工具与权限 → 隐私与权限** 集中显示授权状态和数据去向。**设置 → 关于与更多 → 关于** 提供项目文档和 GitHub 反馈入口。可在**关于与更多 → 用量与诊断**中预览并复制诊断信息。[隐私声明](PRIVACY.md)

[发布流程](docs/preview-release.md) · [变更记录](CHANGELOG.md) · [第三方组件与授权](THIRD_PARTY.md)

从源码构建需要 JDK 21、Android SDK 36、Build-Tools 35.0.0、NDK 27.0.12077973 和 28.2.13676358、CMake 3.22.1、Python 3.9+、Go 1.24+ 和 `mke2fs`。将 `ANDROID_HOME` 设为 SDK 路径。构建时会校验并内置固定版本的 Linux 组件。

```bash
python3 -m venv .venv
.venv/bin/pip install -r linux-runtime/tools/requirements.txt
./gradlew :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。[发布流程](docs/preview-release.md)

1. 在**设置 → 模型设置 → 添加供应商**中选择协议，填写 API 地址和所需密钥。拉取模型列表或手动填写模型 ID，然后保存。
2. 在**新建任务**中选模型和项目文件夹。打开本地项目时，Android 可能会要求授予所有文件访问权限。
3. 先试一个小任务，例如“读取 `README.md`，列出本地验证步骤”。如果想先看计划，发送 `/plan` 进入计划模式。
4. 请只在信任的项目中运行任务。执行后从任务里的**文件改动**打开实际差异。

### 内置 Alpine Linux

在任务中让 Agent 执行命令。你可以在对话里查看审批请求和命令输出。安装到 Alpine 的软件保留在虚拟磁盘上。额外安装软件包需要访问软件源。切换挂载项目或网络模式前，先关闭还在运行的 Linux 进程。

### 哪些数据会离开设备

工作区工具和 Alpine 虚拟机在设备上运行。模型调用会把提示词及任务所需的上下文发给你配置的供应商，其中可能包含文件片段和工具输出。网页和 MCP 工具也可能访问各自的端点。Android Use 使用录屏与无障碍权限来读取画面和操作界面。[应用权限声明](app/src/main/AndroidManifest.xml)

## 贡献与反馈

- 报告问题时请附应用版本、Android 版本、构建类型、复现步骤、预期和实际结果。可在**设置 → 关于与更多 → 用量与诊断 → 预览并复制诊断信息**获取版本和设备信息。提交截图或日志前请移除密钥和隐私内容。[提交 Issue](https://github.com/shiaho777/andmx/issues/new)
- 欢迎贡献 Android 界面、模型适配、工具行为、测试和文档。PR 需关联 Issue、以 `main` 为目标，并通过 `CI / build` 才能合并。[贡献指南](CONTRIBUTING.md)

<details>
<summary>源码结构与本地测试</summary>

| 位置 | 职责 |
| --- | --- |
| [`ui2/`](app/src/main/java/com/andmx/ui2) | Jetpack Compose 工作台、历史任务和设置 |
| [`core:model`](core/model)、[`core:llm`](core/llm) | 消息模型、序列化、服务商协议与流式解析 |
| [`core:agent`](core/agent) | 工具注册、调度、超时与回合状态 |
| [`agent/`](app/src/main/java/com/andmx/agent)、[`llm/`](app/src/main/java/com/andmx/llm) | Agent 循环、权限检查、网络请求和 Android 附件 |
| [`exec/`](app/src/main/java/com/andmx/exec)、[`cpp/`](app/src/main/cpp) | 进程执行、Alpine 接入和 PTY 桥接 |
| [`data/`](app/src/main/java/com/andmx/data)、[`workspace/`](app/src/main/java/com/andmx/workspace)、[`core:diff`](core/diff) | Room 持久化、项目文件、改动跟踪和差异数据 |
| [`app/src/test/`](app/src/test)、[`app/src/androidTest/`](app/src/androidTest) | 单元测试与设备仪器测试 |

```bash
./gradlew :core:model:test :core:llm:test :core:agent:test :core:diff:test :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

在 x86_64 测试模拟器上运行仪器测试时，给第二条命令加 `-PtestAbi=x86_64`。[质量门禁、设备分组与升级验证](docs/quality.md) · [Agent 场景评测](evals/README.md) · [架构与测试](docs/architecture.md) · [CI 工作流](.github/workflows/ci.yml) · [Agent 说明](AGENTS.md)

</details>

## 跨设备协作

在聊天中输入 `/coordinate` 打开协作看板，选择项目和执行模型、复用分工并审批远端请求。任务进行中可以用 `/btw 问题` 单独提问，用 `/rules` 管理长期有效的任务约定。[任务约定与协作看板](docs/collaboration.md)

[工作台与启动救援](docs/workspace-recovery.md) 介绍了如何保存交付文件、按项目筛选审批、批量导入 MCP 配置，以及在 Alpine 启动失败后进行离线自检。

[移动工作台使用指南](docs/mobile-workbench.md) 介绍全屏编辑、离线语音预览、回答卡片、资源分级和 Android Use 接管。

## 许可与致谢

除另有标注外，AndMX 自有代码采用 [Apache License 2.0](LICENSE)。随应用提供的组件适用各自的许可。[第三方组件与授权](THIRD_PARTY.md)
