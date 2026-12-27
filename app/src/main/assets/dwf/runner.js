(() => {
  var __defProp = Object.defineProperty;
  var __defNormalProp = (obj, key, value) => key in obj ? __defProp(obj, key, { enumerable: true, configurable: true, writable: true, value }) : obj[key] = value;
  var __publicField = (obj, key, value) => __defNormalProp(obj, typeof key !== "symbol" ? key + "" : key, value);

  // src/journal.ts
  var keyOf = (ref) => ref.siteId + "@" + ref.ordinal;
  var Journal = class {
    constructor(save, source) {
      __publicField(this, "save", save);
      __publicField(this, "runs", /* @__PURE__ */ new Map());
      __publicField(this, "nodes", /* @__PURE__ */ new Map());
      __publicField(this, "actors", /* @__PURE__ */ new Map());
      __publicField(this, "events", /* @__PURE__ */ new Map());
      if (!source) return;
      const data = JSON.parse(source);
      for (const record of data.runs ?? []) this.runs.set(record.runId, record);
      for (const [runId, items] of data.actors ?? []) this.actors.set(runId, new Map(items));
      for (const [runId, items] of data.nodes ?? []) this.nodes.set(runId, new Map(items));
      this.events = new Map(data.events ?? []);
    }
    toJSON() {
      const rows = (table) => Array.from(table, ([id, values]) => [id, [...values]]);
      return {
        runs: [...this.runs.values()],
        actors: rows(this.actors),
        nodes: rows(this.nodes),
        events: [...this.events]
      };
    }
    persist(id) {
      this.save?.(id, JSON.stringify(this));
    }
    update(id, fields) {
      this.runs.set(id, { ...this.runs.get(id), runId: id, ...fields });
      this.persist(id);
    }
    record(id, event) {
      if (!this.events.has(id)) this.events.set(id, []);
      this.events.get(id).push(event);
      this.persist(id);
    }
    put(rows, row) {
      if (!rows.has(row.runId)) rows.set(row.runId, /* @__PURE__ */ new Map());
      rows.get(row.runId).set(keyOf(row), row);
      this.persist(row.runId);
    }
    putActor(row) {
      this.put(this.actors, row);
    }
    putNode(row) {
      this.put(this.nodes, row);
    }
    getNode(id, siteId, ordinal) {
      return this.nodes.get(id)?.get(keyOf({ siteId, ordinal }));
    }
  };

  // src/validation.ts
  function validate(schema, value, path = "$") {
    if (!schema) return [];
    const invalid = (expected) => [path + " must be " + expected];
    if (Object.prototype.hasOwnProperty.call(schema, "const"))
      return value === schema.const ? [] : invalid(JSON.stringify(schema.const));
    if (schema.anyOf)
      return schema.anyOf.some((s) => !validate(s, value, path).length) ? [] : invalid("one of the declared alternatives");
    if (schema.type === "array") {
      if (!Array.isArray(value) || value.length < schema.minItems || value.length > schema.maxItems)
        return invalid("an array of the declared size");
      return value.flatMap(
        (v, i) => validate(schema.prefixItems?.[i] ?? schema.items, v, path + "[" + i + "]")
      );
    }
    if (schema.type === "object") {
      if (!value || typeof value !== "object" || Array.isArray(value)) return invalid("an object");
      const errors = (schema.required ?? []).filter((k) => !Object.prototype.hasOwnProperty.call(value, k)).map((k) => path + "." + k + " is required");
      for (const [key, item] of Object.entries(value)) {
        const field = Object.prototype.hasOwnProperty.call(schema.properties, key) ? schema.properties[key] : schema.additionalProperties;
        if (field === false) errors.push(path + "." + key + " is unexpected");
        else errors.push(...validate(field, item, path + "." + key));
      }
      return errors;
    }
    return (value === null ? "null" : typeof value) === schema.type ? [] : invalid(schema.type);
  }

  // src/host.ts
  var WorkflowError = class extends Error {
    constructor(code, message) {
      super(message);
      __publicField(this, "code", code);
    }
  };
  function failure(error) {
    return {
      code: error instanceof WorkflowError ? error.code : "DriverError",
      message: error instanceof Error ? error.message : String(error)
    };
  }
  var Run = class {
    constructor(cfg) {
      __publicField(this, "cfg", cfg);
      __publicField(this, "actors", /* @__PURE__ */ new Map());
      __publicField(this, "queue", []);
      __publicField(this, "active", /* @__PURE__ */ new Map());
      __publicField(this, "counts", /* @__PURE__ */ new Map());
      __publicField(this, "versions", /* @__PURE__ */ new Map());
      __publicField(this, "holes", /* @__PURE__ */ new Map());
      __publicField(this, "fills", /* @__PURE__ */ new Map());
      __publicField(this, "stopped", false);
      __publicField(this, "driver");
      __publicField(this, "timer");
      __publicField(this, "finish");
      __publicField(this, "settled", new Promise((resolve) => {
        this.finish = resolve;
      }));
      this.driver = cfg.makeDriver(this);
      const { runId, cwd, scriptText, scriptHash, resumedFrom, args, endpoint, timeoutMs, caps } = cfg;
      this.driver.journal.update(runId, {
        status: "running",
        cwd,
        scriptText,
        scriptHash,
        resumedFrom,
        args,
        caps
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
    emit(type, extra = {}) {
      const event = { type, runId: this.cfg.runId, at: Date.now(), ...extra };
      this.driver.journal.record(this.cfg.runId, event);
      this.driver.emit(event);
    }
    settle(result) {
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
    fail(error) {
      this.settle({ status: "errored", error: failure(error) });
    }
    stop(reason, error, supersededBy) {
      this.settle({ status: "stopped", reason, supersededBy, error: error ? failure(error) : void 0 });
    }
    next(siteId, kind, fields = {}) {
      const ordinal = this.counts.get(siteId) ?? 0;
      this.counts.set(siteId, ordinal + 1);
      return {
        runId: this.cfg.runId,
        siteId,
        ordinal,
        kind,
        phase: this.cfg.sitePhases?.get(siteId),
        ...fields
      };
    }
    record(row, status, result, error) {
      Object.assign(row, { status, result, error });
      this.driver.journal.putNode({ ...row });
      const outcome = status === "completed" ? "ok" : status;
      const final = ["completed", "cancelled", "failed"].includes(status);
      this.emit(final ? "node-settled" : "node-" + status, {
        instance: { siteId: row.siteId, ordinal: row.ordinal },
        outcome,
        error
      });
    }
    prior(row) {
      const old = this.driver.journal.getNode(row.runId, row.siteId, row.ordinal);
      return old?.status === "completed" && old.kind === row.kind && old.inputHash === row.inputHash ? old : void 0;
    }
    actor(msg) {
      if ([...this.actors.values()].some((a) => a.persona.name === msg.name))
        throw new Error("Duplicate actor " + msg.name);
      const persona = {
        ...typeof msg.persona === "string" ? { system: msg.persona } : msg.persona,
        name: msg.name
      };
      const row = this.next(msg.siteId, "actor", { name: msg.name, persona, resolvedModel: persona.model });
      const imported = this.cfg.importedCache?.actors.get(msg.name);
      const cache = imported && JSON.stringify(imported.persona) === JSON.stringify(persona) ? imported : void 0;
      this.actors.set(msg.localId, { row, persona, cache, seq: 0, busy: false });
      this.driver.journal.putActor(row);
      this.emit("actor-created", { actor: row });
    }
    ask(msg) {
      const actor = this.actors.get(msg.actor);
      if (!actor) throw new WorkflowError("UnknownActor", "No actor registered for this request");
      const spec = this.cfg.askSpecs.get(msg.siteId) ?? { typed: false };
      const message = { ...spec, instructions: msg.instructions };
      const inputHash = JSON.stringify([actor.persona, message]);
      const row = this.next(msg.siteId, "ask", {
        actorSiteId: actor.row.siteId,
        actorOrdinal: actor.row.ordinal,
        actorSeq: actor.seq++,
        inputHash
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
    schedule() {
      const limit = Math.max(1, this.cfg.caps.maxConcurrency || 1);
      while (!this.stopped && this.active.size < limit) {
        const index = this.queue.findIndex((ticket2) => !ticket2.actor.busy);
        if (index < 0) break;
        const [ticket] = this.queue.splice(index, 1);
        const { actor, row } = ticket;
        actor.busy = true;
        this.active.set(keyOf(row), ticket);
        this.record(row, "dispatched");
        this.dispatch(ticket).catch((e) => this.askFailed(row, e));
      }
    }
    async dispatch({ actor, row, message }) {
      if (!actor.session) {
        const prev = actor.cache?.entries[row.actorSeq - 1];
        const source = actor.cache?.transcriptSourceSessionId;
        const seed = prev && source ? { sourceSessionId: source, messageCount: prev.messageBoundary } : void 0;
        actor.session = await this.driver.createActorSession(actor.row, actor.persona, seed);
        if (this.stopped) return;
        this.driver.journal.putActor({ ...actor.row, sessionId: actor.session.id });
      }
      this.driver.startAsk(actor.session, row, message);
    }
    end(ticket, value, error) {
      const { row, actor } = ticket;
      this.active.delete(keyOf(row));
      actor.busy = false;
      this.record(row, error ? "failed" : "completed", value, error);
      if (error) ticket.reject(new WorkflowError(error.code, error.message));
      else ticket.resolve(value);
      this.schedule();
    }
    reply(ref, value, submitted) {
      const t = this.active.get(keyOf(ref));
      if (!t) return;
      const violations = t.message.typed && !submitted ? ["Use submit_result for a structured result"] : validate(t.message.schema, value);
      if (!violations.length) {
        this.driver.respondToSubmit(ref, { kind: "accept" });
        this.end(t, value);
      } else if (++t.retries <= 3) this.driver.respondToSubmit(ref, { kind: "reject", violations });
      else {
        this.driver.cancelAsk(ref);
        this.end(t, void 0, { code: "InvalidResult", message: violations.join(", ") });
      }
    }
    askSubmitAttempted(ref, v) {
      this.reply(ref, v, true);
    }
    askTurnEnded(ref, v) {
      this.reply(ref, v, false);
    }
    askFailed(ref, error) {
      const t = this.active.get(keyOf(ref));
      if (t) this.end(t, void 0, failure(error));
    }
    askStats(ref, stats) {
      const t = this.active.get(keyOf(ref));
      if (t) t.row.stats = stats;
    }
    askMutating(ref) {
      const t = this.active.get(keyOf(ref));
      if (t) {
        t.row.mutating = true;
        this.record(t.row, "executing");
      }
    }
    async world(msg) {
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
            ...op === "file" ? { path: body } : { content: body }
          });
          if (!this.stopped) this.emit("artifact-published", { artifact: result });
        } else result = await this.driver.executeWorldRead(op, args);
        if (!this.stopped) this.record(row, "completed", result);
        return result;
      } catch (e) {
        if (!this.stopped) this.record(row, "failed", void 0, failure(e));
        throw e;
      }
    }
    hole({ siteId, name, prompt }) {
      const code = this.fills.get(siteId);
      if (code) return Promise.resolve(code);
      return new Promise((resolve) => {
        if (!this.holes.has(siteId)) this.holes.set(siteId, []);
        this.holes.get(siteId).push({ siteId, name, prompt, resolve });
        this.emit("hole-opened", { siteId, name, prompt });
      });
    }
    openHoles() {
      return [...this.holes.values()].map(([{ siteId, name, prompt }]) => ({ siteId, name, prompt }));
    }
    fillHole(fill) {
      const waiting = this.holes.get(fill.siteId);
      if (!waiting || !fill.code) return { ok: false, reason: "hole_not_open" };
      this.cfg.askSpecs = fill.askSpecs;
      this.cfg.sitePhases = fill.sitePhases;
      this.driver.journal.update(this.cfg.runId, {
        scriptText: fill.script.text,
        scriptHash: fill.script.hash
      });
      const source = "(" + fill.code + ")()";
      this.fills.set(fill.siteId, source);
      this.holes.delete(fill.siteId);
      for (const h of waiting) h.resolve(source);
      this.emit("hole-filled", { siteId: fill.siteId });
      return { ok: true };
    }
    handle(msg) {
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
              siteId: msg.siteId
            }
          });
        } else this.emit(msg.type, { message: msg.message, name: msg.name });
        return;
      }
      if (msg.kind !== "request") throw new Error("Unknown workflow message");
      const result = msg.type === "ask" ? this.ask(msg) : msg.type === "hole" ? this.hole(msg) : this.world(msg);
      const send = (fields) => {
        if (!this.stopped) this.cfg.endpoint.send(JSON.stringify({ id: msg.id, kind: "response", ...fields }));
      };
      result.then(
        (value) => send({ ok: true, value }),
        (error) => send({ ok: false, error: failure(error) })
      );
    }
  };
  function startRun(options) {
    const engine = new Run(options);
    return { engine, settled: engine.settled };
  }

  // src/cell.ts
  function boot(send, input) {
    "use strict";
    const payload = JSON.parse(input);
    const pending = /* @__PURE__ */ new Map();
    const clock = Date;
    const disabled = () => {
      throw new Error("Non-deterministic time and randomness are disabled in workflows");
    };
    const safeDate = new Proxy(clock, {
      apply: disabled,
      construct(target, args) {
        if (!args.length) return disabled();
        return Reflect.construct(target, args);
      }
    });
    clock.now = disabled;
    clock.prototype.constructor = safeDate;
    globalThis.Date = safeDate;
    Math.random = disabled;
    let seq = 0;
    let done = false;
    const post = (data) => {
      const line = JSON.stringify(data);
      try {
        send(line);
      } catch {
        throw new Error("Workflow channel failed");
      }
    };
    const fail = (e) => {
      if (done) return;
      done = true;
      post({
        kind: "complete",
        ok: false,
        error: {
          name: String(e?.name ?? "Error"),
          message: String(e?.message ?? e),
          stack: String(e?.stack ?? "")
        }
      });
    };
    const request = (type, siteId, details) => new Promise((resolve, reject) => {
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
      createActor(siteId, name, persona) {
        const localId = "a" + ++seq;
        post({ kind: "create-actor", siteId, localId, name: name ?? localId, persona });
        return localId;
      },
      ask(siteId, actor, instructions) {
        return request("ask", siteId, { actor, instructions });
      },
      worldRead(siteId, op, args) {
        return request("world-read", siteId, { op, args });
      },
      hole(siteId, name, prompt) {
        return request("hole", siteId, { name, prompt });
      },
      artifact(siteId, op, args) {
        if (["metrics", "chart", "table"].includes(op)) {
          post({ kind: "event", type: "declare-artifact", siteId, op, args });
          return;
        }
        return request("publish-artifact", siteId, { op, args });
      },
      log(...items) {
        const message = items.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ");
        post({ kind: "event", type: "log", message });
      },
      report(siteId, item, artifactId) {
        post({ kind: "event", type: "report", siteId, item, artifactId });
      },
      phase(name) {
        post({ kind: "event", type: "phase-entered", name });
      }
    });
    const receive = (line) => {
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
        const AsyncFunction = Object.getPrototypeOf(async function() {
        }).constructor;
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
  function startCell({
    realm,
    port,
    payload
  }) {
    return new Promise((resolve, reject) => {
      let closed = false;
      const init = realm.evaluate("(" + boot.toString() + ")", "workflow-cell.js");
      const send = (line) => {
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
      const watchdog = () => setTimeout(() => {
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

  // src/realm-sanitize.ts
  var CELL_REALM_SANITIZER = String.raw`(function () {
  "use strict";
  var names = [
    "setTimeout", "setInterval", "setImmediate",
    "clearTimeout", "clearInterval", "clearImmediate",
    "requestAnimationFrame", "cancelAnimationFrame",
    "requestIdleCallback", "cancelIdleCallback",
    "fetch", "XMLHttpRequest", "WebSocket", "EventSource",
    "Worker", "SharedWorker", "ServiceWorker", "importScripts",
    "postMessage", "addEventListener", "removeEventListener", "dispatchEvent",
    "localStorage", "sessionStorage", "indexedDB", "caches", "navigator",
    "console", "alert", "confirm", "prompt", "open", "close",
    "window", "document", "frameElement", "location", "history",
    "MessageChannel", "MessagePort", "BroadcastChannel", "Notification",
    "__andmx", "__DWF_RUNNER", "performance", "crypto", "origin", "external"
  ];
  for (var i = 0; i < names.length; i++) {
    var name = names[i];
    try { delete globalThis[name]; } catch (e) { /* 浏览器里有些是 non-configurable */ }
    try { Object.defineProperty(globalThis, name, { value: undefined }); } catch (e) {}
  }
  // 与父窗口的联系必须断开：脚本能对宿主说话的唯一通道是 __send。
  var severed = ["parent", "top", "opener", "frames", "self"];
  for (var j = 0; j < severed.length; j++) {
    try {
      Object.defineProperty(globalThis, severed[j], {
        configurable: false,
        enumerable: false,
        value: undefined,
        writable: false
      });
    } catch (e) { /* 已经不可重定义时无妨 */ }
  }
})();`;
  function applyRealmSanitizer(realm) {
    realm.evaluate(CELL_REALM_SANITIZER, "cell-realm-sanitize.js");
  }

  // src/android-runner.ts
  var BRIDGE_STRING_METHODS = [
    "saveJournal",
    "emit",
    "startAsk",
    "continueAsk",
    "cancelAsk",
    "worldRead",
    "publishArtifact",
    "settled",
    "snippetSettled",
    "log"
  ];
  var BRIDGE_METHODS = [...BRIDGE_STRING_METHODS, "createActor", "actorMessageCount"];
  function guardBridge(bridge) {
    const guarded = /* @__PURE__ */ Object.create(null);
    for (const name of BRIDGE_STRING_METHODS) {
      guarded[name] = (...args) => {
        const method = bridge[name];
        method.apply(bridge, args.map((arg) => String(arg)));
      };
    }
    guarded.createActor = (runId, siteId, ordinal, personaJson, seedJson) => {
      bridge.createActor(
        String(runId),
        String(siteId),
        Number(ordinal) || 0,
        String(personaJson),
        String(seedJson)
      );
    };
    guarded.actorMessageCount = (sessionId) => bridge.actorMessageCount(String(sessionId));
    return guarded;
  }
  var SNIPPET_MAX_LOGS = 100;
  var SNIPPET_MAX_LOG_CHARS = 2048;
  var SNIPPET_MAX_ARTIFACT_BYTES = 256 * 1024;
  function utf8Bytes(text) {
    let bytes = 0;
    for (const ch of text) {
      const code = ch.codePointAt(0) ?? 0;
      bytes += code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4;
    }
    return bytes;
  }
  function snippetResult(settlement, logs, logsTruncated) {
    if (settlement.status === "completed") {
      if (settlement.artifact !== void 0) {
        const bytes = utf8Bytes(JSON.stringify(settlement.artifact));
        if (bytes > SNIPPET_MAX_ARTIFACT_BYTES) {
          return {
            kind: "failed",
            error: {
              code: "ArtifactTooLarge",
              message: `The snippet's return value serializes to ${bytes} bytes, over the cap of ${SNIPPET_MAX_ARTIFACT_BYTES} bytes. Return a summary (a count, the first few items) and leave the full data to log() or to the real run.`
            },
            logs,
            logsTruncated
          };
        }
      }
      return {
        kind: "completed",
        ...settlement.artifact === void 0 ? {} : { artifact: settlement.artifact },
        logs,
        logsTruncated
      };
    }
    if (settlement.status === "errored" && settlement.error !== void 0) {
      return {
        kind: "failed",
        error: { code: settlement.error.code, message: settlement.error.message },
        logs,
        logsTruncated
      };
    }
    return {
      kind: "failed",
      error: settlement.error === void 0 ? { code: "Cancelled", message: "snippet evaluation was cancelled" } : { code: settlement.error.code, message: settlement.error.message },
      logs,
      logsTruncated
    };
  }
  function parseJournal(journalJson) {
    const data = JSON.parse(journalJson);
    return {
      actors: (data.actors ?? []).flatMap(([, entries]) => entries.map(([, record]) => record)),
      nodes: (data.nodes ?? []).flatMap(([, entries]) => entries.map(([, record]) => record))
    };
  }
  function samePersona(left, right, name) {
    const leftPersona = left.persona ?? { name };
    const rightPersona = right.persona ?? { name };
    return (leftPersona.name ?? name) === (rightPersona.name ?? name) && (leftPersona.system ?? "") === (rightPersona.system ?? "");
  }
  function importedCacheFromJournal(journalJsons) {
    const journals = journalJsons.map((text) => {
      try {
        return parseJournal(text);
      } catch {
        return void 0;
      }
    }).filter((journal) => journal !== void 0);
    const primary = journals[0];
    if (primary === void 0) return void 0;
    const ancestors = journals.slice(1).flatMap((journal) => journal.actors);
    const byName = /* @__PURE__ */ new Map();
    for (const actor of primary.actors) {
      const name = actor.name;
      if (name === void 0 || name === "") continue;
      const bucket = byName.get(name);
      if (bucket === void 0) byName.set(name, [actor]);
      else bucket.push(actor);
    }
    const cache = /* @__PURE__ */ new Map();
    for (const [name, candidates] of byName) {
      if (candidates.length !== 1) continue;
      const actor = candidates[0];
      const asks = primary.nodes.filter(
        (node) => node.kind === "ask" && node.actorSiteId === actor.siteId && node.actorOrdinal === actor.ordinal
      );
      const entries = [];
      for (let seq = 0; ; seq += 1) {
        const node = asks.find((candidate) => candidate.actorSeq === seq);
        if (node === void 0 || node.status !== "completed") break;
        entries.push({
          inputHash: node.inputHash,
          result: node.result,
          ...node.stats === void 0 ? {} : { stats: node.stats },
          messageBoundary: node.messageBoundary ?? 0
        });
      }
      if (entries.length === 0) continue;
      const source = [actor, ...ancestors].find(
        (candidate) => candidate.name === name && candidate.sessionId !== void 0 && candidate.sessionId !== "" && samePersona(candidate, actor, name)
      );
      cache.set(name, {
        persona: { ...actor.persona, name },
        entries,
        transcriptSourceSessionId: source?.sessionId ?? "",
        ...source?.resolvedModel === void 0 ? {} : { resolvedModel: source.resolvedModel }
      });
    }
    const world = /* @__PURE__ */ new Map();
    for (const node of primary.nodes) {
      if (node.status !== "completed") continue;
      if (node.kind !== "world-read" && node.kind !== "world-run") continue;
      const queue = world.get(node.inputHash) ?? [];
      queue.push({ inputHash: node.inputHash, kind: node.kind, result: node.result });
      world.set(node.inputHash, queue);
    }
    if (cache.size === 0 && world.size === 0) return void 0;
    return { actors: cache, world };
  }
  var WorkflowRunner = class {
    constructor(env) {
      __publicField(this, "runs", /* @__PURE__ */ new Map());
      __publicField(this, "snippets", /* @__PURE__ */ new Map());
      __publicField(this, "env");
      this.env = { createRealm: env.createRealm, bridge: guardBridge(env.bridge) };
      if (typeof structuredClone === "undefined") {
        globalThis.structuredClone = (value) => JSON.parse(JSON.stringify(value));
      }
    }
    async start(configJson) {
      const config = JSON.parse(configJson);
      if (!config.runId || !config.lowered || !config.cwd) {
        throw new Error("runner: runId, lowered and cwd are required");
      }
      const importedCache = config.importedJournals === void 0 || config.importedJournals.length === 0 ? void 0 : importedCacheFromJournal(config.importedJournals);
      const journal = new Journal((id, data) => this.env.bridge.saveJournal(id, data), config.journalJson);
      const driver = new BridgeDriver(config.runId, journal, this.env.bridge, config.conversationId ?? 0);
      const endpoint = new DeviceEndpoint();
      const realm = await this.env.createRealm();
      endpoint.bindClose(() => realm.close?.());
      applyRealmSanitizer(realm);
      const payload = {
        lowered: config.lowered,
        run: {
          id: config.runId,
          ...config.resumedFrom === void 0 ? {} : { resumedFrom: config.resumedFrom }
        },
        ...config.args === void 0 ? {} : { args: config.args }
      };
      const handle = startRun({
        runId: config.runId,
        endpoint,
        makeDriver: (sink) => {
          driver.attach(sink);
          return driver;
        },
        caps: config.caps ?? { maxConcurrency: 4 },
        askSpecs: new Map(config.askSpecs ?? []),
        sitePhases: new Map(config.sitePhases ?? []),
        ...config.scriptText === void 0 ? {} : { scriptText: config.scriptText },
        ...config.args === void 0 ? {} : { args: config.args },
        ...config.scriptHash === void 0 ? {} : { scriptHash: config.scriptHash },
        ...config.resumedFrom === void 0 ? {} : { resumedFrom: config.resumedFrom },
        ...importedCache === void 0 ? {} : { importedCache },
        ...config.timeoutMs === void 0 ? {} : { timeoutMs: config.timeoutMs },
        cwd: config.cwd
      });
      if (!payload.lowered) throw new Error("runner: lowered script is empty");
      let hostToCell;
      const cellPort = {
        post: (line) => endpoint.receiveFromCell(line),
        onLine: (handler) => {
          hostToCell = handler;
          endpoint.bindCell((line) => hostToCell?.(line));
        }
      };
      const cellDone = startCell({
        realm,
        port: cellPort,
        payload
      });
      endpoint.bindCell((line) => hostToCell?.(line));
      cellDone.then(
        () => endpoint.finish(),
        (error) => endpoint.fail(error)
      );
      this.runs.set(config.runId, { driver, endpoint, engine: handle.engine });
      void handle.settled.then((settlement) => {
        try {
          this.env.bridge.settled(config.runId, JSON.stringify(settlement));
        } finally {
          try {
            this.env.bridge.saveJournal(config.runId, JSON.stringify(journal.toJSON()));
          } catch {
          }
          endpoint.close();
          this.runs.delete(config.runId);
        }
      });
      return { runId: config.runId };
    }
    async evalSnippet(configJson) {
      const config = JSON.parse(configJson);
      if (!config.runId || !config.lowered || !config.cwd) {
        throw new Error("runner: runId, lowered and cwd are required");
      }
      const driver = new SnippetDriver(config.runId, this.env.bridge);
      const endpoint = new DeviceEndpoint();
      const realm = await this.env.createRealm();
      endpoint.bindClose(() => realm.close?.());
      applyRealmSanitizer(realm);
      const payload = { lowered: config.lowered, run: { id: config.runId } };
      const handle = startRun({
        runId: config.runId,
        endpoint,
        makeDriver: () => driver,
        caps: config.caps ?? { maxConcurrency: 4 },
        askSpecs: /* @__PURE__ */ new Map(),
        ...config.timeoutMs === void 0 ? {} : { timeoutMs: config.timeoutMs },
        cwd: config.cwd
      });
      let hostToCell;
      const cellPort = {
        post: (line) => endpoint.receiveFromCell(line),
        onLine: (handler) => {
          hostToCell = handler;
          endpoint.bindCell((line) => hostToCell?.(line));
        }
      };
      const cellDone = startCell({
        realm,
        port: cellPort,
        payload
      });
      endpoint.bindCell((line) => hostToCell?.(line));
      cellDone.then(
        () => endpoint.finish(),
        (error) => endpoint.fail(error)
      );
      this.snippets.set(config.runId, { driver, endpoint });
      void handle.settled.then((settlement) => {
        try {
          this.env.bridge.snippetSettled(
            config.runId,
            JSON.stringify(snippetResult(settlement, driver.logs, driver.logsTruncated))
          );
        } finally {
          endpoint.close();
          this.snippets.delete(config.runId);
        }
      });
      return { runId: config.runId };
    }
    askResult(requestId, resultJson) {
      this.driverForRequest(requestId)?.askResult(requestId, resultJson);
    }
    worldResult(requestId, ok, payloadJson, error) {
      const driver = this.driverForRequest(requestId) ?? this.snippetForRequest(requestId);
      driver?.worldResult(requestId, ok, payloadJson, error);
    }
    artifactResult(requestId, ok, payloadJson, error) {
      this.driverForRequest(requestId)?.artifactResult(requestId, ok, payloadJson, error);
    }
    fillHole(runId, fillJson) {
      const run = this.runs.get(runId);
      if (run === void 0) return { ok: false, reason: "not_running" };
      const raw = JSON.parse(fillJson);
      const engine = run.engine;
      return engine.fillHole({
        ...raw,
        askSpecs: new Map(raw.askSpecs ?? []),
        sitePhases: new Map(raw.sitePhases ?? [])
      });
    }
    openHoles(runId) {
      const run = this.runs.get(runId);
      if (run === void 0) return [];
      const engine = run.engine;
      return engine.openHoles();
    }
    markMutating(runId, siteId, ordinal) {
      const run = this.runs.get(runId);
      if (run === void 0) return false;
      const engine = run.engine;
      engine.askMutating({ siteId, ordinal });
      return true;
    }
    cancel(runId) {
      const run = this.runs.get(runId);
      this.stop(runId, "interrupted");
      run?.endpoint.close();
      this.runs.delete(runId);
      this.snippets.get(runId)?.endpoint.close();
    }
    stop(runId, reason, supersededBy) {
      const run = this.runs.get(runId);
      if (run === void 0) return false;
      const engine = run.engine;
      engine.stop(reason, void 0, supersededBy);
      return true;
    }
    driverForRequest(requestId) {
      for (const run of this.runs.values()) {
        if (run.driver.owns(requestId)) return run.driver;
      }
      return void 0;
    }
    snippetForRequest(requestId) {
      for (const snippet of this.snippets.values()) {
        if (snippet.driver.owns(requestId)) return snippet.driver;
      }
      return void 0;
    }
  };
  var DeviceEndpoint = class {
    constructor() {
      __publicField(this, "fromCell");
      __publicField(this, "fromCellBuffer", []);
      __publicField(this, "toCell");
      __publicField(this, "toCellBuffer", []);
      __publicField(this, "closeCell");
      __publicField(this, "closed", false);
      __publicField(this, "resolveDone");
      __publicField(this, "rejectDone");
      __publicField(this, "done");
      this.done = new Promise((resolve, reject) => {
        this.resolveDone = resolve;
        this.rejectDone = reject;
      });
      void this.done.catch(() => void 0);
    }
    bindCell(send) {
      this.toCell = send;
      const buffered = this.toCellBuffer;
      this.toCellBuffer = [];
      buffered.forEach((line) => send(line));
    }
    bindClose(close) {
      this.closeCell = close;
    }
    send(line) {
      if (this.closed) return;
      const target = this.toCell;
      if (target === void 0) {
        this.toCellBuffer.push(line);
      } else {
        target(line);
      }
    }
    onLine(handler) {
      this.fromCell = handler;
      const buffered = this.fromCellBuffer;
      this.fromCellBuffer = [];
      buffered.forEach((line) => handler(line));
    }
    receiveFromCell(line) {
      if (this.closed) return;
      const target = this.fromCell;
      if (target === void 0) {
        this.fromCellBuffer.push(line);
      } else {
        target(line);
      }
    }
    finish() {
      if (!this.closed) this.resolveDone();
    }
    fail(error) {
      if (!this.closed) this.rejectDone(error);
    }
    close() {
      if (this.closed) return;
      this.closed = true;
      try {
        this.closeCell?.();
      } finally {
        this.resolveDone();
      }
    }
  };
  var BridgeDriver = class {
    constructor(runId, journal, bridge, conversationId) {
      __publicField(this, "runId", runId);
      __publicField(this, "journal", journal);
      __publicField(this, "bridge", bridge);
      __publicField(this, "conversationId", conversationId);
      __publicField(this, "sink");
      __publicField(this, "seq", 0);
      __publicField(this, "requests", /* @__PURE__ */ new Map());
      __publicField(this, "instanceRequests", /* @__PURE__ */ new Map());
      __publicField(this, "sessions", /* @__PURE__ */ new Map());
      __publicField(this, "seeds", /* @__PURE__ */ new Map());
      __publicField(this, "worlds", /* @__PURE__ */ new Map());
      __publicField(this, "artifacts", /* @__PURE__ */ new Map());
    }
    attach(sink) {
      this.sink = sink;
    }
    owns(requestId) {
      return this.requests.has(requestId) || this.worlds.has(requestId) || this.artifacts.has(requestId) || this.instanceRequests.has(requestId);
    }
    createActorSession(actor, persona, seed) {
      this.bridge.createActor(
        this.runId,
        actor.siteId,
        actor.ordinal,
        JSON.stringify(persona),
        JSON.stringify(seed ?? null)
      );
      if (seed !== void 0) {
        this.seeds.set(`session:${this.runId}:${actor.siteId}@${actor.ordinal}`, JSON.stringify(seed));
      } else {
        this.seeds.delete(`session:${this.runId}:${actor.siteId}@${actor.ordinal}`);
      }
      return Promise.resolve({ id: `session:${this.runId}:${actor.siteId}@${actor.ordinal}` });
    }
    startAsk(session, instance, message) {
      const requestId = `${this.runId}:ask:${++this.seq}`;
      this.requests.set(requestId, instance);
      this.instanceRequests.set(`${instance.siteId}@${instance.ordinal}`, requestId);
      this.sessions.set(`${instance.siteId}@${instance.ordinal}`, session.id);
      this.bridge.startAsk(
        this.runId,
        requestId,
        JSON.stringify({
          sessionId: session.id,
          siteId: instance.siteId,
          ordinal: instance.ordinal,
          instructions: message.instructions,
          typed: message.typed,
          schema: message.schema,
          conversationId: this.conversationId,
          ...this.seeds.get(session.id) === void 0 ? {} : { seedJson: this.seeds.get(session.id) }
        })
      );
      this.seeds.delete(session.id);
    }
    respondToSubmit(instance, verdict) {
      const key = `${instance.siteId}@${instance.ordinal}`;
      const requestId = this.instanceRequests.get(key);
      if (requestId === void 0) return;
      if (verdict.kind === "accept") {
        this.instanceRequests.delete(key);
        this.requests.delete(requestId);
        return;
      }
      this.bridge.continueAsk(requestId, JSON.stringify(verdict));
    }
    cancelAsk(instance) {
      const key = `${instance.siteId}@${instance.ordinal}`;
      const requestId = this.instanceRequests.get(key);
      if (requestId === void 0) return;
      this.instanceRequests.delete(key);
      this.requests.delete(requestId);
      this.bridge.cancelAsk(requestId);
    }
    executeWorldRead(op, args) {
      const requestId = `${this.runId}:world:${++this.seq}`;
      return new Promise((resolve, reject) => {
        this.worlds.set(requestId, { resolve, reject });
        this.bridge.worldRead(requestId, op, JSON.stringify(args));
      });
    }
    executeArtifactPublish(request) {
      const requestId = `${this.runId}:artifact:${++this.seq}`;
      return new Promise((resolve, reject) => {
        this.artifacts.set(requestId, { resolve, reject });
        this.bridge.publishArtifact(requestId, JSON.stringify({ runId: this.runId, request }));
      });
    }
    emit(event) {
      this.bridge.emit(this.runId, JSON.stringify(event));
    }
    askResult(requestId, resultJson) {
      const instance = this.requests.get(requestId);
      if (instance === void 0 || this.sink === void 0) return;
      const result = JSON.parse(resultJson);
      if (result.stats !== void 0) {
        this.sink.askStats(instance, result.stats);
      }
      try {
        switch (result.kind) {
          case "submit":
            this.sink.askSubmitAttempted(instance, result.value);
            this.stampBoundary(instance);
            return;
          case "fail":
            this.requests.delete(requestId);
            this.instanceRequests.delete(`${instance.siteId}@${instance.ordinal}`);
            this.sink.askFailed(instance, new WorkflowError("DriverError", result.error ?? "agent failed"));
            return;
          default:
            this.requests.delete(requestId);
            this.instanceRequests.delete(`${instance.siteId}@${instance.ordinal}`);
            this.sink.askTurnEnded(instance, typeof result.value === "string" ? result.value : "");
            this.stampBoundary(instance);
        }
      } catch (error) {
        this.bridge.log(`askResult sink threw: ${String(error)}`);
      }
    }
    /**
     * After an ask settles, record how many messages the actor session had produced. The engine
     * copies this count into the journal row; a later Amend uses it as the transcript boundary.
     */
    stampBoundary(instance) {
      const sessionId = this.sessions.get(`${instance.siteId}@${instance.ordinal}`);
      if (sessionId === void 0) return;
      const node = this.journal.getNode(this.runId, instance.siteId, instance.ordinal);
      if (node === void 0 || node.status !== "completed") return;
      const count = this.bridge.actorMessageCount(sessionId);
      if (count <= 0) return;
      this.journal.putNode({ ...node, messageBoundary: count });
    }
    worldResult(requestId, ok, payloadJson, error) {
      const pending = this.worlds.get(requestId);
      if (pending === void 0) return;
      this.worlds.delete(requestId);
      if (ok) {
        pending.resolve(payloadJson === "" ? void 0 : JSON.parse(payloadJson));
      } else {
        pending.reject(new WorkflowError("DriverError", error ?? "world read failed"));
      }
    }
    artifactResult(requestId, ok, payloadJson, error) {
      const pending = this.artifacts.get(requestId);
      if (pending === void 0) return;
      this.artifacts.delete(requestId);
      if (ok) {
        pending.resolve(JSON.parse(payloadJson));
      } else {
        pending.reject(new WorkflowError("DriverError", error ?? "artifact publish failed"));
      }
    }
  };
  function snippetAskUnreachable(member) {
    return new WorkflowError(
      "DriverError",
      `Snippet driver received ${member}, but the scratch facade has no agent(), so the ask path must be unreachable. This is a wiring bug.`
    );
  }
  var SnippetDriver = class {
    constructor(runId, bridge) {
      __publicField(this, "runId", runId);
      __publicField(this, "bridge", bridge);
      __publicField(this, "seq", 0);
      __publicField(this, "worlds", /* @__PURE__ */ new Map());
      __publicField(this, "journal", new Journal());
      __publicField(this, "logs", []);
      __publicField(this, "logsTruncated", false);
    }
    owns(requestId) {
      return this.worlds.has(requestId);
    }
    createActorSession() {
      return Promise.reject(snippetAskUnreachable("createActorSession"));
    }
    startAsk() {
      throw snippetAskUnreachable("startAsk");
    }
    respondToSubmit() {
      throw snippetAskUnreachable("respondToSubmit");
    }
    cancelAsk() {
    }
    executeWorldRead(op, args) {
      const requestId = `${this.runId}:world:${++this.seq}`;
      return new Promise((resolve, reject) => {
        this.worlds.set(requestId, { resolve, reject });
        this.bridge.worldRead(requestId, op, JSON.stringify(args));
      });
    }
    emit(event) {
      if (event.type !== "log") return;
      if (this.logs.length >= SNIPPET_MAX_LOGS) {
        this.logsTruncated = true;
        return;
      }
      const message = event.message;
      if (message.length > SNIPPET_MAX_LOG_CHARS) {
        this.logs.push(message.slice(0, SNIPPET_MAX_LOG_CHARS));
        this.logsTruncated = true;
        return;
      }
      this.logs.push(message);
    }
    worldResult(requestId, ok, payloadJson, error) {
      const pending = this.worlds.get(requestId);
      if (pending === void 0) return;
      this.worlds.delete(requestId);
      if (ok) {
        pending.resolve(payloadJson === "" ? void 0 : JSON.parse(payloadJson));
      } else {
        pending.reject(new WorkflowError("DriverError", error ?? "world read failed"));
      }
    }
  };

  // src/android-entry.ts
  async function createIframeRealm() {
    const iframe = document.createElement("iframe");
    iframe.setAttribute("aria-hidden", "true");
    iframe.style.display = "none";
    iframe.src = "about:blank";
    const loaded = new Promise((resolve, reject) => {
      iframe.onload = () => resolve();
      iframe.onerror = () => reject(new Error("workflow cell iframe failed to load"));
    });
    (document.body ?? document.documentElement).appendChild(iframe);
    await loaded;
    const win = iframe.contentWindow;
    if (win === null) throw new Error("workflow cell iframe has no contentWindow");
    return {
      global: win,
      evaluate: (code) => win.eval(code),
      close: () => iframe.remove()
    };
  }
  var runner = new WorkflowRunner({ createRealm: createIframeRealm, bridge: __andmx });
  window.__DWF_RUNNER = Object.freeze({
    start: (configJson) => runner.start(configJson),
    evalSnippet: (configJson) => runner.evalSnippet(configJson),
    askResult: (requestId, resultJson) => runner.askResult(requestId, resultJson),
    worldResult: (requestId, ok, payloadJson, error) => runner.worldResult(requestId, ok, payloadJson, error),
    artifactResult: (requestId, ok, payloadJson, error) => runner.artifactResult(requestId, ok, payloadJson, error),
    fillHole: (runId, fillJson) => runner.fillHole(runId, fillJson),
    openHoles: (runId) => runner.openHoles(runId),
    markMutating: (runId, siteId, ordinal) => runner.markMutating(runId, siteId, ordinal),
    stop: (runId, reason, supersededBy) => runner.stop(runId, reason, supersededBy),
    cancel: (runId) => runner.cancel(runId)
  });
})();
