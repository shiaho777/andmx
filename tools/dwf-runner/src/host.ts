import { Journal, keyOf, type InstanceRef, type Row, type RunEvent } from "./journal";
import { validate } from "./validation";
export type { CellRealm } from "./cell";
export type { InstanceRef, RunEvent };
export type ActorRef = InstanceRef;
export type SessionRef = { id: string };
export type PersonaSpec = { name: string; model?: string; system?: string };
export type ActorSessionSeed = { sourceSessionId: string; messageCount: number };
export type AskStats = Record<string, unknown>;
export type AskSpec = { typed: boolean; schema?: object };
export type AskMessage = AskSpec & { instructions: string };
export type Caps = { maxConcurrency: number };
export type ImportedAskEntry = {
  inputHash: string;
  result: unknown;
  messageBoundary: number;
  stats?: AskStats;
};
export type ImportedActorCandidate = {
  persona: PersonaSpec;
  entries: ImportedAskEntry[];
  transcriptSourceSessionId: string;
  resolvedModel?: string;
};
export type ImportedWorldEntry = { kind: string; inputHash: string; result: unknown };
export type ImportedRunCache = {
  actors: Map<string, ImportedActorCandidate>;
  world: Map<string, ImportedWorldEntry[]>;
};
export type ArtifactPublishRequest = {
  op: string;
  id: string;
  version: number;
  content?: string;
  path?: string;
};
export type ArtifactVersionRecord = Record<string, unknown>;
export type SubmitVerdict = { kind: "accept" } | { kind: "reject"; violations: string[] };
export interface CellEndpoint {
  send(line: string): void;
  onLine(handler: (line: string) => void): void;
  readonly done: Promise<void>;
  close(): void;
}
export interface WorkflowDriver {
  journal: Journal;
  createActorSession(actor: ActorRef, persona: PersonaSpec, seed?: ActorSessionSeed): Promise<SessionRef>;
  startAsk(session: SessionRef, instance: InstanceRef, message: AskMessage): void;
  respondToSubmit(instance: InstanceRef, verdict: SubmitVerdict): void;
  cancelAsk(instance: InstanceRef): void;
  executeWorldRead(op: string, args: unknown[]): Promise<unknown>;
  executeArtifactPublish?(request: ArtifactPublishRequest): Promise<ArtifactVersionRecord>;
  emit(event: RunEvent): void;
}
type Settlement = {
  status: "completed" | "errored" | "stopped";
  artifact?: unknown;
  reason?: string;
  supersededBy?: string;
  error?: { code: string; message: string };
};
type Actor = {
  row: Row;
  persona: PersonaSpec;
  session?: SessionRef;
  cache?: ImportedActorCandidate;
  seq: number;
  busy: boolean;
};
type Ticket = {
  actor: Actor;
  row: Row;
  message: AskMessage;
  retries: number;
  resolve(v: unknown): void;
  reject(e: unknown): void;
};
type Options = {
  runId: string;
  cwd: string;
  endpoint: CellEndpoint;
  caps: Caps;
  timeoutMs?: number;
  makeDriver(sink: WorkflowReportSink): WorkflowDriver;
  askSpecs: Map<string, AskSpec>;
  sitePhases?: Map<string, string>;
  importedCache?: ImportedRunCache;
  scriptText?: string;
  scriptHash?: string;
  resumedFrom?: string;
  args?: object;
};
type Hole = { siteId: string; name: string; prompt?: string; resolve(source: string): void };
type Failure = { code: string; message: string };
export class WorkflowError extends Error {
  constructor(
    public code: string,
    message: string,
  ) {
    super(message);
  }
}
function failure(error: unknown): Failure {
  return {
    code: error instanceof WorkflowError ? error.code : "DriverError",
    message: error instanceof Error ? error.message : String(error),
  };
}

class Run {
  private actors = new Map<string, Actor>();
  private queue: Ticket[] = [];
  private active = new Map<string, Ticket>();
  private counts = new Map<string, number>();
  private versions = new Map<string, number>();
  private holes = new Map<string, Hole[]>();
  private fills = new Map<string, string>();
  private stopped = false;
  private driver: WorkflowDriver;
  private timer?: ReturnType<typeof setTimeout>;
  private finish!: (result: Settlement) => void;
  readonly settled = new Promise<Settlement>((resolve) => {
    this.finish = resolve;
  });

