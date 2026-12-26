import { build } from "esbuild";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { builtinModules } from "node:module";
import ts from "typescript";

const here = dirname(fileURLToPath(import.meta.url));
const lib = dirname(ts.getDefaultLibFilePath({ target: ts.ScriptTarget.ES2020 }));
const libraries = new Map();
function include(name) {
  if (libraries.has(name)) return;
  const source = readFileSync(resolve(lib, "lib." + name + ".d.ts"), "utf8");
  libraries.set(name, source);
  for (const ref of ts.preProcessFile(source).libReferenceDirectives) include(ref.fileName);
}
include("es2020");
await build({
  absWorkingDir: here,
  entryPoints: [resolve(here, "entry.ts")],
  outfile: resolve(here, "../../app/src/main/assets/dwf/analyzer.js"),
  bundle: true,
  define: {
    ANDMX_LIB: JSON.stringify([...libraries.values()].join("\n")),
    "process.env.NODE_ENV": '"production"',
  },
  external: [...builtinModules, "node:*"],
  format: "iife",
  minify: true,
  platform: "browser",
  target: "es2020",
});
