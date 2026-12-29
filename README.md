<div align="center">
  <h1>AndMX</h1>
  <p><img src="app/src/main/res/drawable-nodpi/andmx_block_m_mascot.webp" width="104" alt="AndMX Block M icon"></p>
  <p><a href="https://github.com/shiaho777/andmx/actions/workflows/ci.yml"><img src="https://github.com/shiaho777/andmx/actions/workflows/ci.yml/badge.svg?branch=main" alt="View the latest AndMX CI build on main"></a></p>
  <p><strong>AndMX is an independent agent project. Our goal is to build the most capable coding agent for local work on Android.</strong></p>
  <p>Connect your preferred model. The agent can edit project files, run commands, build apps, and test changes on your device. Review the diff and test results in the same task.</p>
  <p><a href="#install-and-get-started">Install and get started</a> · <a href="#screenshots">Screenshots</a> · <a href="README.zh-CN.md">简体中文</a></p>
</div>

## Supported devices

AndMX runs on **Android 8.0 (API 26) and later**. The ARM64 APK targets API 34 and includes Android Linux Runtime and the Alpine base system. The first boot works offline. The Agent accesses the selected project at `/root/project`.

## Screenshots

The offline walkthrough below was captured from the signed preview candidate on an ARM64 Android emulator.

<p align="center">
  <a href="static/screenshot/quick-start.webp"><img width="232" src="static/screenshot/quick-start.webp" alt="Quick start with offline and model setup options"></a>
  <a href="static/screenshot/sample-approval.webp"><img width="232" src="static/screenshot/sample-approval.webp" alt="Private local sample waiting for edit approval"></a>
  <a href="static/screenshot/sample-diff.webp"><img width="232" src="static/screenshot/sample-diff.webp" alt="The applied sample edit with a line-by-line diff"></a>
</p>

