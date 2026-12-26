# Privacy and permissions

App settings → **Privacy and permissions** describes data destinations and shows Android authorization status. The core workbench works without an AndMX account.

| Action | Data and destination |
| --- | --- |
| Try the offline sample | The script and sample file stay in AndMX’s app-private storage. There are no model requests, Android permission prompts, or workbench history entries for the sample. |
| Try your file | Android grants access to the selected UTF-8 file. AndMX keeps a private draft and sends its text and your editing instruction to the selected model endpoint after you confirm. The provider processes requests under its own terms. You can save an approved result to a new file through Android’s document picker. |
| Work in a project | AndMX stores conversation and approval history on the device. Normal tasks may send messages, attachments, selected file contents, or tool results to your configured model endpoint. Connections to remote workspaces use the remote hosts you configure. |
| Use MCP, a plugin, or the browser | MCP servers receive arguments for their tools. Browsing connects to the sites you visit. Browser or plugin output used in a model task may be included in model requests. You can disable servers and plugins in Settings. |
| Check for updates | The GitHub release channels connect to GitHub for release metadata and, when you request a download, an APK. These requests use no model credentials. Turn off automatic checks in **App updates**. |
| Report an issue | AndMX shows diagnostic text before you copy it. The text includes the app version, package, build, Android version, API level, current network availability and recent Alpine startup timings. It omits network identifiers, commands and project paths. You decide what to post on GitHub. |

The first-task drafts live in Android’s no-backup storage. Importing a different file replaces the previous draft for that experience. The normal workbench database and model-settings file are excluded from Android backup and device transfer. Other app data follows the app’s [backup rules](app/src/main/res/xml/data_extraction_rules.xml). Removing app data removes private drafts and local history. Exported files remain at their selected destination.

| Permission | Why it may be requested |
| --- | --- |
| Workspace file access | Direct access to shared-storage project paths. The first-task document picker grants access to the selected file without broad storage permission. |
| SSH and external agents | Verify the server key with the host administrator before trusting it. AndMX stores SSH profiles in private preferences. Passwords and private-key passphrases are stored separately from the profile JSON and encrypted using an Android Keystore key. The SSH and selected-project preferences are excluded from cloud backup and device transfer. If the key is unavailable, saved credentials cannot be read. Collaboration cards are kept in private, non-backed-up storage. When you prepare a remote session, AndMX runs a Python helper and the selected ACP adapter under the SSH account. Task text is sent after confirmation. Remote state, output, approvals and worktrees can remain under ~/.andmx/collaboration after local removal. Remote models and tools follow the host’s own privacy and permission settings. |
| Microphone | Offline Whisper processes audio on your device. System speech recognition may use your system provider’s network service. A configured transcription provider can receive audio when selected. Temporary text previews stay out of your conversation. Check the final text before sending. |
| Drafts and self-checks | The app retains up to 20 text drafts on the device, each limited to 100,000 UTF-16 code units. Attachment references are temporary. Android Use self-checks use dedicated test controls. Self-check screenshots are processed in memory and are never sent to the model. |
| Accessibility and screen capture | Android Use can interact with on-screen UI and capture the screen after Android authorization. Captured images can become task/tool output. The input tool hides text in new argument previews and acknowledgements. This does not remove text from your prompt or later screenshots. When accessibility is connected, AndMX checks the active window for sensitive controls. Screens using custom drawings may not identify these controls. Locking the display stops capture. Android lets you revoke accessibility access and stop screen sharing. |
| Notifications | Task completion and foreground activity notices. |
| App installation | Android’s installer handles signed app updates and project APK installation. It requires user interaction and, when applicable, permission for this source. |

[中文快速开始](README.zh-CN.md) · [Report a privacy issue](https://github.com/shiaho777/andmx/issues)
