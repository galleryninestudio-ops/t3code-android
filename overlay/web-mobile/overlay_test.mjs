import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const dir = import.meta.dirname;
const css = fs.readFileSync(path.join(dir, "mobile.css"), "utf8");
const js = fs.readFileSync(path.join(dir, "android_bridge.js"), "utf8");

// 1. Validate mobile.css contains required mobile rules and touch-target minimums.
assert.match(css, /--t3-android-vvh/);
assert.match(css, /min-height:\s*var\(--t3-android-touch-min\)/);
assert.match(css, /44px/);
assert.match(css, /overscroll-behavior-x:\s*contain/);
assert.match(css, /env\(safe-area-inset-bottom\)/);

// 2. Validate android_bridge.js viewport CSS var update and clipboard bridge fallback.
const props = {};
const listeners = {};
let copiedText = null;
const sandbox = {
  window: null,
  document: {
    documentElement: {
      style: {
        setProperty(k, v) {
          props[k] = v;
        },
      },
    },
  },
  navigator: {
    clipboard: {
      writeText() {
        return Promise.reject(new Error("WebView denied clipboard"));
      },
    },
  },
};
sandbox.window = {
  innerHeight: 800,
  visualViewport: {
    height: 460,
    addEventListener(ev, fn) {
      listeners["vv:" + ev] = fn;
    },
  },
  addEventListener(ev, fn) {
    listeners["win:" + ev] = fn;
  },
  t3AndroidBridge: {
    copyText(val) {
      copiedText = val;
    },
  },
};

vm.runInNewContext(js, sandbox);
assert.equal(props["--t3-android-vvh"], "460px");
sandbox.window.visualViewport.height = 720;
listeners["vv:resize"]();
assert.equal(props["--t3-android-vvh"], "720px");

await sandbox.navigator.clipboard.writeText("hello-t3code");
assert.equal(copiedText, "hello-t3code");
console.log("overlay_test.mjs: all assertions passed");
