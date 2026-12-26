import ts from "typescript";
import { common, workflow } from "./facade";
import { schemaFor } from "./schema";

declare const ANDMX_LIB: string;
const target = ts.ScriptTarget.ES2020;
const libs = ts.createSourceFile("lib.d.ts", ANDMX_LIB, target, true);
const ops = new Map(
  Object.entries({
    "files.read": "read",
    "files.glob": "glob",
    "files.grep": "grep",
    "git.changedFiles": "git-changed-files",
    "git.status": "git-status",
    "git.diff": "git-diff",
    "git.log": "git-log",
    "world.run": "run",
  }),
);
const literal = (node?: ts.Node) => (node && ts.isStringLiteralLike(node) ? node.text : undefined);
const compileJs = (text: string) =>
  ts
    .transpileModule(text, {
      compilerOptions: { target, module: ts.ModuleKind.None, removeComments: true },
    })
    .outputText.trim();

function build(script: string, snippet = false) {
  const file = ts.createSourceFile("task.ts", "async function task(){\n" + script + "\n}", target, true);
  const files = new Map([
    ["task.ts", file],
    ["lib.d.ts", libs],
    ["api.d.ts", ts.createSourceFile("api.d.ts", common + (snippet ? "" : workflow), target, true)],
  ]);
  const host: ts.CompilerHost = {
    getSourceFile: (name) => files.get(name),
    fileExists: (name) => files.has(name),
    getDefaultLibFileName: () => "lib.d.ts",
    getCurrentDirectory: () => "",
    useCaseSensitiveFileNames: () => true,
    getCanonicalFileName: (name) => name,
    getNewLine: () => "\n",
    readFile: (name) => files.get(name)?.text,
    writeFile() {},
  };
  const program = ts.createProgram(
    [...files.keys()],
    { target, noLib: true, strict: true, skipLibCheck: true },
    host,
  );
  const checker = program.getTypeChecker();
  const loc = (pos: number) => {
    const { line, character } = file.getLineAndCharacterOfPosition(pos);
    return { line: Math.max(1, line), column: character + 1 };
  };
  const diagnostics = [...program.getSyntacticDiagnostics(file), ...program.getSemanticDiagnostics(file)].map(
    (d) => ({
      code: d.code,
      message: ts.flattenDiagnosticMessageText(d.messageText, "\n"),
      ...loc(d.start ?? 0),
    }),
  );
  const error = (node: ts.Node, code: number, message: string) => {
    diagnostics.push({ code, message, ...loc(node.getStart()) });
  };
  const actors: any[] = [],
    nodes: any[] = [],
    edges: any[] = [],
    askSpecs: any[] = [];
  const declaredArtifacts: any[] = [],
    modelReferences: any[] = [],
    sitePhases: any[] = [];
  const commands = new Set<string>(),
    phases = new Set<string>(),
    holes: Record<string, string> = {};
  const sites = new Map<ts.CallExpression, { id: string; kind: string; key: string }>();
  const counts = new Map<string, number>(),
    outputs = new Map<ts.Symbol, string>();
  let phase = "";
  const reference = (arg: ts.Expression) => {
    const name = literal(arg);
    if (name) modelReferences.push({ name, ...loc(arg.getStart()) });
    else if (!ts.isIdentifier(arg)) error(arg, 9010, "Use a literal model name or a model binding");
  };
  function scan(n: ts.Node): void {
    if (ts.isIdentifier(n) && /^(__host|__emitLine|eval|Function)$/.test(n.text))
      error(n, 9001, "Reserved workflow binding");
    if (n.kind === ts.SyntaxKind.ImportKeyword) error(n, 9001, "Imports are unavailable inside workflows");
    if (!ts.isCallExpression(n)) return ts.forEachChild(n, scan);
    const callee = n.expression;
    const key = callee.getText(file);
    const args = n.arguments;
    const label = literal(args[0]);
    const method = ts.isPropertyAccessExpression(callee) ? callee.name.text : "";
    let kind = "";
    if (key === "agent") kind = "actor";
    else if (method === "ask") kind = "ask";
    else if (ops.has(key)) kind = "world-read";
    else if (key.startsWith("artifact.")) kind = "artifact";
    else if (["phase", "report", "log", "hole", "model"].includes(key)) kind = key;
    if (!kind) return ts.forEachChild(n, scan);
    const count = (counts.get(kind) ?? 0) + 1;
    counts.set(kind, count);
    const id = kind + "#" + count;
    sites.set(n, { id, kind, key });
    const pos = loc(n.getStart());
    if (kind === "phase") {
      if (!label || !ts.isExpressionStatement(n.parent))
        error(n, 9004, "Use phase with a literal name as a statement");
      else {
        phase = label;
        phases.add(phase);
      }
    }
    if (phase) sitePhases.push([id, phase]);
    if (key === "world.run") {
      if (!label) error(n, 9003, "world.run requires a literal command");
      else commands.add(label);
    }
    if (kind === "model" && args.length) reference(args[0]);
    if (kind === "actor") {
      if (label && actors.some((a) => a.name === label)) error(n, 9005, "Duplicate actor name " + label);
      const options = args[1];
      if (options && ts.isObjectLiteralExpression(options)) {
        for (const p of options.properties) {
          if (
            ts.isPropertyAssignment(p) &&
            p.name.getText(file) === "model" &&
            !ts.isCallExpression(p.initializer)
          )
            reference(p.initializer);
        }
      }
      actors.push({ id, name: label, loc: pos });
    }
    if (kind === "artifact") {
      if (!label) error(n, 9007, "Use a literal artifact id");
      const existing = declaredArtifacts.find((a) => a.id === label);
      if (existing && existing.kind !== method) error(n, 9009, "Artifact id has conflicting kinds");
      if (!existing) declaredArtifacts.push({ id: label, kind: method });
    }
    if (kind === "hole" && !label) error(n, 9012, "Use a literal hole name");
    let schema: any;
    if (kind === "ask") {
      const result = n.typeArguments?.[0];
      if (result) {
        try {
          schema = schemaFor(checker, result);
        } catch (e) {
          error(result, 9002, String(e));
        }
      }
      askSpecs.push([
        id,
        {
          typed: !!schema && schema.type !== "string",
          schema: schema?.type === "string" ? undefined : schema,
        },
      ]);
    }
    let parent = n.parent;
    while (ts.isAwaitExpression(parent) || ts.isParenthesizedExpression(parent)) parent = parent.parent;
    if (ts.isVariableDeclaration(parent)) {
      const symbol = checker.getSymbolAtLocation(parent.name);
      if (symbol) outputs.set(symbol, id);
    }
    if (["ask", "world-read", "hole"].includes(kind)) {
      const receiver = ts.isPropertyAccessExpression(callee) ? callee.expression : undefined;
      const actor = receiver && outputs.get(checker.getSymbolAtLocation(receiver)!);
      const possible = actor ? [actor] : actors.map((a) => a.id);
      nodes.push({
        id,
        kind,
        loc: pos,
        label: kind === "ask" ? receiver?.getText(file) : (label ?? key),
        actors: kind === "ask" ? possible : [],
        within: phase || undefined,
      });
      const deps = new Set<string>();
      function collect(arg: ts.Node) {
        const dep = ts.isIdentifier(arg) && outputs.get(checker.getSymbolAtLocation(arg)!);
        if (dep && !dep.startsWith("actor#") && dep !== id) deps.add(dep);
        ts.forEachChild(arg, collect);
      }
      args.forEach(collect);
      for (const from of deps)
        edges.push({
          from,
          to: id,
          kind: "data",
          exact: true,
          type: checker.typeToString(checker.getTypeAtLocation(args[0])),
        });
      if (!deps.size) edges.push({ from: "source", to: id, kind: "data", exact: false });
    }
    ts.forEachChild(n, scan);
  }
  scan(file);
  diagnostics.sort((a, b) => a.line - b.line || a.column - b.column);
  const base = {
    ok: diagnostics.length === 0,
    diagnostics,
    declaredArtifacts,
    modelReferences,
    worldRunCommands: [...commands],
  };
  if (!base.ok) return base;
  const body = (file.statements[0] as ts.FunctionDeclaration).body!;
  const print = ts.createPrinter({ removeComments: true });
  const tx = ts.transform(body, [
    (context) => {
      const f = context.factory;
      const str = (v: string) => f.createStringLiteral(v);
      const visit: ts.Visitor = (node) => {
        if (!ts.isCallExpression(node) || !sites.has(node)) return ts.visitEachChild(node, visit, context);
        const { id, kind, key } = sites.get(node)!;
        const call = ts.visitEachChild(node, visit, context);
        const args = [...call.arguments];
        const method = (name: string, ...values: ts.Expression[]) =>
          f.createCallExpression(
            f.createPropertyAccessExpression(f.createIdentifier("__host"), name),
            undefined,
            values,
          );
        switch (kind) {
          case "model":
            return args[0];
          case "actor":
            return method("createActor", str(id), ...args);
          case "ask":
            return method(
              "ask",
              str(id),
              (call.expression as ts.PropertyAccessExpression).expression,
              ...args,
            );
          case "world-read":
            return method("worldRead", str(id), str(ops.get(key)!), f.createArrayLiteralExpression(args));
          case "artifact":
            return method("artifact", str(id), str(key.slice(9)), f.createArrayLiteralExpression(args));
          case "phase":
            return method("phase", ...args);
          case "report":
            return method("report", str(id), ...args);
          case "log":
            return method("log", ...args);
          case "hole": {
            const fn = args[1];
            if (fn && (ts.isArrowFunction(fn) || ts.isFunctionExpression(fn))) {
              holes[id] = compileJs("(" + print.printNode(ts.EmitHint.Expression, fn, file) + ")").replace(
                /;$/,
                "",
              );
              return f.createCallExpression(f.createParenthesizedExpression(fn), undefined, []);
            }
            const wait = method("hole", str(id), ...args);
            const evaluate = f.createArrowFunction(
              undefined,
              undefined,
              [f.createParameterDeclaration(undefined, undefined, "body")],
              undefined,
              undefined,
              f.createCallExpression(f.createIdentifier("eval"), undefined, [f.createIdentifier("body")]),
            );
            return f.createCallExpression(f.createPropertyAccessExpression(wait, "then"), undefined, [
              evaluate,
            ]);
          }
        }
        return call;
      };
      return (root) => ts.visitNode(root, visit) as ts.Block;
    },
  ]);
  const printed = print.printNode(ts.EmitHint.Unspecified, tx.transformed[0], file);
  tx.dispose();
  const code = compileJs(printed.slice(1, -1));
  const lowered = { code, siteIds: [...sites.values()].map((s) => s.id), holeBodies: holes };
  for (const node of nodes)
    if (!edges.some((e) => e.from === node.id))
      edges.push({ from: node.id, to: "sink", kind: "data", exact: false });
  const graph = {
    nodes: [{ id: "source", kind: "source" }, ...nodes, { id: "sink", kind: "sink" }],
    actors,
    edges,
  };
  const steps = nodes.map((n) => ({ ...n, lane: n.actors[0], region: n.within ?? "task" }));
  const flow = {
    nodes: graph.nodes,
    edges: graph.nodes.slice(1).map((node, i) => ({ from: graph.nodes[i].id, to: node.id, kind: "order" })),
  };
  return {
    ...base,
    graph,
    flow,
    causality: { steps, lanes: actors, edges },
    handoff: { nodes, edges: edges.filter((e) => e.exact) },
    sitePhases,
    phaseNames: [...phases],
    askSpecs,
    lowered,
  };
}

function analyze(script: string) {
  const { lowered, askSpecs, sitePhases, ...summary } = build(script) as any;
  return summary;
}
Object.assign(globalThis, {
  __DWF: {
    analyze,
    prepare: build,
    lower: build,
    analyzeFull(script: string) {
      const tree = ts.createSourceFile("task.ts", script, target, false);
      return { ...build(script), core: tree };
    },
    compile(script: string) {
      const { ok, diagnostics } = build(script);
      return { ok, diagnostics };
    },
    prepareSnippet(script: string) {
      const result = build(script, true) as any;
      return { ok: result.ok, diagnostics: result.diagnostics, lowered: result.lowered?.code, askSpecs: [] };
    },
  },
});
