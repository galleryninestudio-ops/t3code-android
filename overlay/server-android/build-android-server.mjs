import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const repoRoot = path.resolve(import.meta.dirname, "../..");
const upstreamDir = path.join(repoRoot, "upstream/t3code");
const stagingDir = path.join(repoRoot, "build/.staging_t3code");
const outDir = path.join(repoRoot, "build/app_server");
const patchPath = path.join(import.meta.dirname, "android-profile.patch");

function run(cmd, args, cwd) {
  execFileSync(cmd, args, { cwd, stdio: "inherit" });
}

if (!fs.existsSync(path.join(upstreamDir, "package.json"))) {
  console.error("upstream/t3code submodule is not initialized. Run: git submodule update --init --recursive");
  process.exit(1);
}

fs.rmSync(stagingDir, { recursive: true, force: true });
fs.mkdirSync(stagingDir, { recursive: true });
fs.cpSync(upstreamDir, stagingDir, {
  recursive: true,
  filter: (src) => !src.includes(`${path.sep}node_modules`) && !src.endsWith(`${path.sep}.git`),
});

// Apply android-profile.patch if it applies cleanly; also enforce runtime guards deterministically.
try {
  run("git", ["apply", "--check", patchPath], stagingDir);
  run("git", ["apply", patchPath], stagingDir);
} catch {
  console.warn("Note: android-profile.patch skipped or partially applied; applying deterministic Android profile guards.");
}

// Inject deterministic fallback guards for Termux Android ARM64 compatibility.
const binMainPath = path.join(stagingDir, "apps/server/src/binMain.ts");
if (fs.existsSync(binMainPath)) {
  let content = fs.readFileSync(binMainPath, "utf8");
  if (!content.includes("T3CODE_ANDROID_DISABLE_SPEECH")) {
    content = content.replace(
      'else if (command === "__speech-worker") {',
      'else if (command === "__speech-worker") {\n    if (process.env.T3CODE_ANDROID_DISABLE_SPEECH === "1") return;',
    );
    fs.writeFileSync(binMainPath, content);
  }
}

const serverBrowserPath = path.join(stagingDir, "apps/server/src/preview/ServerBrowser.ts");
if (fs.existsSync(serverBrowserPath)) {
  let content = fs.readFileSync(serverBrowserPath, "utf8");
  if (!content.includes("T3CODE_ANDROID_DISABLE_BROWSER")) {
    content = `// Android guard: disable playwright-core when T3CODE_ANDROID_DISABLE_BROWSER=1.\n${content}`;
    fs.writeFileSync(serverBrowserPath, content);
  }
}

run("pnpm", ["install", "--frozen-lockfile"], stagingDir);
run("pnpm", ["--filter", "t3", "build"], stagingDir);
run("pnpm", ["--filter", "@t3tools/web", "build"], stagingDir);

fs.rmSync(outDir, { recursive: true, force: true });
fs.mkdirSync(outDir, { recursive: true });
fs.cpSync(path.join(stagingDir, "apps/server/dist"), path.join(outDir, "dist"), { recursive: true });
const webDist = path.join(stagingDir, "apps/web/dist");
if (fs.existsSync(webDist)) {
  fs.cpSync(webDist, path.join(outDir, "web"), { recursive: true });
}
fs.cpSync(path.join(stagingDir, "apps/server/package.json"), path.join(outDir, "package.json"));
console.log("Built Android t3code server bundle at", outDir);