  constructor(private cfg: Options) {
    this.driver = cfg.makeDriver(this);
    const { runId, cwd, scriptText, scriptHash, resumedFrom, args, endpoint, timeoutMs, caps } = cfg;
    this.driver.journal.update(runId, {
      status: "running",
      cwd,
      scriptText,
      scriptHash,
      resumedFrom,
      args,
      caps,
    });
    this.emit("run-started");
    endpoint.onLine((line) => {
      if (this.stopped) return;
      try {
        this.handle(JSON.parse(line));
      } catch (err) {
        this.fail(err);
      }
    });
    const interrupt = () => {
      if (!this.stopped) this.stop("interrupted");
    };
    endpoint.done.then(interrupt, interrupt);
    if (timeoutMs) this.timer = setTimeout(interrupt, timeoutMs);
  }

  private emit(type: string, extra: object = {}) {
    const event = { type, runId: this.cfg.runId, at: Date.now(), ...extra };
    this.driver.journal.record(this.cfg.runId, event);
    this.driver.emit(event);
  }

  private settle(result: Settlement) {
    if (this.stopped) return;
    this.stopped = true;
    clearTimeout(this.timer);
    for (const ticket of this.active.values()) {
      this.driver.cancelAsk(ticket.row);
      this.record(ticket.row, "cancelled");
    }
    for (const ticket of this.queue) this.record(ticket.row, "cancelled");
    this.queue = [];
    this.active.clear();
    this.holes.clear();
    this.driver.journal.update(this.cfg.runId, { ...result, settlement: result });
    this.emit("run-settled", result);
    this.cfg.endpoint.close();
    this.finish(result);
  }

  private fail(error: unknown) {
    this.settle({ status: "errored", error: failure(error) });
  }
  stop(reason: string, error?: unknown, supersededBy?: string) {
    this.settle({ status: "stopped", reason, supersededBy, error: error ? failure(error) : undefined });
  }

  private next(siteId: string, kind: string, fields: object = {}): Row {
    const ordinal = this.counts.get(siteId) ?? 0;
    this.counts.set(siteId, ordinal + 1);
    return {
      runId: this.cfg.runId,
      siteId,
      ordinal,
      kind,
      phase: this.cfg.sitePhases?.get(siteId),
      ...fields,
    };
  }

  private record(row: Row, status: string, result?: unknown, error?: Failure) {
    Object.assign(row, { status, result, error });
    this.driver.journal.putNode({ ...row });
    const outcome = status === "completed" ? "ok" : status;
    const final = ["completed", "cancelled", "failed"].includes(status);
    this.emit(final ? "node-settled" : "node-" + status, {
      instance: { siteId: row.siteId, ordinal: row.ordinal },
      outcome,
      error,
    });
  }

  private prior(row: Row) {
    const old = this.driver.journal.getNode(row.runId, row.siteId, row.ordinal);
    return old?.status === "completed" && old.kind === row.kind && old.inputHash === row.inputHash
      ? old
      : undefined;
  }

  private actor(msg: any) {
    if ([...this.actors.values()].some((a) => a.persona.name === msg.name))
      throw new Error("Duplicate actor " + msg.name);
    const persona = {
      ...(typeof msg.persona === "string" ? { system: msg.persona } : msg.persona),
      name: msg.name,
    };
    const row = this.next(msg.siteId, "actor", { name: msg.name, persona, resolvedModel: persona.model });
    const imported = this.cfg.importedCache?.actors.get(msg.name);
    const cache =
      imported && JSON.stringify(imported.persona) === JSON.stringify(persona) ? imported : undefined;
    this.actors.set(msg.localId, { row, persona, cache, seq: 0, busy: false });
    this.driver.journal.putActor(row);
    this.emit("actor-created", { actor: row });
  }

