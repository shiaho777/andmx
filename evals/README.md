# Agent 场景验收

在仓库根目录运行下面两条命令。第一条执行 app 的完整 JVM 测试，第二条按[场景清单](scenarios.json)核对结果。已有同一版本的完整测试报告时，只需执行第二条。

```bash
./gradlew :app:testDebugUnitTest
python3 -B tools/agent_evals.py
```

打开 `build/quality/agent-evals.md` 查看通过数和每组耗时。需要定位具体断言时，查看同目录的 `agent-evals.json` 和 `app/build/reports/tests/testDebugUnitTest/index.html`。CI 的 quality 任务使用同一个入口，缺失、跳过、失败和报错都会阻止通过。

## 如何理解结果

每个场景在清单中列出初始状态、任务、验收条件和测试方法。测试在临时目录或隔离数据库内创建输入并检查最终状态。修改场景时同步更新测试和清单。相同的测试不能出现两份结果。

- `bug-fix` 使用脚本模型驱动真实 AgentEngine 和文件工具。测试检查文件内容、最终回答、三次工具调用及四次模型请求。
- `context` 检查长会话的分批摘要、失败、取消、重启回放和工具配对。
- `multi-agent` 让两个读取者处理同一文件，覆盖文件大小和修改时间均未变化的冲突，以及等待者取消和不同项目并发。
- 其他场景覆盖工具、文件恢复和 Android 数据层的确定性行为。Git 使用固定状态输出，Shell 使用受控命令结果。Android 数据层使用 Robolectric 原生 SQLite。Alpine 和 SSH 的真实执行另见[设备验收](../docs/quality.md)。

通过率只表示本次离线场景通过比例。耗时为各场景所引用测试的 JUnit 时间之和，包含本地夹具开销。该报告没有访问在线模型，无法推算真实模型的一次解决率、计费 Token 或生产请求延迟。
