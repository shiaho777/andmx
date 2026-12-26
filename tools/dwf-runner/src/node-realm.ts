/**
 * node 侧的 realm 构造。**只给对照测试用**——设备侧对应物是 iframe 的 window。
 *
 * 单独成文件是为了让 `cell.ts` 保持平台中立：它不该为了一个测试把 `node:vm` 拉进设备打包。
 */
import vm from "node:vm";
import type { CellRealm } from "./cell.js";

export function nodeRealm(): CellRealm {
  const sandbox = Object.create(null) as Record<string, unknown>;
  const contextified = vm.createContext(sandbox, { name: "cell-realm" }) as Record<string, unknown>;
  return {
    global: contextified,
    evaluate: (code, filename) => vm.runInContext(code, contextified, { filename }),
  };
}