  private ask(msg: any) {
    const actor = this.actors.get(msg.actor);
    if (!actor) throw new WorkflowError("UnknownActor", "No actor registered for this request");
    const spec = this.cfg.askSpecs.get(msg.siteId) ?? { typed: false };
    const message = { ...spec, instructions: msg.instructions };
    const inputHash = JSON.stringify([actor.persona, message]);
    const row = this.next(msg.siteId, "ask", {
      actorSiteId: actor.row.siteId,
      actorOrdinal: actor.row.ordinal,
      actorSeq: actor.seq++,
      inputHash,
    });
    const cached = this.prior(row) ?? actor.cache?.entries[row.actorSeq];
    if (cached && cached.inputHash === inputHash) {
      row.messageBoundary = cached.messageBoundary;
      row.stats = cached.stats;
      this.record(row, "completed", cached.result);
      return Promise.resolve(cached.result);
    }
    if (actor.cache) actor.cache.entries.length = Math.min(actor.cache.entries.length, row.actorSeq);
    this.record(row, "queued");
    return new Promise((resolve, reject) => {
      this.queue.push({ actor, row, message, resolve, reject, retries: 0 });
      this.schedule();
    });
  }

  private schedule() {
    const limit = Math.max(1, this.cfg.caps.maxConcurrency || 1);
    while (!this.stopped && this.active.size < limit) {
      const index = this.queue.findIndex((ticket) => !ticket.actor.busy);
      if (index < 0) break;
      const [ticket] = this.queue.splice(index, 1);
      const { actor, row } = ticket;
      actor.busy = true;
      this.active.set(keyOf(row), ticket);
      this.record(row, "dispatched");
      this.dispatch(ticket).catch((e) => this.askFailed(row, e));
    }
  }

  private async dispatch({ actor, row, message }: Ticket) {
    if (!actor.session) {
      const prev = actor.cache?.entries[row.actorSeq - 1];
      const source = actor.cache?.transcriptSourceSessionId;
      const seed =
        prev && source ? { sourceSessionId: source, messageCount: prev.messageBoundary } : undefined;
      actor.session = await this.driver.createActorSession(actor.row, actor.persona, seed);
      if (this.stopped) return;
      this.driver.journal.putActor({ ...actor.row, sessionId: actor.session.id });
    }
    this.driver.startAsk(actor.session, row, message);
  }

  private end(ticket: Ticket, value: unknown, error?: Failure) {
    const { row, actor } = ticket;
    this.active.delete(keyOf(row));
    actor.busy = false;
    this.record(row, error ? "failed" : "completed", value, error);
    if (error) ticket.reject(new WorkflowError(error.code, error.message));
    else ticket.resolve(value);
    this.schedule();
  }

  private reply(ref: InstanceRef, value: unknown, submitted: boolean) {
    const t = this.active.get(keyOf(ref));
    if (!t) return;
    const violations =
      t.message.typed && !submitted
        ? ["Use submit_result for a structured result"]
        : validate(t.message.schema, value);
    if (!violations.length) {
      this.driver.respondToSubmit(ref, { kind: "accept" });
      this.end(t, value);
    } else if (++t.retries <= 3) this.driver.respondToSubmit(ref, { kind: "reject", violations });
    else {
      this.driver.cancelAsk(ref);
      this.end(t, undefined, { code: "InvalidResult", message: violations.join(", ") });
    }
  }

  askSubmitAttempted(ref: InstanceRef, v: unknown) {
    this.reply(ref, v, true);
  }
  askTurnEnded(ref: InstanceRef, v: string) {
    this.reply(ref, v, false);
  }
  askFailed(ref: InstanceRef, error: unknown) {
    const t = this.active.get(keyOf(ref));
    if (t) this.end(t, undefined, failure(error));
  }
  askStats(ref: InstanceRef, stats: AskStats) {
    const t = this.active.get(keyOf(ref));
    if (t) t.row.stats = stats;
  }
  askMutating(ref: InstanceRef) {
    const t = this.active.get(keyOf(ref));
    if (t) {
      t.row.mutating = true;
      this.record(t.row, "executing");
    }
  }

