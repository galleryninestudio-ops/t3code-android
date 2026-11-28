import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const repoRoot = path.resolve(import.meta.dirname, "../..");
const upstreamDir = path.join(repoRoot, "upstream/t3code");
const stagingDir = path.join(os.homedir(), ".cache/t3code-build");
const outDir = path.join(repoRoot, "build/app_server");
const patchPath = path.join(import.meta.dirname, "android-profile.patch");

function run(cmd, args, cwd, extraEnv = {}) {
  execFileSync(cmd, args, {
    cwd,
    stdio: "inherit",
    env: { ...process.env, ...extraEnv },
  });
}

function cpDereferenced(src, dest) {
  fs.cpSync(src, dest, { recursive: true, dereference: true });
}

function patchFileOnce(filePath, marker, replacer) {
  if (!fs.existsSync(filePath)) return;
  const orig = fs.readFileSync(filePath, "utf8");
  if (orig.includes(marker)) return;
  const next = replacer(orig);
  if (next !== orig) {
    fs.writeFileSync(filePath, next);
  }
}

if (!fs.existsSync(path.join(upstreamDir, "package.json"))) {
  console.error("upstream/t3code submodule is not initialized. Run: git submodule update --init --recursive");
  process.exit(1);
}

// Sync upstream source into ext4 staging while preserving cached node_modules.
function syncTreeWithoutNodeModules(srcDir, dstDir) {
  fs.mkdirSync(dstDir, { recursive: true });
  for (const ent of fs.readdirSync(srcDir, { withFileTypes: true })) {
    if (ent.name === ".git" || ent.name === "node_modules") continue;
    const src = path.join(srcDir, ent.name);
    const dst = path.join(dstDir, ent.name);
    if (ent.isDirectory()) {
      syncTreeWithoutNodeModules(src, dst);
    } else {
      fs.copyFileSync(src, dst);
    }
  }
}

const hadNodeModules =
  fs.existsSync(path.join(stagingDir, "node_modules/.modules.yaml")) &&
  fs.existsSync(path.join(stagingDir, "apps/web/node_modules/@vitejs/plugin-react")) &&
  fs.existsSync(path.join(stagingDir, "apps/server/node_modules/effect"));
fs.rmSync(path.join(stagingDir, ".git"), { recursive: true, force: true });
syncTreeWithoutNodeModules(upstreamDir, stagingDir);
if (process.platform === "android") {
  try {
    execFileSync("chmod", ["-R", "u+rwX", stagingDir], { stdio: "ignore" });
  } catch {
    // best-effort permission normalization when copying from shared storage
  }
}

try {
  run("git", ["init", "-q"], stagingDir);
  run("git", ["apply", "--check", patchPath], stagingDir);
  run("git", ["apply", patchPath], stagingDir);
} catch {
  console.warn("Note: android-profile.patch skipped or partially applied; applying deterministic Android profile guards.");
}

// 1. Disable desktop speech worker on Android profile.
patchFileOnce(
  path.join(stagingDir, "apps/server/src/binMain.ts"),
  "T3CODE_ANDROID_DISABLE_SPEECH",
  (s) =>
    s.replace(
      'else if (command === "__speech-worker") {',
      'else if (command === "__speech-worker") {\n    if (process.env.T3CODE_ANDROID_DISABLE_SPEECH === "1") return;',
    ),
);

// 2. Skip parent-PID poll shutdown on Android when setsid / supervisor spawns server.
patchFileOnce(
  path.join(stagingDir, "apps/server/src/launcherWatch.ts"),
  "T3CODE_ANDROID_NO_LAUNCHER_WATCH",
  (s) =>
    s.replace(
      'if (platform === "win32" || launcherPid <= 1) return yield* Effect.never;',
      'if (platform === "win32" || launcherPid <= 1 || process.env.T3CODE_ANDROID_NO_LAUNCHER_WATCH === "1") return yield* Effect.never;',
    ),
);

// 3. Fallback cleanly when Android SELinux denies hardlink(2) (EACCES) in app data directories.
patchFileOnce(
  path.join(stagingDir, "apps/server/src/environment/ServerEnvironment.ts"),
  "t3code-android link fallback",
  (s) =>
    s.replace(
      `      yield* fileSystem.link(tempPath, destinationPath).pipe(\n        Effect.catchIf(\n          (cause) => cause.reason._tag === "AlreadyExists",\n          () => Effect.void,\n        ),\n      );`,
      `      // t3code-android link fallback: Android SELinux blocks linkat(2) with EACCES.\n      yield* fileSystem.link(tempPath, destinationPath).pipe(\n        Effect.catchIf(\n          (cause) => cause.reason._tag === "AlreadyExists",\n          () => Effect.void,\n        ),\n        Effect.catchIf(\n          (cause) => cause.reason._tag === "PermissionDenied",\n          () =>\n            fileSystem.exists(destinationPath).pipe(\n              Effect.flatMap((exists) =>\n                exists ? Effect.void : fileSystem.rename(tempPath, destinationPath),\n              ),\n            ),\n        ),\n      );`,
    ),
);

