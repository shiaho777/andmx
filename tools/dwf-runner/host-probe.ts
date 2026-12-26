import assert from "node:assert/strict";
import { WorkflowError } from "./src/host";
import { run } from "./probe";

interface Case {
  name: string;
  script: string;
  driver?: { asks: Record<string, () => { error: Error }> };
  /** world-read 的应答：`files.read` 走 `read`，`files.glob` 走 `glob`。 */
  worldReads?: (op: string, args: unknown[]) => unknown;
  /** 留白的补全体（有效脚本的 `holeBodies[siteId]`）。给出即由 poller 在留白出现时补上。 */
  hole?: { code: string };
  /** 期望的 ask 指令（子串匹配）——用来证明实参 / 留白值真的流进了子代理。 */
  expectInstructions?: string[];
  /** `RunSettlement.status` 只有 completed / errored / stopped 三种。 */
  expect: { status: "completed" | "errored"; artifact?: string; errorIncludes?: string };
  /** sequential 用例额外断言 journal 的插入顺序（并发下这个顺序本就非确定）。 */
  assertInsertionOrder?: boolean;
}

const CASES: Case[] = [
  {
    assertInsertionOrder: true,
    expect: { artifact: "ok/ok", status: "completed" },
    name: "sequential",
    script: String.raw`/* andmx-workflow
description: 串行两 ask
*/
const red = agent('赤霄', { system: '你是红方' });
const black = agent('玄弈', { system: '你是黑方' });
log('开局');
const move = await red.ask('给出红方走法');
const reply = await black.ask('给出黑方走法');
return move + '/' + reply;
`,
  },
  {
    expect: { artifact: "ok|ok|ok", status: "completed" },
    name: "fanout",
    script: String.raw`/* andmx-workflow
description: 并发扇出
*/
const workers = [agent('甲'), agent('乙'), agent('丙')];
log('并发开始');
const answers = await Promise.all(workers.map((worker, index) => worker.ask('第 ' + index + ' 题')));
return answers.join('|');
`,
  },
  {
    driver: {
      asks: {
        "ask#1": () => ({
          error: new WorkflowError("ProviderError", "模型挂了"),
          type: "fail",
        }),
      },
    },
    expect: { errorIncludes: "模型挂了", status: "errored" },
    name: "errored",
    script: String.raw`/* andmx-workflow
description: ask 被拒绝
*/
const solo = agent('甲');
const answer = await solo.ask('这一问会失败');
return answer;
`,
  },
  {
    expect: { artifact: "ok", status: "completed" },
    expectInstructions: ["内容:A|2"],
    name: "worldread",
    worldReads: (op) => (op === "read" ? "内容:A" : ["a.ts", "b.ts"]),
    script: String.raw`/* andmx-workflow
description: 世界读取
*/
const a = agent('甲');
const text = await files.read('notes.md');
const hits = await files.glob('src/*.ts');
log('读完');
const answer = await a.ask('汇总 ' + text + '|' + hits.length);
return answer;
`,
  },
  {
    expect: { artifact: "ok", status: "completed" },
    expectInstructions: ["补好的值"],
    hole: { code: String.raw`(async () => { return "补好的值"; })` },
    name: "hole",
    script: String.raw`/* andmx-workflow
description: 留白补全
*/
const a = agent('甲');
const extra = await hole<string>('补充规则', '需要补一段规则');
const answer = await a.ask('结论：' + extra);
return answer;
`,
  },
];

async function checkHost() {
  for (const spec of CASES) {
    const { settlement, asks, journal, peak } = await run(spec.script, spec);
    assert.equal(settlement.status, spec.expect.status, spec.name);
    assert.equal(journal.runs[0].status, settlement.status);
    if (spec.expect.errorIncludes) assert.ok(settlement.error.message.includes(spec.expect.errorIncludes));
    else assert.equal(settlement.artifact, spec.expect.artifact);
    for (const text of spec.expectInstructions ?? [])
      assert.ok(asks.some((a) => a.instructions.includes(text)));
    if (spec.name === "fanout") assert.equal(peak, 2);
    if (spec.assertInsertionOrder)
      assert.deepEqual(
        asks.map((a) => a.siteId),
        ["ask#1", "ask#2"],
      );
    const nodes = journal.nodes[0][1].map((pair: any[]) => pair[1]);
    assert.ok(nodes.length);
    assert.ok(nodes.every((node: any) => node.status === "completed" || node.status === "failed"));
  }
  const repair = await run("const a=agent('writer'); return await a.ask<{value:string}>('give a value');");
  assert.deepEqual(repair.settlement.artifact, { value: "repaired" });
  assert.equal(repair.repairs, 1);
  const serial = await run("const a=agent('a');return Promise.all([a.ask('one'),a.ask('two')]);");
  assert.equal(serial.peak, 1);
  const fill = await run("const prefix='A'; return await hole<string>('todo');", {
    hole: { code: "async () => prefix + 'B'" },
  });
  assert.equal(fill.settlement.artifact, "AB");
  console.log("Workflow scheduling, journal, errors, repairs and holes passed");
}
void checkHost();