The workbench screenshots below show the Android 15 build from `main` at [`509d1e2`](https://github.com/shiaho777/andmx/commit/509d1e206c30c6310f7c61dab87fdf45bb19c966). The task uses a demo model and a sample project. Select any image to open it at full size.

**One task, from request to review.** These screenshots show a task that required approval. New tasks default to full access.

<p align="center">
  <a href="static/screenshot/conversation.webp"><img width="232" src="static/screenshot/conversation.webp" alt="Completed AndMX task with messages, a tool group and changed files"></a>
  <a href="static/screenshot/edit-approval.webp"><img width="232" src="static/screenshot/edit-approval.webp" alt="Edit approval with the proposed line change and an Allow once action"></a>
  <a href="static/screenshot/file-diff.webp"><img width="232" src="static/screenshot/file-diff.webp" alt="Applied file diff with line numbers and a dedicated revert action"></a>
</p>

<details>
<summary>New task, project and model pickers, sidebar and task search</summary>

<p align="center">
  <a href="static/screenshot/new-task.webp"><img width="232" src="static/screenshot/new-task.webp" alt="New task with project selection, model controls and tool shortcuts"></a>
  <a href="static/screenshot/project-picker.webp"><img width="232" src="static/screenshot/project-picker.webp" alt="Project picker with local folders and a remote connection entry"></a>
  <a href="static/screenshot/model-menu.webp"><img width="232" src="static/screenshot/model-menu.webp" alt="Model picker with two demo models and a Manage models entry"></a>
  <a href="static/screenshot/sidebar.webp"><img width="232" src="static/screenshot/sidebar.webp" alt="Task sidebar with task history and quick actions"></a>
  <a href="static/screenshot/task-search.webp"><img width="232" src="static/screenshot/task-search.webp" alt="Sidebar search matching text inside a previous task"></a>
  <a href="static/screenshot/message-match.webp"><img width="232" src="static/screenshot/message-match.webp" alt="Search result revealed inside a previously folded process in the conversation"></a>
</p>

</details>

<details>
<summary>Command approval, tool output, revert confirmation and files</summary>

<p align="center">
  <a href="static/screenshot/command-approval.webp"><img width="232" src="static/screenshot/command-approval.webp" alt="Command approval with its shell command and a one-time permission choice"></a>
  <a href="static/screenshot/tool-output.webp"><img width="232" src="static/screenshot/tool-output.webp" alt="Expanded tool result with command output, elapsed time and exit code"></a>
  <a href="static/screenshot/revert-confirmation.webp"><img width="232" src="static/screenshot/revert-confirmation.webp" alt="Confirmation shown before reverting an applied file edit"></a>
  <a href="static/screenshot/file-browser.webp"><img width="232" src="static/screenshot/file-browser.webp" alt="Workspace file browser showing the sample documentation files"></a>
</p>

</details>

<details>
<summary>Models, command search, browser, settings and dark appearance</summary>

<p align="center">
  <a href="static/screenshot/models.webp"><img width="232" src="static/screenshot/models.webp" alt="Models settings with the configured demo provider"></a>
  <a href="static/screenshot/settings.webp"><img width="232" src="static/screenshot/settings.webp" alt="Settings categories for the agent, extensions and workspace"></a>
  <a href="static/screenshot/command-search.webp"><img width="232" src="static/screenshot/command-search.webp" alt="Command search with actions available from the keyboard or sidebar"></a>
  <a href="static/screenshot/browser.webp"><img width="232" src="static/screenshot/browser.webp" alt="Built-in browser displaying the AndMX README"></a>
  <a href="static/screenshot/dark.webp"><img width="232" src="static/screenshot/dark.webp" alt="AndMX task timeline in dark appearance"></a>
</p>

</details>

## What you can do

| Task | How AndMX helps |
| --- | --- |
| **Work in a project** | Open a local directory, reference files with `@`, browse the workspace, and use file-editing and Git tools. On ARM64, the Agent can run commands in the built-in Linux shell. |
| **Control tool execution** | New tasks default to **full access**. The Agent can change or delete files, run commands and access the network without routine prompts. Explicit project rules to deny an action or ask first still apply. |
| **Review results** | Expand tool cards to inspect inputs and output, including the exit code for shell runs. Open **File changes** for line-by-line diffs and review tracked changes before confirming a revert. |
| **Return to a task** | Search task titles and message text from the sidebar, jump to a match inside a folded process, and pick up where you were reading when switching tasks. |
| **Choose how to connect** | Use a provider or a reachable self-hosted endpoint via OpenAI Chat Completions, OpenAI Responses, or Anthropic Messages. Manage MCP servers, skills and plugins in **Extensions**. Configure Android Use in **Environment → Tools and permissions → Show advanced options**. Dynamic workflow tools are off by default. Enable them in **Automations → Show advanced options → Experimental**. |

Track requested features and known issues in the [issue tracker](https://github.com/shiaho777/andmx/issues).

## Install and get started

On a fresh install, choose **Try the offline sample** to practice declining, approving, inspecting and restoring a local edit. Choose **Set up a model and try your own file** to import one UTF-8 text file of up to 32 KB. You confirm the selected model endpoint before sending its contents, review the proposed revision, and can save a separate copy from Android’s file picker. **Settings → About and more → Quick start** reopens both paths.

Permission status and data destinations are documented under **Settings → Environment → Tools and permissions → Privacy and permissions** and in the [privacy statement](PRIVACY.md). **Settings → About and more → About** provides project resources and a link to report issues on GitHub. Open **About and more → Usage and diagnostics** to preview and copy diagnostics.

Build from source with JDK 21, Android SDK 36, Build-Tools 35.0.0, NDK 27.0.12077973 and 28.2.13676358, CMake 3.22.1, Python 3.9+, Go 1.24+ and `mke2fs`. Set `ANDROID_HOME` to your SDK directory. The build verifies and packages pinned Linux inputs.

```bash
python3 -m venv .venv
.venv/bin/pip install -r linux-runtime/tools/requirements.txt
./gradlew :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. [Release runbook](docs/preview-release.md)

1. Open **Settings → Models → Add provider**. Choose the protocol and enter your provider’s base URL and any required API key. Fetch the model list or enter a model ID manually, then save.
2. In **New task**, select the model and choose a project folder. Android may prompt for all-files access when you open local projects.
3. Start with a small task, for example, “Read `README.md` and identify the local validation steps.” Send `/plan` to review a plan before making changes.
4. Run tasks only in projects you trust. After execution, open **File changes** in the task to review the applied diff.

### Built-in Alpine Linux

Ask the Agent to run commands in the task. You can review permission requests and inspect command output in the conversation. Alpine keeps installed packages on its virtual disk. Additional packages need access to their repositories. Close active Linux processes before switching the mounted project or network mode.

### What leaves the device

Workspace tools and the Alpine VM execute on the device. Model calls send prompts and the context needed for the task, which can include file excerpts and tool output, to your configured provider. Web and MCP tools can contact their own endpoints. Android Use needs screen-capture and accessibility permission for screen capture and interaction. [App permissions](app/src/main/AndroidManifest.xml)

## Contribute and get help

- Report bugs with the app version, Android version, build type, steps to reproduce, and expected and actual results. **Settings → About and more → Usage and diagnostics → Preview and copy diagnostics** provides the version and device details. Remove credentials and private content from reports and screenshots. [Report an issue](https://github.com/shiaho777/andmx/issues/new)
- Contributions to Android UI, model adapters, tool behavior, tests, and documentation are welcome. The repository uses Issue-linked PRs into `main` with `CI / build` as its merge gate. [Contribution guide](CONTRIBUTING.md)

<details>
<summary>Source layout and local tests</summary>

| Location | Responsibility |
| --- | --- |
| [`ui2/`](app/src/main/java/com/andmx/ui2) | Native Jetpack Compose workbench, task history and settings |
| [`core:model`](core/model), [`core:llm`](core/llm) | Provider models, serialization and streaming protocol adapters |
| [`core:agent`](core/agent) | Tool registry, scheduling, deadlines and turn state |
| [`agent/`](app/src/main/java/com/andmx/agent), [`llm/`](app/src/main/java/com/andmx/llm) | Agent loop, permission checks, network client and Android attachments |
| [`exec/`](app/src/main/java/com/andmx/exec), [`cpp/`](app/src/main/cpp) | Process execution, Alpine integration and PTY bridge |
| [`data/`](app/src/main/java/com/andmx/data), [`workspace/`](app/src/main/java/com/andmx/workspace), [`core:diff`](core/diff) | Room persistence, project files, change tracking and diff rendering data |
| [`app/src/test/`](app/src/test), [`app/src/androidTest/`](app/src/androidTest) | Unit and instrumentation tests |

```bash
./gradlew :core:model:test :core:llm:test :core:agent:test :core:diff:test :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

For an x86_64 test emulator, add `-PtestAbi=x86_64` to the instrumentation command. [Quality gates and device profiles (Chinese)](docs/quality.md) · [Agent evaluations (Chinese)](evals/README.md) · [Architecture guide (Chinese)](docs/architecture.md) · [CI workflow](.github/workflows/ci.yml) · [Agent instructions](AGENTS.md)

</details>

## Cross-device collaboration

Enter `/coordinate` in chat to assign work across projects, pick a model per local role, reuse assignments and review SSH requests. Use `/btw question` to ask a side question and `/rules` to manage task constraints. [Task and collaboration guide (Chinese)](docs/collaboration.md)

See the [workspace and recovery guide (Chinese)](docs/workspace-recovery.md) for file delivery, approval filters, MCP imports and offline Alpine checks.

[Mobile workbench guide (Chinese)](docs/mobile-workbench.md) covers the full-screen editor, local transcription previews, interactive cards, resource limits and Android Use controls.

## License and credits

Original AndMX code is licensed under the [Apache License 2.0](LICENSE) unless otherwise indicated. Bundled components retain their own terms. See the [third-party inventory](THIRD_PARTY.md).