patchFileOnce(
  path.join(stagingDir, "apps/server/src/auth/ServerSecretStore.ts"),
  "t3code-android link fallback",
  (s) =>
    s.replace(
      "yield* fileSystem.link(tempPath, secretPath);",
      `// t3code-android link fallback: Android SELinux blocks linkat(2) with EACCES.\n          yield* fileSystem.link(tempPath, secretPath).pipe(\n            Effect.catchIf(\n              (cause) => cause.reason._tag === "PermissionDenied",\n              () => fileSystem.rename(tempPath, secretPath),\n            ),\n          );`,
    ),
);

// 4. Mark ServerBrowser.ts for Android profile visibility.
patchFileOnce(
  path.join(stagingDir, "apps/server/src/preview/ServerBrowser.ts"),
  "T3CODE_ANDROID_DISABLE_BROWSER",
  (s) => `// Android guard: disable playwright-core when T3CODE_ANDROID_DISABLE_BROWSER=1.\n${s}`,
);

if (!hadNodeModules) {
  run(
    "pnpm",
    [
      "install",
      "--frozen-lockfile",
      "--package-import-method=copy",
      "--ignore-scripts",
      "--filter",
      "t3...",
      "--filter",
      "@t3tools/web...",
    ],
    stagingDir,
  );
}

// Ensure matching @rolldown/binding-android-arm64@1.2.19 when running on Android ARM64.
if (process.platform === "android" && process.arch === "arm64") {
  const mismatchSlot = path.join(
    stagingDir,
    "node_modules/.pnpm/@rolldown+binding-android-arm64@1.0.0-rc.17/node_modules/@rolldown/binding-android-arm64/rolldown-binding.android-arm64.node",
  );
  const stampFile = path.join(stagingDir, "node_modules/.t3-rolldown-1.2.19");
  if (fs.existsSync(mismatchSlot) && !fs.existsSync(stampFile)) {
    const tmpPack = path.join(stagingDir, ".tmp-rolldown-1219");
    fs.rmSync(tmpPack, { recursive: true, force: true });
    fs.mkdirSync(tmpPack, { recursive: true });
    run("npm", ["pack", "@rolldown/binding-android-arm64@1.2.19"], tmpPack);
    const tgz = fs.readdirSync(tmpPack).find((f) => f.endsWith(".tgz"));
    if (tgz) {
      run("tar", ["-xzf", tgz], tmpPack);
      fs.copyFileSync(path.join(tmpPack, "package/rolldown-binding.android-arm64.node"), mismatchSlot);
      fs.writeFileSync(stampFile, "1.2.19\n");
    }
    fs.rmSync(tmpPack, { recursive: true, force: true });
  }
}

console.log("=== Building @t3tools/web ===");
const viteCli = path.join(stagingDir, "node_modules/.pnpm/node_modules/vite/dist/vite/bin/vite.js");
run(
  process.execPath,
  [viteCli, "build", "--configLoader", "runner"],
  path.join(stagingDir, "apps/web"),
  { T3CODE_WEB_SOURCEMAP: "0" },
);

console.log("=== Building t3 server (tsdown) ===");
const tsdownEntry = path.join(stagingDir, "node_modules/.pnpm/node_modules/vite/dist/tsdown/index.js");
run(
  process.execPath,
  [
    "--experimental-strip-types",
    "--input-type=module",
    "-e",
    `import { build } from ${JSON.stringify(tsdownEntry)};\n` +
      `import viteCfg from "./vite.config.ts";\n` +
      `await build({ ...viteCfg.pack, sourcemap: false });\n`,
  ],
  path.join(stagingDir, "apps/server"),
);

console.log("=== Staging build/app_server (flat, zero symlinks) ===");
fs.rmSync(outDir, { recursive: true, force: true });
fs.mkdirSync(path.join(outDir, "dist"), { recursive: true });
cpDereferenced(path.join(stagingDir, "apps/server/dist"), path.join(outDir, "dist"));

const webDist = path.join(stagingDir, "apps/web/dist");
if (!fs.existsSync(path.join(webDist, "index.html"))) {
  throw new Error(`Missing built web UI at ${webDist}`);
}
cpDereferenced(webDist, path.join(outDir, "dist/client"));
fs.copyFileSync(path.join(stagingDir, "apps/server/package.json"), path.join(outDir, "package.json"));

