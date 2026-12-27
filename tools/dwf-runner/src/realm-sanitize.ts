export const CELL_REALM_SANITIZER = String.raw`(function () {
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

/** 在 realm 里执行净化。必须在 `startCell` 之前调用。 */
export function applyRealmSanitizer(realm: {
  evaluate(code: string, filename: string): unknown;
}): void {
  realm.evaluate(CELL_REALM_SANITIZER, "cell-realm-sanitize.js");
}
