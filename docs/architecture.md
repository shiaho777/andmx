# AndMX 架构与测试

## 代码放在哪里

| 模块 | 维护内容 | 项目依赖 |
| --- | --- | --- |
| [core:model](../core/model/src/main/kotlin/com/andmx/llm) | 消息、流事件、用量、模型和推理配置 | 无 |
| [core:llm](../core/llm/src/main/kotlin/com/andmx/llm/wire) | OpenAI、Responses、Anthropic 请求编码与响应解析 | core:model |
| [core:agent](../core/agent/src/main/kotlin/com/andmx/agent) | 工具契约、注册表、调度器、超时、回合状态、上下文估算和定时规则 | core:model |
| [core:diff](../core/diff/src/main/kotlin/com/andmx/diff) | 补丁规划、文件批次提交与补偿、差异解析 | 无 |
| [app](../app/src/main/java/com/andmx) | Compose、Room、Android 服务、网络与设备适配、Agent 执行循环 | 上述四个模块 |

四个 core 模块都使用 Kotlin/JVM，保留原有包名。新协议先在 core:llm 加入请求和流式响应样例。设备文件访问由 app 提供读取和写入函数，core:diff 只处理文件内容和提交顺序。Android 端的 agent、data、exec、llm、mcp、workspace 代码由 `:app:checkRuntimeDependencies` 检查直接指向 ui 或 ui2 的包引用。该检查在 preBuild 执行。

## 一次对话如何运行

[ChatModule](../app/src/main/java/com/andmx/ui2/chat/ChatModule.kt) 在应用作用域提供仓库和工作区依赖。Hilt 为界面注入 ChatViewModel，为定时唤醒按需提供同一个 ChatController。关闭界面会解注册该页面的队列，不会取消其它会话的任务。

1. [MessageQueue](../app/src/main/java/com/andmx/ui2/chat/MessageQueue.kt) 串行保存待发输入。切换会话时保留各自的暂停状态和引用草稿。进程恢复后，有中断标记的任务先由用户核对。
2. [TurnExecutor](../app/src/main/java/com/andmx/ui2/chat/TurnExecutor.kt) 通过 SessionControl 为同一会话保留一个活动 Job。AutomationScheduler 负责查找到期任务，实际执行时才领取运行记录。WorkspaceCoordinator 在进入执行前校验项目和工作树。
3. AgentFactory 创建主代理和子代理。工具定义和调用索引来自同一份 [ToolRegistry](../core/agent/src/main/kotlin/com/andmx/agent/ToolRegistry.kt) 快照。重名时先注册者优先，动态工具无法覆盖内置工具。新增工具时同时检查可见性、审批、超时和子代理可用范围。
4. ApprovalCoordinator 处理审批，ContextManager 构建模型上下文，TurnEventProcessor 处理模型事件和工具结果，ConversationPersistence 管理历史恢复、计划和目标。CheckpointManager 执行文件回退和事件日志回退。
5. [ChatTranscript](../app/src/main/java/com/andmx/ui2/chat/ChatTranscript.kt) 将事件转换成当前页面的消息、工具输出、重试和计时状态。SessionManager 按活跃度和保护条件回收缓存。

## 失败与取消

普通发送和重新生成共享回合收集逻辑。没有成功结束事件时按失败处理，失败后的结束事件不能覆盖失败。用户取消记录为 `cancelled`。Room 检测到尚未接收的输入、未完成的工具或者未确认的文件变更时会优先记录 `interrupted`。定时任务只在本次运行成功且会话为 `completed` 时累计运行次数。

可恢复的非关键操作使用 `attempt`，取消异常继续传播。工具自己的超时由 ToolTimeout 转成超时结果，外层超时继续交给调用方。持久化和审批失败需要单独处理，避免以默认成功值继续执行。

## 本地验证

只改协议、调度或补丁时可单独运行相应模块的测试。下面的命令覆盖全部 JVM 测试，与 CI 的单元测试范围一致。

```bash
./gradlew :core:model:test :core:llm:test :core:agent:test :core:diff:test :app:testDebugUnitTest
```

更改依赖注入、进程生命周期、队列或工作区后，另行运行设备用例。ARM64 模拟器使用默认 ABI，x86_64 模拟器加上 `-PtestAbi=x86_64`。

```bash
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.andmx.TaskComposerTest,com.andmx.WorkspaceFeaturesTest,com.andmx.AndroidLifecycleTest
```
