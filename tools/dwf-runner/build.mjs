import { build } from "esbuild";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
await build({
  absWorkingDir: here,
  bundle: true,
  entryPoints: [resolve(here, "src/android-entry.ts")],
  format: "iife",
  outfile: resolve(here, "../../app/src/main/assets/dwf/runner.js"),
  platform: "browser",
  target: "es2020",
});
await build({
  absWorkingDir: here,
  bundle: true,
  entryPoints: ["probe.ts", "cell-probe.ts", "host-probe.ts", "runner-probe.ts"].map((file) =>
    resolve(here, file),
  ),
  outdir: resolve(here, "dist"),
  outExtension: { ".js": ".cjs" },
  format: "cjs",
  platform: "node",
  target: "node22",
});
