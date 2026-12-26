import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import vm from "node:vm";
import { WorkflowRunner, type RunnerBridge } from "./src/android-runner";
import { nodeRealm } from "./src/node-realm";

const page: any = { performance, TextDecoder, TextEncoder, URL, setTimeout, clearTimeout };
vm.runInNewContext(
  readFileSync(resolve(__dirname, "../../../app/src/main/assets/dwf/analyzer.js"), "utf8"),
  page,
);
export const analyzer = page.__DWF;

export async function run(script: string, options: any = {}) {
  const prepared = analyzer.prepare(script);
  assert.equal(prepared.ok, true, JSON.stringify(prepared.diagnostics));
  const events: string[] = [];
  const asks: any[] = [];
  let journal: any;
  let resolveRun!: (value: any) => void;
  const done = new Promise<any>((resolve) => {
    resolveRun = resolve;
  });
  const id = "probe";
  let active = 0,
    peak = 0,
    repairs = 0;
  const bridge: RunnerBridge = {
    saveJournal(_, json) {
      journal = JSON.parse(json);
    },
    emit(_, json) {
      const event = JSON.parse(json);
      events.push(event.type);
      if (event.type === "hole-opened" && options.hole)
        queueMicrotask(() => {
          runner.fillHole(
            id,
            JSON.stringify({
              siteId: event.siteId,
              code: options.hole.code,
              script: { text: script, hash: "filled" },
            }),
          );
        });
    },
    createActor() {},
    actorMessageCount() {
      return asks.length;
    },
    startAsk(_, requestId, json) {
      const request = JSON.parse(json);
      asks.push(request);
      peak = Math.max(peak, ++active);
      setTimeout(() => {
        active--;
        const failure = options.driver?.asks[request.siteId]?.();
        const result = failure
          ? { kind: "fail", error: failure.error.message }
          : request.typed
            ? { kind: "submit", value: {} }
            : { kind: "text", value: "ok" };
        runner.askResult(requestId, JSON.stringify(result));
      }, 1);
    },
    continueAsk(requestId) {
      repairs++;
      queueMicrotask(() =>
        runner.askResult(requestId, JSON.stringify({ kind: "submit", value: { value: "repaired" } })),
      );
    },
    cancelAsk() {},
    worldRead(requestId, op, args) {
      const value = options.worldReads?.(op, JSON.parse(args));
      queueMicrotask(() => runner.worldResult(requestId, true, JSON.stringify(value ?? "")));
    },
    publishArtifact() {
      throw new Error("Unexpected publish");
    },
    settled(_, json) {
      resolveRun(JSON.parse(json));
    },
    snippetSettled() {
      throw new Error("Unexpected snippet");
    },
    log() {},
  };
  const runner = new WorkflowRunner({ bridge, createRealm: async () => nodeRealm() });
  await runner.start(
    JSON.stringify({
      runId: id,
      lowered: prepared.lowered.code,
      askSpecs: prepared.askSpecs,
      cwd: "/project",
      scriptText: script,
      caps: { maxConcurrency: options.limit ?? 2 },
      timeoutMs: 8000,
    }),
  );
  const settlement = await done;
  return { settlement, events, asks, journal, peak, repairs };
}

if (process.argv[1]?.endsWith("/probe.cjs")) {
  run("const reviewer=agent('reviewer'); log('start'); return await reviewer.ask('review');").then(
    (result) => {
      assert.equal(result.settlement.artifact, "ok");
      assert.deepEqual(result.events, [
        "run-started",
        "actor-created",
        "log",
        "node-queued",
        "node-dispatched",
        "node-settled",
        "run-settled",
      ]);
      assert.equal(result.asks[0].instructions, "review");
      assert.equal(result.journal.nodes[0][1][0][1].status, "completed");
      console.log("Workflow protocol passed");
    },
  );
}