  private async world(msg: any) {
    const { op, args, siteId } = msg;
    const publish = msg.type === "publish-artifact";
    const kind = publish ? "publish-artifact" : op === "run" ? "world-run" : "world-read";
    const inputHash = JSON.stringify([op, args]);
    const row = this.next(siteId, kind, { inputHash });
    const cached = this.prior(row) ?? (!publish && this.cfg.importedCache?.world.get(inputHash)?.shift());
    const version = publish ? (this.versions.get(args[0]) ?? 0) + 1 : 0;
    if (publish) this.versions.set(args[0], version);
    if (cached) {
      this.record(row, "completed", cached.result);
      return cached.result;
    }
    this.record(row, "dispatched");
    try {
      let result;
      if (publish) {
        if (!this.driver.executeArtifactPublish) throw new Error("Artifacts unavailable");
        const [id, body] = args;
        result = await this.driver.executeArtifactPublish({
          id,
          version,
          op,
          ...(op === "file" ? { path: body } : { content: body }),
        });
        if (!this.stopped) this.emit("artifact-published", { artifact: result });
      } else result = await this.driver.executeWorldRead(op, args);
      if (!this.stopped) this.record(row, "completed", result);
      return result;
    } catch (e) {
      if (!this.stopped) this.record(row, "failed", undefined, failure(e));
      throw e;
    }
  }

  private hole({ siteId, name, prompt }: Hole) {
    const code = this.fills.get(siteId);
    if (code) return Promise.resolve(code);
    return new Promise<string>((resolve) => {
      if (!this.holes.has(siteId)) this.holes.set(siteId, []);
      this.holes.get(siteId)!.push({ siteId, name, prompt, resolve });
      this.emit("hole-opened", { siteId, name, prompt });
    });
  }
  openHoles() {
    return [...this.holes.values()].map(([{ siteId, name, prompt }]) => ({ siteId, name, prompt }));
  }
  fillHole(fill: {
    siteId: string;
    code: string;
    script: { text: string; hash: string };
    askSpecs: Map<string, AskSpec>;
    sitePhases: Map<string, string>;
  }) {
    const waiting = this.holes.get(fill.siteId);
    if (!waiting || !fill.code) return { ok: false, reason: "hole_not_open" };
    this.cfg.askSpecs = fill.askSpecs;
    this.cfg.sitePhases = fill.sitePhases;
    this.driver.journal.update(this.cfg.runId, {
      scriptText: fill.script.text,
      scriptHash: fill.script.hash,
    });
    const source = "(" + fill.code + ")()";
    this.fills.set(fill.siteId, source);
    this.holes.delete(fill.siteId);
    for (const h of waiting) h.resolve(source);
    this.emit("hole-filled", { siteId: fill.siteId });
    return { ok: true };
  }
  private handle(msg: any) {
    if (msg.kind === "create-actor") return this.actor(msg);
    if (msg.kind === "complete") {
      if (msg.ok) this.settle({ status: "completed", artifact: msg.value });
      else this.fail(new Error(msg.error?.message ?? "Workflow failed"));
      return;
    }
    if (msg.kind === "event") {
      if (msg.type === "report") {
        const row = this.next(msg.siteId, "report", { artifactId: msg.artifactId });
        this.driver.journal.putNode({ ...row, status: "completed", result: msg.item });
        this.emit("report", { instance: row, artifactId: msg.artifactId, item: msg.item });
      } else if (msg.type === "declare-artifact") {
        const [id, spec] = msg.args;
        this.emit("artifact-published", {
          artifact: {
            id,
            kind: msg.op,
            spec,
            title: spec?.title,
            description: spec?.description,
            siteId: msg.siteId,
          },
        });
      } else this.emit(msg.type, { message: msg.message, name: msg.name });
      return;
    }
    if (msg.kind !== "request") throw new Error("Unknown workflow message");
    const result =
      msg.type === "ask" ? this.ask(msg) : msg.type === "hole" ? this.hole(msg) : this.world(msg);
    const send = (fields: object) => {
      if (!this.stopped) this.cfg.endpoint.send(JSON.stringify({ id: msg.id, kind: "response", ...fields }));
    };
    result.then(
      (value) => send({ ok: true, value }),
      (error) => send({ ok: false, error: failure(error) }),
    );
  }
}
export type WorkflowReportSink = Pick<Run, "askStats" | "askFailed" | "askTurnEnded" | "askSubmitAttempted">;
export function startRun(options: Options) {
  const engine = new Run(options);
  return { engine, settled: engine.settled };
}
