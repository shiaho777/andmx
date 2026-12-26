export interface CellRealm {
  readonly global: Record<string, unknown>;
  evaluate(code: string, filename: string): unknown;
  close?(): void;
}

export interface CellPort {
  post(line: string): void;
  onLine(handler: (line: string) => void): void;
}

export interface ChildPayload {
  lowered: string;
  run: { id: string; resumedFrom?: string };
  args?: Record<string, unknown>;
}

function boot(send: (line: string) => void, input: string) {
  "use strict";
  const payload = JSON.parse(input);
  const pending = new Map<number, { resolve(value: unknown): void; reject(error: unknown): void }>();
  const clock = Date;
  const disabled = () => {
    throw new Error("Non-deterministic time and randomness are disabled in workflows");
  };
  const safeDate = new Proxy(clock, {
    apply: disabled,
    construct(target, args) {
      if (!args.length) return disabled();
      return Reflect.construct(target, args);
    },
  });
  clock.now = disabled;
  clock.prototype.constructor = safeDate;
  globalThis.Date = safeDate;
  Math.random = disabled;
  let seq = 0;
  let done = false;
  const post = (data: unknown) => {
    const line = JSON.stringify(data);
    try {
      send(line);
    } catch {
      throw new Error("Workflow channel failed");
    }
  };
  const fail = (e: any) => {
    if (done) return;
    done = true;
    post({
      kind: "complete",
      ok: false,
      error: {
        name: String(e?.name ?? "Error"),
        message: String(e?.message ?? e),
        stack: String(e?.stack ?? ""),
      },
    });
  };
  const request = (type: string, siteId: string, details: object) =>
    new Promise((resolve, reject) => {
      if (done) return reject(new Error("Workflow has stopped"));
      const id = ++seq;
      pending.set(id, { resolve, reject });
      try {
        post({ kind: "request", id, type, siteId, ...details });
      } catch (e) {
        pending.delete(id);
        reject(e);
      }
    });
  const host = Object.freeze({
    createActor(siteId: string, name?: string, persona?: unknown) {
      const localId = "a" + ++seq;
      post({ kind: "create-actor", siteId, localId, name: name ?? localId, persona });
      return localId;
    },
    ask(siteId: string, actor: string, instructions: string) {
      return request("ask", siteId, { actor, instructions });
    },
    worldRead(siteId: string, op: string, args: unknown[]) {
      return request("world-read", siteId, { op, args });
    },
    hole(siteId: string, name: string, prompt?: string) {
      return request("hole", siteId, { name, prompt });
    },
    artifact(siteId: string, op: string, args: unknown[]) {
      if (["metrics", "chart", "table"].includes(op)) {
        post({ kind: "event", type: "declare-artifact", siteId, op, args });
        return;
      }
      return request("publish-artifact", siteId, { op, args });
    },
    log(...items: unknown[]) {
      const message = items.map((x) => (typeof x === "string" ? x : JSON.stringify(x))).join(" ");
      post({ kind: "event", type: "log", message });
    },
    report(siteId: string, item: unknown, artifactId?: string) {
      post({ kind: "event", type: "report", siteId, item, artifactId });
    },
    phase(name: string) {
      post({ kind: "event", type: "phase-entered", name });
    },
  });
  const receive = (line: string) => {
    if (done) return;
    const msg = JSON.parse(line);
    const slot = pending.get(msg.id);
    if (!slot) return;
    pending.delete(msg.id);
    if (msg.ok) slot.resolve(msg.value);
    else slot.reject(Object.assign(new Error(msg.error.message), msg.error));
  };
  const check = () => {
    if (!done && !pending.size) fail(new Error("Workflow stalled without any pending requests"));
  };
  const execute = async () => {
    try {
      const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
      const fn = new AsyncFunction("__host", "args", "run", '"use strict";\n' + payload.lowered);
      const value = await fn(host, payload.args ?? {}, payload.run);
      if (!done) post({ kind: "complete", ok: true, value });
      done = true;
    } catch (e) {
      fail(e);
    }
  };
  void execute();
  return { receive, check };
}

export function startCell({
  realm,
  port,
  payload,
}: {
  realm: CellRealm;
  port: CellPort;
  payload: ChildPayload;
}): Promise<void> {
  return new Promise((resolve, reject) => {
    let closed = false;
    const init = realm.evaluate("(" + boot.toString() + ")", "workflow-cell.js") as typeof boot;
    const send = (line: string) => {
      if (closed || typeof line !== "string") return;
      queueMicrotask(() => {
        if (closed) return;
        try {
          port.post(line);
          if (JSON.parse(line).kind === "complete") {
            closed = true;
            resolve();
          }
        } catch (e) {
          closed = true;
          reject(e);
        }
      });
    };
    const { receive, check } = init(send, JSON.stringify(payload));
    const watchdog = () =>
      setTimeout(() => {
        if (!closed) check();
      }, 0);
    port.onLine((line) => {
      if (closed || !line.trim()) return;
      try {
        receive(line);
        watchdog();
      } catch (e) {
        closed = true;
        reject(e);
      }
    });
    watchdog();
  });
}