const nodeModulesOut = path.join(outDir, "node_modules");
fs.mkdirSync(nodeModulesOut, { recursive: true });

// Stage pure-JS runtime externals (undici) without symlinks.
const { createRequire } = await import("node:module");
const serverReq = createRequire(path.join(stagingDir, "apps/server/package.json"));
for (const pkgName of ["undici"]) {
  const pkgJsonPath = serverReq.resolve(`${pkgName}/package.json`);
  cpDereferenced(path.dirname(pkgJsonPath), path.join(nodeModulesOut, pkgName));
}

// Stage Android ripgrep/fs implementation of @ff-labs/fff-node (FileFinder).
const fffDir = path.join(nodeModulesOut, "@ff-labs/fff-node");
fs.mkdirSync(fffDir, { recursive: true });
fs.writeFileSync(
  path.join(fffDir, "package.json"),
  JSON.stringify({ name: "@ff-labs/fff-node", version: "0.11.0-android", main: "index.cjs" }, null, 2),
);
fs.writeFileSync(
  path.join(fffDir, "index.cjs"),
  `const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");

function walkFallback(root, acc, limit = 5000) {
  const stack = [root];
  while (stack.length > 0 && acc.length < limit) {
    const cur = stack.pop();
    let entries;
    try {
      entries = fs.readdirSync(cur, { withFileTypes: true });
    } catch {
      continue;
    }
    for (const ent of entries) {
      if (ent.name === ".git" || ent.name === "node_modules") continue;
      const full = path.join(cur, ent.name);
      if (ent.isDirectory()) {
        stack.push(full);
      } else if (ent.isFile()) {
        acc.push(path.relative(root, full));
      }
    }
  }
}

class FileFinder {
  static create({ basePath }) {
    return { ok: true, value: new FileFinder(basePath) };
  }
  constructor(basePath) {
    this.basePath = basePath;
    this._files = null;
  }
  _scan() {
    if (this._files) return this._files;
    try {
      const out = execFileSync("rg", ["--files", "--hidden", "--glob", "!.git"], {
        cwd: this.basePath,
        encoding: "utf8",
        maxBuffer: 8 * 1024 * 1024,
      });
      this._files = out.split(/\\r?\\n/).filter(Boolean);
    } catch {
      const acc = [];
      walkFallback(this.basePath, acc);
      this._files = acc;
    }
    return this._files;
  }
  fileSearch(query, opts = {}) {
    const q = (query || "").toLowerCase();
    const limit = opts.pageSize || 100;
    const all = this._scan();
    const items = all
      .filter((p) => !q || p.toLowerCase().includes(q))
      .slice(0, limit)
      .map((relativePath) => ({
        relativePath,
        fileName: path.basename(relativePath),
        size: 0,
        modified: 0,
        isBinary: false,
        gitStatus: "clean",
      }));
    return { ok: true, value: { items, totalMatched: items.length, totalFiles: all.length } };
  }
  refreshGitStatus() {
    return { ok: true, value: undefined };
  }
  scanFiles() {
    this._files = null;
    this._scan();
    return { ok: true, value: undefined };
  }
  isScanning() {
    return { ok: true, value: false };
  }
  waitForScan() {
    return { ok: true, value: true };
  }
  liveGrep() {
    return { ok: true, value: { items: [], totalMatched: 0, nextCursor: null } };
  }
  destroy() {}
}

module.exports = { FileFinder };
`,
);

// Stage Android safe shims for desktop-only native addons.
const ptyDir = path.join(nodeModulesOut, "node-pty");
fs.mkdirSync(ptyDir, { recursive: true });
fs.writeFileSync(
  path.join(ptyDir, "package.json"),
  JSON.stringify({ name: "node-pty", version: "1.2.0-android", main: "index.cjs" }, null, 2),
);
fs.writeFileSync(
  path.join(ptyDir, "index.cjs"),
  `module.exports = { spawn() { throw new Error("node-pty native addon disabled on Android"); } };\n`,
);

for (const stubPkg of ["ffi-rs", "playwright-core", "transcribe-cpp", "@cursor/sdk"]) {
  const dir = path.join(nodeModulesOut, stubPkg);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(
    path.join(dir, "package.json"),
    JSON.stringify({ name: stubPkg, version: "0.0.0-android", main: "index.cjs" }, null, 2),
  );
  fs.writeFileSync(path.join(dir, "index.cjs"), "module.exports = {};\n");
}

console.log("Built Android t3code server + web UI bundle at", outDir);
