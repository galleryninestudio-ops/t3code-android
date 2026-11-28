# T3 Code Android Standalone (`t3code-android`)

*   **Author:** galleryninestudio-ops
*   **Status:** Approved
*   **Date:** 2026-11-28

--------------------------------------------------------------------------------

## Overview

`t3code-android` is a standalone, GitHub-distributed Android application that runs `pingdotgg/t3code` locally on an unrooted Android ARM64 device without requiring a separate desktop host or an external Termux installation.

It packages three coordinated layers into one sideloaded APK (`targetSdk = 28`, 10-character `applicationId` `com.t3code` for release and `dev.t3code` for debug):
1. A Termux-compatible local Linux environment provisioned on first launch using `SantoshKurmi/antigem`'s in-place byte-for-byte path/ELF relocation (`TermuxRelocation`) and a wake-locked Android foreground service (`DaemonSupervisor`).
2. An Android ARM64 build of `pingdotgg/t3code`'s `apps/server` (`t3`) running locally on `127.0.0.1` using `t3code`'s `loopback-browser` one-time-token session cookie authentication.
3. A mobile-adapted overlay over `t3code`'s `apps/web` React UI hosted inside an Android `WebView`, paired with native Kotlin onboarding, one-tap CLI agent installation/updates (`Claude Code`, `OpenAI Codex`, `OpenCode`), OAuth/Custom Tabs login handling, an outbound loopback provider proxy backed by Android Keystore, and a read-only diagnostics and single-prompt recovery sheet.

--------------------------------------------------------------------------------

## The Problem

Today, `pingdotgg/t3code` operates as a local control plane for AI coding agents by running a Node.js server (`apps/server`) on a workstation (`macOS`, `Linux`, or `Windows`) and serving `apps/web` or remote mobile clients (`apps/mobile`) paired to that host. On Android:

1. **No standalone on-device execution:** Existing `t3code` mobile workflows act as remote clients paired to an always-on desktop or cloud host. Running `t3code` directly on a phone requires manually installing Termux, Node.js `>=22.16`, Git, `glibc` shims (for binaries like `claude`), and Android ARM64 builds or fallbacks for `node-pty`, `ffi-rs` (Rust N-API FFI bindings), and `@ff-labs/fff-node` (fuzzy file finder).
2. **Desktop-first UI layout:** `t3code`'s `apps/web` interface targets wide screens (persistent sidebars, multi-pane diff/terminal layouts, hover controls) whose viewports overflow or lose usable height on portrait phone screens when the soft keyboard opens.
3. **Android OS packaging and lifecycle barriers:** Android 10+ (`targetSdk >= 29`) blocks `execve` on binaries unpacked into writable app directories, Android's Low Memory Killer Daemon (LMKD) and Android 12+ Phantom Process Killer terminate background child processes, and Termux `.deb` packages hardcode `/data/data/com.termux`.

`t3code-android` addresses these barriers by adopting `SantoshKurmi/antigem`'s `targetSdk = 28` + 10-byte package relocation architecture (`com.termux` -> `com.t3code`), packaging an Android ARM64 `t3code` server profile under a ref-counted foreground service, adapting `apps/web` for portrait mobile screens via an injected overlay, and providing native Kotlin CLI/provider setup and diagnostics.

--------------------------------------------------------------------------------

## Goals

*   **Standalone On-Device Execution:** Boot `pingdotgg/t3code` (`apps/server` + `apps/web`) and supported CLI agents on an unrooted Android ARM64 primary-user (`user 0`) device with no external Termux app or remote PC.
*   **Staged, Verified Termux Bootstrap & Relocation:** Provide a single default first-launch installation flow (plus advanced minimal Termux bootstrap and local ZIP backup/restore options) using temporary staging, SHA-256 verification, atomic directory swaps, `TermuxRelocation` (`com.termux` -> 10-char `applicationId`), and a `relocate-debs` hook for `apt`/`dpkg`.
*   **Native Addon & `glibc` Compatibility:** Provide Android ARM64 support for `node-pty` (Termux build with `child_process` fallback when PTY is not requested), direct `rg --files`/`fs.readdir` replacement for `@ff-labs/fff-node`, feature-flag/stub guards disabling `ffi-rs`, `transcribe-cpp`, and `playwright-core`, and `glibc` loader isolation for `glibc`-linked CLIs (`claude`).
*   **Mobile-Adapted `t3code` UI:** Render `t3code`'s `apps/web` inside an Android `WebView` with an injected responsive CSS/JS overlay (leveraging `AppSidebarLayout`'s mobile drawer, touch target sizing, and `adjustResize` / `visualViewport` keyboard insets) and native bridges (SAF archive/folder import-export, clipboard fallback, Custom Tabs OAuth).
*   **One-Tap CLI & Provider Management (v1):** Install, update, and authenticate `Claude Code`, `OpenAI Codex`, and `OpenCode` in `files/home/toolchains/` (outside `$PREFIX`) using pinned recipes, OAuth/device-code interception, and Android Keystore-backed custom OpenAI/Anthropic-compatible provider config via an outbound loopback proxy.
*   **Process Supervision, Security, & Diagnostics:** Supervise background runs via a single-process ref-counted `PARTIAL_WAKE_LOCK` foreground service driven by `OrchestrationV2` turn sub-states, `PGID` cleanup, `t3code`'s `one-time-token` session cookie auth, and a read-only live log + scrubbed diagnostic ZIP export + single-prompt recovery sheet for Kotlin-run CLI setup/login subprocesses.

--------------------------------------------------------------------------------

## Non-Goals

*   **Full Embedded Multi-Tab PTY Terminal UI:** Deferred to post-v1 (v1 provides only a non-interactive live log viewer and a single-line stdin prompt modal for Kotlin-run CLI installers/logins).
*   **Built-In Localhost Preview Browser:** Deferred to post-v1 (external localhost URLs open via Android browser intents).
*   **Remote / LAN Server Exposure & Multi-Device Sync:** Deferred to post-v1 (`127.0.0.1` loopback only in v1).
*   **Git Checkpoints UI:** Snapshot-based pre-turn Git rollback checkpoints are deferred to post-v1 (v1 uses `t3code`'s native diff/worktree/PR UI and startup `.git/**/*.lock` confirmation recovery).
*   **Full AntiGem IDE / Voice / Overlay Suite:** Native Kotlin code editor, Jarvis voice assistant, floating chat bubbles, mini-apps runtime, and full `agy_ide_bridge` are excluded.
*   **Google Play Store Distribution & Multi-User/Work Profiles:** Excluded because `targetSdk = 28` is required for writable `$PREFIX` binary execution (GitHub Releases `arm64-v8a` sideload only) and `TermuxRelocation` assumes `/data/data/<10-char-id>` (`user 0`).

--------------------------------------------------------------------------------

## Open Questions

*   **External Release Hashes & Upstream CLI Package Pins (Deferred to Phase B/C Build):** Exact SHA-256 checksums for `t3code-rootfs-arm64.zip` and `glibc-min-arm64.tar.xz` and exact tested `npm`/binary versions for `claude-code`, `codex`, `opencode`, and `node-pty-android-arm64` will be pinned when generating the first CI artifacts.

--------------------------------------------------------------------------------

## Critical User Journeys (CUJs)

### CUJ 1: First-Launch Standalone Bootstrap & Server Start

*   **Given:** A user sideloads `t3code-android` (`com.t3code`) on an Android ARM64 primary-user (`user 0`) device with no external Termux app installed and at least `2.5 GB` free internal storage.
*   **When:** The user opens the app, completes OS permission onboarding (`POST_NOTIFICATIONS`, battery optimization exemption), and taps the default **Install Environment** option (or expands **Advanced** to pick minimal Termux bootstrap or local ZIP restore).
*   **Then:** The app checks free space, downloads and SHA-256-verifies the archive into a staging directory, runs `TermuxRelocation` (`com.termux` -> `com.t3code`), atomically swaps `$PREFIX`, extracts `assets/app_server/` into `files/app_server/`, starts the foreground service + local `t3code` server on `127.0.0.1:<port>`, exchanges `one-time-token` into `CookieManager`, and displays the mobile-adapted `t3code` UI.

### CUJ 2: One-Tap CLI Agent Setup, OAuth Login, & Custom Provider

*   **Given:** The local Termux environment and `t3code` server are running.
*   **When:** The user opens **Agents & Providers**, installs `Claude Code`, `Codex`, or `OpenCode`, triggers login (OAuth or device code) or saves a custom OpenAI/Anthropic-compatible API base URL and key.
*   **Then:** `CliCatalogManager` installs the pinned agent version into `files/home/toolchains/` (with `glibc` wrapper if needed), stores the API key in Android Keystore (`SecretStore`) exposed only via `ProviderProxy` (`127.0.0.1:<proxyPort>`), intercepts OAuth URLs/device codes via `HeadlessPtyMediator` (`CustomTabsIntent` + copyable code card), and updates active provider routing immediately without restarting `apps/server`.

### CUJ 3: Mobile Coding Session & Background Recovery

*   **Given:** The user imports a repository into `files/home/workspaces/` and starts an agent turn in the mobile-adapted WebView UI.
*   **When:** The user switches apps or locks the screen while the agent executes tools, pauses for tool approval, or the OS kills the WebView renderer / child process under memory pressure.
*   **Then:** `DaemonSupervisor` holds `PARTIAL_WAKE_LOCK` only while `OrchestrationV2` reports an `EXECUTING` turn (releasing it during `AWAITING_USER_INPUT` / `AWAITING_OAUTH`), notifies the user on completion or approval wait, destroys/recreates the WebView cleanly on background/foreground cycles while preserving the `CookieManager` session and rehydrating from `t3code` persistence, and lets the user export a secret-scrubbed diagnostic ZIP if any failure occurs.

--------------------------------------------------------------------------------

## Technical Plan (Architecture)

### System Architecture & Module Boundaries

`t3code-android` runs in a **single Android OS process** (`com.t3code` release, `dev.t3code` debug) so `SecretStore`, `LogStore`, and `RootfsProvisioner` operate without cross-process file corruption, while foreground-service continuity relies on releasing `WebView` (`WebView.destroy()`) during background active turns. It contains four isolated Kotlin/Android modules, one standalone Go `.deb` relocator binary, and one pinned `upstream/t3code` Git submodule (`pingdotgg/t3code`, commit `bd31380b5a7d9c027d4c767d64c137563fbd5a1e`).

```text
+------------------------------------------------------------------------------+
| Android Host App (com.t3code, single process, targetSdk = 28, arm64-v8a)     |
|                                                                              |
|  +---------------------------+   +----------------------------------------+  |
|  | AndroidShell (Compose UI) |   | WebView Container (apps/web + overlay) |  |
|  | - OnboardingScreen        |   | - Same-origin /__t3_android/ injection |  |
|  | - AgentsProvidersScreen   |   | - WebChromeClient & SAF Import/Export  |  |
|  | - InstallerDiagnostics    |   | - CookieManager-backed auth & destroy  |  |
|  +-------------+-------------+   +-------------------+--------------------+  |
|                |                                     | HTTP/WS (127.0.0.1)   |
|                v                                     v                       |
|  +-------------+-------------------------------------+--------------------+  |
|  | DaemonSupervisor (ForegroundService + ProviderProxy + BridgeServer)    |  |
|  | - PGID tracking, OrchestrationV2 WS wake-lock sub-states               |  |
|  | - Outbound ProviderProxy (/p/anthropic, /p/openai -> HTTPS + Keystore) |  |
|  | - 127.0.0.1:<bridgePort>/open-url CustomTabs + notification fallback   |  |
|  +-------------+-------------------------------------+--------------------+  |
|                |                                     |                       |
|                v                                     v                       |
|  +---------------------------+   +----------------------------------------+  |
|  | RootfsProvisioner         |   | CliCatalogManager & HeadlessPtyMediator|  |
|  | - Atomic staging & swap   |   | - Toolchains isolated in home/         |  |
|  | - TermuxRelocation (10B)  |   | - Real OS PTY wrapper for setup/login  |  |
|  | - librelocate_debs.so     |   | - glibc --library-path + bionic-shims  |  |
|  +-------------+-------------+   +-------------------+--------------------+  |
+----------------|-------------------------------------|-----------------------+
                 |                                     |
                 v  /data/data/com.t3code/files/       v
+------------------------------------------------------------------------------+
| On-Device POSIX Filesystem                                                   |
| - usr/               ($PREFIX: Node >=22.16, Git, rg, OpenSSL, apt, glibc)   |
| - app_server/        (Extracted t3code Android server bundle + apps/web)     |
| - home/toolchains/   (Versioned CLI agents outside $PREFIX + bionic-shims/)  |
| - home/workspaces/   (User Git repos; isolated from $PREFIX & rootfs swaps)  |
| - home/state/        (t3code userdata/SQLite state + pre-upgrade snapshots)  |
+------------------------------------------------------------------------------+
```

### 1. `RootfsProvisioner`: Packaging, Bootstrap, & Relocation

1. **10-Character Package ID & Primary-User Guard:** Both release (`com.t3code`) and debug (`dev.t3code`) variants are strictly 10 bytes, matching `com.termux`. A Gradle `verifyPackageLength` task before `preBuild` fails the build if `applicationId.length != 10`. At startup, `RootfsProvisioner` checks that `context.filesDir.absolutePath` starts with `/data/user/0/` or `/data/data/` and rejects secondary users or Work Profiles (`/data/user/10/`).
2. **Staged Atomic Provisioning:**
   * First-launch UI presents one default **Install Environment** flow (`DefaultCoreRootfs`: pinned `t3code-rootfs-arm64.zip` from GitHub Releases containing Termux base + Node `>=22.16` + `git` + `ripgrep` + `openssl` + `bash` + `util-linux` `script`). **Minimal Termux Bootstrap** (`bootstrap-aarch64.zip` -> `SYMLINKS.txt` apply -> `TermuxRelocation` -> install `relocate-debs` hook -> `pkg install -y nodejs-lts git ripgrep openssl util-linux`) and **Restore from ZIP** (`LocalZipUri`) live under an **Advanced** toggle.
   * Downloads verify free internal space (`>= 2.5 GB`, or `>= 2x` archive size for ZIP restore) and stream with OkHttp `Range` resume into `files/.staging/<uuid>/`.
   * Inside staging, `RootfsProvisioner` unpacks `glibc-min-arm64.tar.xz` (~1.7 MB) into `usr/glibc`, runs `TermuxRelocation` (`com.termux` -> `<packageName>`, preserving `KEPT_SUFFIXES` `.termuxam` used by Termux's `am.apk` helper `com.termux.termuxam.Am`), checks ELF `PT_LOAD` `p_align >= 16384` via a Kotlin `Elf64` header parser (aborting installation on 16 KB kernels if incompatible binaries are detected), writes `files/usr/etc/rootfs_manifest.json`, swaps `usr` -> `usr.bak` and staging -> `usr`, runs `DoctorChecks.verifyCoreRuntime()` (filesystem/binaries/TLS check — never live server HTTP check), and deletes `usr.bak` only on pass (or restores `usr.bak` on fail).
   * User repositories (`files/home/workspaces/`) and installed CLI agents (`files/home/toolchains/`) sit outside `$PREFIX` (`usr/`), so rootfs swaps preserve both code and installed CLIs.
3. **`librelocate_debs.so` & `apt`/`dpkg` Hooks:** `tools/relocate-debs` compiles with static pure-Go `GOOS=linux GOARCH=arm64 CGO_ENABLED=0` into `app/src/main/jniLibs/arm64-v8a/librelocate_debs.so` (`android:extractNativeLibs="true"`). `TermuxRelocation.ensurePackageHooks` links `$PREFIX/libexec/t3code/relocate-debs` to `nativeLibraryDir/librelocate_debs.so` and installs `apt`/`dpkg` hooks logging into `LogStore` (`files/logs/apt_hooks.log`).
4. **Backup & Restore Hygiene:** `createBackupZip` excludes regenerable caches always, excludes `home/workspaces/` unless opted in (`includeWorkspaces = true`), and excludes `~/.ssh`, CLI auth dotfiles, and `home/state/secrets/*` unless `includeSecrets = true`.

### 2. `DaemonSupervisor`: Foreground Service, Auth, `ProviderProxy`, & Watchdogs

1. **Loopback Authentication (`t3code` Native Cookie Bootstrap):**
   * `DaemonSupervisor` allocates an open `127.0.0.1` port and starts `node files/app_server/dist/bin.mjs` in `loopback-browser` mode (`--mode web --host 127.0.0.1 --port <port> --base-dir <files/home/state> --no-browser`), passing a fresh 256-bit `one-time-token` over FD 3 (`--bootstrap-fd 3`) using a `0600` temp file immediately unlinked inside an `sh -c` wrapper.
   * `DaemonSupervisor` consumes the `one-time-token` once at startup via `t3code`'s bootstrap endpoint to obtain the `HttpOnly; SameSite=Strict` session cookie, retains that cookie for its own `OrchestrationV2` WS listener, and injects the cookie into WebView `CookieManager` (`http://127.0.0.1:<port>/`) so `T3WebViewScreen` can destroy and recreate the WebView cleanly without re-consuming a one-time token.
   * The session cookie enforces local native-app isolation, while `t3code`'s `Host`/`Origin` validation mitigates cross-origin browser and DNS-rebinding attacks.
2. **Outbound `ProviderProxy` (Keystore Secret Isolation):**
   * `DaemonSupervisor` runs an HTTP forwarder (`ProviderProxy`) bound to `127.0.0.1:<proxyPort>` using stable routes `/p/anthropic/*` and `/p/openai/*` and a per-boot `proxyAuthToken`.
   * Agent environments receive only `ANTHROPIC_BASE_URL=http://127.0.0.1:<proxyPort>/p/anthropic`, `OPENAI_BASE_URL=http://127.0.0.1:<proxyPort>/p/openai`, and `proxyAuthToken` as the dummy key. `ProviderProxy` verifies `proxyAuthToken` on every request (`x-api-key` or `Authorization: Bearer`), strips the dummy header, injects the active Keystore provider's real key onto outbound HTTPS requests, blocks `30x` redirects so keys cannot leak off-origin, and streams `text/event-stream` SSE responses unbuffered. Changing the active provider or key in `AgentsProvidersScreen` takes effect immediately without restarting `apps/server`.
3. **Turn Sub-State Wake-Lock, Phantom Killer Caps, & Crash Recovery:**
   * `DaemonSupervisor` monitors `t3code`'s `OrchestrationV2` WS stream for turn sub-states (`EXECUTING`, `AWAITING_USER_INPUT`, `AWAITING_OAUTH`), holding `PARTIAL_WAKE_LOCK` exclusively during `EXECUTING` turns.
   * `DaemonSupervisor` caps concurrent `t3code` agent runs to `1` (additional turns queue in `t3code`), exports child parallelism limits (`MAKEFLAGS=-j2`, `CARGO_BUILD_JOBS=2`, `npm_config_jobs=2`, `UV_THREADPOOL_SIZE=2`), and surfaces Developer Options *"Disable child process restrictions"* guidance when `ApplicationExitInfo` indicates `SIGKILL`.
   * `ProcessGuardian` tracks `t3code.pgid` via `setsid`, verifies `/proc/<pgid>/cmdline` before signaling orphaned groups on restart, snapshots `files/home/state/` before `VERSION_CODE` upgrades, and scans `files/home/workspaces/*/.git/**/*.lock` to prompt confirmation before removing stale locks.

### 3. `t3code` Server Android Profile & Native Dependencies

1. **Bundled `app_server/` Lifecycle:** Gradle stages `build/app_server/` into `app/src/main/assets/app_server/`. On first launch and whenever `BuildConfig.VERSION_CODE` changes, `ProcessGuardian` extracts `assets/app_server/` into `files/app_server/` atomically before starting `node`.
2. **Resolved Native Addon Strategy (`apps/server`):**
   * **`node-pty` (`apps/server/src/terminal/NodePtyAdapter.ts`):** `upstream/t3code` isolates `node-pty` behind `NodePtyModuleLoaderRef`. `overlay/server-android/` bundles `node-pty-android-arm64` for Termux ARM64 with a `child_process` shim adapter implementing `IPty` when PTY allocation fails or non-PTY pipe mode is flagged.
   * **`@ff-labs/fff-node` & `ffi-rs`:** Rather than cross-compiling desktop Rust/N-API crates in CI, `android-profile.patch` routes file search directly to a TypeScript `rg --files` / `fs.readdir` adapter (using `$PREFIX/bin/rg`) and stubs `ffi-rs` optional desktop FFI helpers cleanly.
   * **`transcribe-cpp` & `playwright-core`:** Guarded behind `T3CODE_ANDROID_DISABLE_SPEECH=1` and `T3CODE_ANDROID_DISABLE_BROWSER=1` in `apps/server/src/binMain.ts` and `apps/server/src/preview/ServerBrowser.ts`.
   * **`@napi-rs/keyring`:** Bypassed in `ServerSecretStore.ts` via local file storage under `files/home/state/secrets/` (excluded from default backups).

### 4. Mobile-Adapted `apps/web` Overlay & Native Bridges

1. **Single Clean Integration Seam (`shouldInterceptRequest` + `CookieManager`):** `upstream/t3code`'s `apps/web` remains unmodified (`AppSidebarLayout.tsx` already includes `useMobileSidebarSheetMounted`). `T3WebViewScreen` intercepts `index.html` and same-origin synthetic asset paths `http://127.0.0.1:<port>/__t3_android/{mobile.css,android_bridge.js}` via `WebViewClient.shouldInterceptRequest`, forwarding `CookieManager` cookies to `OkHttp`, updating `Content-Length` and `Content-Security-Policy` headers so injected same-origin tags execute cleanly, and clearing WebView HTTP cache on `VERSION_CODE` changes.
2. **Memory & Origin Security:** `T3WebViewScreen` enforces `shouldOverrideUrlLoading` allowlisting strictly `http://127.0.0.1:<port>` (external links open via `CustomTabsIntent`), caches committed origin on the main looper (`onPageStarted`/`doUpdateVisitedHistory`) for origin-gating `@JavascriptInterface` (`t3AndroidBridge`), destroys the WebView (`WebView.destroy()`) when backgrounded during active turns to shed ~150–300 MB under LMKD, and recreates + rehydrates from `t3code` persistence on foreground return or `onRenderProcessGone`.
3. **SAF Workspace Import/Export & OAuth Bridge:**
   * `WorkspaceSafBridge` handles HTML `<input type="file">` (`onShowFileChooser`), folder import (`ACTION_OPEN_DOCUMENT_TREE` triggered via `t3AndroidBridge`), archive import (`.zip`/`.tar.gz` with zip-slip check + `chmod +x` restoration), and archive export (`ACTION_CREATE_DOCUMENT`) into/from `files/home/workspaces/<project>`, rejecting `/sdcard` paths with an import prompt.
   * `DaemonSupervisor` exposes `POST http://127.0.0.1:<bridgePort>/open-url` (`T3CODE_OPEN_BRIDGE_URL`, `T3CODE_OPEN_BRIDGE_TOKEN`), validating `http`/`https`-only schemes and enforcing `1 req/s` rate limiting. `$PREFIX/bin/t3code-open` (symlinked at `$PREFIX/bin/xdg-open` and set in `BROWSER`) forwards URLs via `node -e`; `MainActivity` opens `CustomTabsIntent` (or posts a tap-to-open OAuth notification when backgrounded) and forwards `t3code://oauth/callback` payloads to `HeadlessPtyMediator`.

### 5. `CliCatalogManager`, `HeadlessPtyMediator`, & Diagnostics Sheet

1. **Isolated Toolchains & `glibc`/Bionic Boundary:** `CliCatalogManager` installs `Claude Code`, `Codex`, and `OpenCode` into `files/home/toolchains/<agent>/<version>/`, retaining `.prev/<agent>` rollback slots and `toolchain_manifest.json`. `ensureClaudeWrapper` launches `claude` via `$PREFIX/glibc/lib/ld-linux-aarch64.so.1 --library-path $PREFIX/glibc/lib` (without exporting `LD_LIBRARY_PATH`), sets `LD_PRELOAD` unset for the `glibc` process, exports `SHELL=$PREFIX/bin/bash`, `SSL_CERT_FILE=$PREFIX/etc/tls/cert.pem`, and prepends `files/home/toolchains/bionic-shims/` (which restores `LD_PRELOAD=$PREFIX/lib/libtermux-exec.so` for `git`, `bash`, `node`, `rg` without touching `$PREFIX/bin`).
2. **Real OS PTY for Setup & Login (`HeadlessPtyMediator`):** Scoped strictly to Kotlin-run `CliCatalogManager` install and OAuth/device-code subprocesses (`t3code` turns use `t3code`'s own approval UI). Wraps commands in `$PREFIX/bin/script -q -c "<cmd>" /dev/null` so `isatty() == true` avoids 4 KB pipe buffering and `/dev/tty` hangs, strips ANSI codes, triggers `CustomTabsIntent` / copyable device-code dialogs on regex matches, and opens a single-line stdin modal in `InstallerDiagnosticsSheet` on prompt regex or 5 s alive-idle waits.
3. **Diagnostics & Exact-Value Redaction:** `LogStore` writes bounded ring buffers under `files/logs/` (`bootstrap.log`, `apt_hooks.log`, `server.log`, `cli.log`, `webview.log`). `LogRedactor` scrubs all exact secret values from `SecretStore`, `proxyAuthToken`, `one-time-token`, `T3CODE_OPEN_BRIDGE_TOKEN`, plus token/key regexes before UI copy or diagnostic ZIP export. `DoctorChecks` separates `verifyCoreRuntime()` (binaries, `glibc`, CA bundles) from `verifyServerHealth()` (`127.0.0.1` HTTP 200).

--------------------------------------------------------------------------------

## Alternatives Considered

### Alternative A: Run `t3code` Inside Existing Termux/AntiGem + External Browser or `t3code` `apps/mobile`

*   **Pros:** Zero new Android APK build or relocation maintenance; relies on an already-installed Termux environment or `apps/mobile` Expo client.
*   **Cons:** Requires installing and configuring a separate host app and managing Node/CLI startup manually in a terminal; does not deliver a single-install standalone GitHub APK.
*   **Reason for Rejection:** Does not meet the standalone single-install GitHub APK requirement with zero external Termux app dependency.

### Alternative B: Rewrite the `t3code` UI Natively in Kotlin / Jetpack Compose

*   **Pros:** Native Android navigation, lower memory usage without a Chromium WebView renderer process, and direct Compose state integration.
*   **Cons:** Duplicates `pingdotgg/t3code`'s `apps/web` thread, diff, worktree, PR, and MCP UIs in Kotlin, breaking parity on every upstream release.
*   **Reason for Rejection:** Adapting `t3code`'s existing React web UI inside a WebView via an isolated overlay preserves upstream `t3code` capabilities while adapting layout and touch targets for portrait phone screens.

### Alternative C: Standalone APK + External Chrome Custom Tab / TWA Instead of Embedded `WebView`

*   **Pros:** Eliminates ~150–300 MB of in-app Chromium renderer RAM and avoids `onRenderProcessGone` recovery code.
*   **Cons:** Cannot inject `mobile.css` / `android_bridge.js` via `shouldInterceptRequest`, cannot intercept SAF folder/ZIP imports via `WebChromeClient.onShowFileChooser`, and forces context-switching between native onboarding/diagnostics and an external browser tab.
*   **Reason for Rejection:** Embedded `WebView` with background teardown recovery preserves tight mobile CSS injection and native SAF file bridging inside one app.

### Alternative D: Run Termux Environment Inside `proot` (`targetSdk >= 34`) Instead of `TermuxRelocation` (`targetSdk = 28`)

*   **Pros:** Targets modern Android SDK levels (`targetSdk >= 34`), avoiding Play Protect low-`targetSdk` warnings and 10-character package length coupling.
*   **Cons:** `proot` intercepts syscalls via `ptrace`, adding unbenchmarked syscall overhead to Node.js startup, `npm` installs, `git` diffs, and agent-triggered builds.
*   **Reason for Rejection:** Distribution targets GitHub Releases (not Google Play), and `targetSdk = 28` + 10-byte `TermuxRelocation` executes ELF binaries natively without `proot` overhead.

### Alternative E: Bundle Full AntiGem IDE, Multi-Tab PTY, Browser Preview, & Voice Features in v1

*   **Pros:** Ships an all-in-one IDE, terminal emulator, localhost browser, and voice assistant immediately.
*   **Cons:** Duplicates `t3code`'s existing control-plane workflows, expands Kotlin/native subsystems (`ui/ide`, `ui/browser`, `ui/jarvis`, `ui/bubble`, `ui/miniapps`), and delays shipping a working standalone `t3code` app.
*   **Reason for Rejection:** Bounding v1 to Termux bootstrap/lifecycle, mobile `t3code` UI, and one-tap CLI/provider setup avoids duplicating `t3code` IDE/voice features before the standalone baseline ships.

### Alternative F: Zero Console / Log Output in v1 (Strict Headless Execution)

*   **Pros:** Simpler UI with no log sheet or stdin modal to maintain.
*   **Cons:** Leaves users unable to diagnose `apt`/`dpkg`, `npm`, `git`, or OAuth failures, and stalls silently when CLI setup scripts emit interactive prompts.
*   **Reason for Rejection:** Replacing a full multi-tab PTY with a scoped read-only diagnostic log viewer, scrubbed export ZIP, and single-line stdin prompt for Kotlin setup/login jobs keeps v1 debuggable without re-adding a terminal emulator.

--------------------------------------------------------------------------------

## Non-Functional Requirements

*   **Security & Privacy:** Loopback `127.0.0.1` HTTP/WebSocket traffic uses `t3code`'s `one-time-token` -> `HttpOnly; SameSite=Strict` session cookie (native app isolation) plus `Host`/`Origin` validation (cross-origin browser protection). Custom provider API keys remain in Android Keystore (`EncryptedSharedPreferences`) and are injected outbound only by `ProviderProxy` (blocking `30x` redirects), never stored in `$PREFIX` or child `environ`. `LogRedactor` scrubs exact Keystore secrets, proxy/bridge tokens, and regexes; default backup ZIPs exclude `~/.ssh`, CLI auth dotfiles, and `home/state/secrets/*`.
*   **Performance & Storage Budget:** Core Termux rootfs + Node `>=22.16` + Git + `glibc-min` + `app_server/` uses ~350–500 MB unpacked; each installed CLI agent adds ~150–400 MB. Pre-flight storage checks require `>= 2.5 GB` free internal storage (`>= 2x` archive size for ZIP restore). Single-agent concurrency + `MAKEFLAGS=-j2`/`npm_config_jobs=2` + background `WebView.destroy()` target a combined memory budget of ~1.2–1.8 GB on 6–12 GB devices (LMKD thresholds vary by OEM/RAM tier). Logs flush in 50 ms batches into 5,000-line / 2 MB-capped ring buffers per stream. Target cold bootstrap/server boot after download is `< 30 s` unpack + `< 5 s` server startup.
*   **Rollout, Upgrades, & Rollback:** `files/usr/etc/rootfs_manifest.json` records `rootfs_schema_version`, `abi`, `applicationId`, `bootstrapSource`, `t3codeVersion`, and `elfPageSizeKb`. APK upgrades snapshot `files/home/state/` before `t3code` migrations, re-extract `assets/app_server/` atomically, bust WebView HTTP cache by `VERSION_CODE`, and leave `home/workspaces/` and `home/toolchains/` untouched.

--------------------------------------------------------------------------------

## Risks & Mitigations

*   **`targetSdk = 28` Sideload Friction & OS Sunset:** Android 14+ shows Play Protect/restricted-settings dialogs for low-`targetSdk` APKs, and future Android versions may block `targetSdk = 28` installs. *Mitigation:* Document sideload steps in `README.md`; if `targetSdk >= 29` becomes mandatory later, evaluate bundling the server binary in `jniLibs` + running mutable `npm`/`apt` CLIs inside `proot`.
*   **16 KB ELF Page-Size Alignment (Android 15+):** Devices with 16 KB kernels fail `dlopen`/`execve` on 4 KB-aligned binaries. *Mitigation:* CI verifies `p_align >= 16384` on `librelocate_debs.so`, `node-pty`, and core rootfs binaries; `RootfsProvisioner`'s `Elf64` check aborts with an explicit incompatibility message if a custom backup/`.deb` contains 4 KB binaries on a 16 KB kernel.
*   **Android 12+ Phantom Process Killer & OEM Battery Killers:** The 32-process cap is system-wide across apps, and OEMs aggressively kill wake-locked services. *Mitigation:* Cap child build parallelism (`MAKEFLAGS=-j2`, `CARGO_BUILD_JOBS=2`, `npm_config_jobs=2`), release `PARTIAL_WAKE_LOCK` during human waits, and surface Developer Options *"Disable child process restrictions"* + battery-exemption onboarding when `ApplicationExitInfo` shows `SIGKILL`.
*   **`glibc` <-> Bionic Subprocess Boundary:** Unsetting `LD_PRELOAD` (`libtermux-exec.so`) for `claude` breaks scripts calling `/usr/bin/env` directly via kernel `execve`. *Mitigation:* Invoke `ld-linux-aarch64.so.1 --library-path ...` without exporting `LD_LIBRARY_PATH`, export `SHELL=$PREFIX/bin/bash` and `SSL_CERT_FILE=$PREFIX/etc/tls/cert.pem`, and prepend `files/home/toolchains/bionic-shims/` restoring `LD_PRELOAD` for Bionic child binaries (accepting `/usr/bin/env` direct kernel shebangs as a known v1 trade-off unless a `glibc`-compiled interposer is added later).
*   **Background `CustomTabsIntent` Blocking (Android 10+):** `BackgroundActivityStart` blocks background activity launches even at `targetSdk = 28`. *Mitigation:* Post a high-priority notification whose tap opens `CustomTabsIntent` when `MainActivity` is not resumed.
*   **Upstream `pingdotgg/t3code` Drift & `TermuxRelocation` Binary Safety:** Upstream updates can shift selectors; blind byte-swap can corrupt compressed/checksummed binaries. *Mitigation:* Pin `upstream/t3code` at `bd31380b5a7d9c027d4c767d64c137563fbd5a1e`, keep `apps/web` untouched via `shouldInterceptRequest` CSS/JS injection, and preserve `SKIPPED_EXTENSIONS` in `TermuxRelocation`.

--------------------------------------------------------------------------------

## Additional Resources

*   Upstream `t3code` repository: [pingdotgg/t3code](https://github.com/pingdotgg/t3code) (`apps/server/package.json`, `apps/server/src/binMain.ts`, `apps/server/src/auth/EnvironmentAuthPolicy.ts`, `apps/server/src/terminal/NodePtyAdapter.ts`, `apps/web/src/components/AppSidebarLayout.tsx`)
*   Termux relocation & bootstrap reference: [SantoshKurmi/antigem](https://github.com/SantoshKurmi/antigem) (`TermuxRelocation.kt`, `LocalEnvironmentManager.kt`, `AntiGemService.kt`, `FullScreenLocalToolsInstaller.kt`, `agy_ide_bridge/pkg/relocate/relocate.go`, `scripts/backup_bootstrap.sh`)
*   Termux `node-pty` references: [node-pty-android-arm64](https://github.com/DioNanos/node-pty-android-arm64) and [@mmmbuto/pty-termux-utils](https://www.npmjs.com/package/@mmmbuto/pty-termux-utils)

--------------------------------------------------------------------------------

## Future Improvements

*   **Embedded Multi-Tab PTY & Localhost Preview Browser:** Expose Termux `TerminalView` tabs and an in-app localhost preview pane.
*   **Remote / LAN Exposure & Git Checkpoints:** Enable opt-in LAN/Tailscale pairing and snapshot-based Git checkpoints.
*   **`targetSdk >= 29` Migration Contingency:** Evaluate bundling static server binaries in `jniLibs` paired with `proot` for mutable `npm`/`apt` CLI toolchains if future Android releases block `targetSdk = 28` sideloading.

--------------------------------------------------------------------------------

## Detailed Implementation Plan

All paths below are relative to the root of `t3code-android` (`/data/user/0/ai.antigem/files/home/storage/downloads/1`). Upstream `pingdotgg/t3code` is pinned to commit `bd31380b5a7d9c027d4c767d64c137563fbd5a1e` via Git submodule at `upstream/t3code`.

### Implementation Phases & Checkpoints

*   **Phase A — Repository, Wrapper, & Buildable Android Scaffold:** Initialize Git repo, `.gitmodules`, Gradle wrapper, `version.json`, `app/build.gradle.kts` (`verifyPackageLength`), `AndroidManifest.xml`, `network_security_config.xml`, XML resources, and minimal compiling stubs for `MainActivity`, `DaemonForegroundService`, and `DaemonActionReceiver`, gating `app_server`/`glibc`/`overlay` asset copy on presence. Verification: `./gradlew verifyPackageLength testDebugUnitTest assembleDebug` passes.
*   **Phase B — `relocate-debs`, `RootfsProvisioner`, & Relocation Tests:** Build `tools/relocate-debs`, implement `TermuxRelocation`, `RootfsManifest`, `RootfsProvisioner`, and `scripts/build-android-assets.sh --rootfs-assets-only`, plus Phase B unit tests. Verification: `cd tools/relocate-debs && go test ./...` and `./gradlew testDebugUnitTest --tests "com.t3code.rootfs.*"` pass.
*   **Phase C — `DaemonSupervisor`, `ProviderProxy`, & `t3code` Android Server Profile:** Implement `DaemonSupervisor`, `DaemonForegroundService`, `ProcessGuardian`, `ProviderProxy`, `overlay/server-android/`, and `assets/app_server/` extraction/sync. Verification: `T3CODE_ANDROID_DISABLE_SPEECH=1 T3CODE_ANDROID_DISABLE_BROWSER=1 pnpm --filter t3 test` and `./gradlew testDebugUnitTest --tests "com.t3code.supervisor.*"` pass.
*   **Phase D — Mobile WebView Overlay & Native Bridges:** Implement `T3WebViewScreen`, `WorkspaceSafBridge`, `overlay/web-mobile/`, and `MainActivity` navigation/OAuth deep-link handling. Verification: `node overlay/web-mobile/overlay_test.mjs` and `./gradlew testDebugUnitTest --tests "com.t3code.ui.*"` pass.
*   **Phase E — `CliCatalogManager`, `SecretStore`, `HeadlessPtyMediator`, Diagnostics, & CI:** Implement `cli_catalog.json`, `CliCatalogManager`, `SecretStore`, `HeadlessPtyMediator`, `LogStore`, `LogRedactor`, `DoctorChecks`, Compose onboarding/agent/diagnostics screens, GitHub Actions workflows, and `README.md`. Verification: `scripts/build-android-assets.sh --check-alignment && ./gradlew verifyPackageLength testDebugUnitTest assembleDebug` passes, followed by on-device CUJ 1–3 smoke verification.

### Target Files to Create/Modify

#### 1. `.gitmodules`, `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/libs.versions.toml`, `gradle.properties`, `settings.gradle.kts`, `build.gradle.kts`, & `version.json` (Create)
*   **Type / Scope:** Submodule & Gradle Build Foundation.
*   **Proposed Changes:**
    *   `.gitmodules`: register `upstream/t3code` pointing to `https://github.com/pingdotgg/t3code.git`, checked out at `bd31380b5a7d9c027d4c767d64c137563fbd5a1e`.
    *   `gradle/wrapper/gradle-wrapper.properties` & `gradle/libs.versions.toml`: pin Gradle `8.11.1`, AGP `8.7.3`, Kotlin `2.1.0`, `org.jetbrains.kotlin.plugin.compose`, `org.jetbrains.kotlin.plugin.serialization`, `kotlinx-coroutines-android:1.9.0`, Compose BOM `2025.01.01` (`material3`, `activity-compose`, `ui`, `ui-tooling-preview`), `androidx.webkit:webkit:1.12.1`, `androidx.browser:browser:1.8.0`, `androidx.security:security-crypto:1.1.0-alpha06`, `org.apache.commons:commons-compress:1.27.1`, `com.squareup.okhttp3:okhttp:4.12.0`, `org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3`, `junit:junit:4.13.2`, `io.mockk:mockk:1.13.13`, `org.robolectric:robolectric:4.14.1`.
    *   `version.json`: `{ "version_code": 1, "version_name": "0.1.0", "t3code_commit": "bd31380b5a7d9c027d4c767d64c137563fbd5a1e" }`, parsed by `app/build.gradle.kts` to populate `versionCode`, `versionName`, and `BuildConfig.T3CODE_COMMIT`.

#### 2. `app/build.gradle.kts` (Create)
*   **Type / Scope:** App Build & Variant Contract.
*   **Proposed Changes:**
    *   Set `namespace = "com.t3code"`, `compileSdk = 35`, `minSdk = 24`, `targetSdk = 28`, `isMinifyEnabled = false`, `buildFeatures { buildConfig = true; compose = true }`, `abiFilters += "arm64-v8a"`, release `applicationId = "com.t3code"`, debug `applicationId = "dev.t3code"`.
    *   Register `verifyPackageLength` task before `preBuild`: asserts every Android application variant's `applicationId.length == 10`; fails with current `applicationId`, byte count, and required 10-byte `com.termux` relocation invariant.
    *   Stage `build/app_server/` -> `app/src/main/assets/app_server/`, `build/assets/glibc-min-arm64.tar.xz` -> `app/src/main/assets/`, and `overlay/web-mobile/{mobile.css,android_bridge.js}` -> `app/src/main/assets/overlay/web-mobile/` when present (allowing Phase A builds before Phase C/D).

#### 3. `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/network_security_config.xml`, `app/src/main/res/xml/file_paths.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values/themes.xml`, & `app/src/main/res/drawable/ic_stat_daemon.xml` (Create)
*   **Type / Scope:** Manifest, Network Security, & Resources.
*   **Proposed Changes:**
    *   `AndroidManifest.xml`: set `android:extractNativeLibs="true"`, `android:networkSecurityConfig="@xml/network_security_config"`; declare `INTERNET`, `FOREGROUND_SERVICE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Register `MainActivity` (`adjustResize`, `singleTask`, `<intent-filter>` with `ACTION_VIEW`, `CATEGORY_DEFAULT`, `CATEGORY_BROWSABLE`, `scheme="t3code"`, `host="oauth"`, `path="/callback"`), `DaemonForegroundService`, `DaemonActionReceiver`, and `FileProvider`.
    *   `network_security_config.xml`: `<base-config cleartextTrafficPermitted="false" />` with `<domain-config cleartextTrafficPermitted="true">` for `127.0.0.1` and `localhost`.
    *   `file_paths.xml`, `strings.xml`, `themes.xml`, `ic_stat_daemon.xml`: expose `files/logs/exports/` and `files/backups/` via `FileProvider`, app strings, Material3 DayNight no-action-bar theme, and monochrome notification icon.

#### 4. `tools/relocate-debs/go.mod`, `tools/relocate-debs/main.go`, `tools/relocate-debs/relocate_test.go`, & `tools/relocate-debs/testdata/{sample_gz.deb,sample_xz.deb,sample_zst.deb}` (Create)
*   **Type / Scope:** Standalone Go `.deb` Relocator (Go `1.23`, static pure-Go).
*   **Proposed Changes:**
    *   `go.mod`: pin `github.com/ulikunitz/xz v0.5.12` and `github.com/klauspost/compress v1.17.11` (`zstd`).
    *   `main.go`: streaming `ar` archive reader/writer (even-byte padding, `.gz`/`.xz`/`.zst` `control.tar` and `data.tar` codecs), `--from com.termux --to <10-char-id> --keep .termuxam --apt --check` flags (`--check` prints `t3code-relocate-debs/1` and exits `0`; `--apt` filters stdin lines to `/cache/apt/archives/*.deb`), tar header checksum + `DEBIAN/md5sums` recomputation, skipping `apk,jar,zip,aar,whl,dex,jmod`. Compiled via `GOOS=linux GOARCH=arm64 CGO_ENABLED=0` into `app/src/main/jniLibs/arm64-v8a/librelocate_debs.so`.
    *   `relocate_test.go`: tests `.gz`, `.xz`, `.zst` fixtures in `testdata/`, `md5sums` validity, `--apt` filter, `--check` exit code, and `.termuxam` suffix preservation.

#### 5. `app/src/main/java/com/t3code/rootfs/TermuxRelocation.kt` (Create)
*   **Type / Scope:** Kotlin In-Place Relocation Engine.
*   **Proposed Changes:**
    *   `targetPackage(context)`: returns `packageName` when `packageName != "com.termux" && packageName.length == 10`.
    *   `relocateTree(root, newPackage, onProgress, pathsOnly, releasePaths)`: rewrites symlink targets (`Os.readlink` -> `Os.symlink`) and regular files (`pathsOnly = true` rewrites only `/com.termux` or `/ai.antigem` after `/`; `pathsOnly = false` rewrites all occurrences except `KEPT_SUFFIXES` `.termuxam`), skipping `.git/` (except `.git/config`) and `SKIPPED_EXTENSIONS` (`apk, jar, zip, aar, whl, dex, jmod, png, jpg, webp, wasm`).
    *   `ensurePackageHooks(prefixDir, nativeLibDir, packageName, logsDir)`: symlinks `$PREFIX/libexec/t3code/relocate-debs -> $nativeLibDir/librelocate_debs.so`, writes `etc/apt/apt.conf.d/99t3code-relocate` (`DPkg::Pre-Install-Pkgs { "$PREFIX/libexec/t3code/relocate-debs --apt --to <pkg>"; };`), moves `bin/dpkg` -> `bin/dpkg.real`, and installs `bin/dpkg` wrapper logging into `$FILES_DIR/logs/apt_hooks.log`.

#### 6. `app/src/main/java/com/t3code/rootfs/RootfsManifest.kt` & `app/src/main/java/com/t3code/rootfs/RootfsProvisioner.kt` (Create)
*   **Type / Scope:** Atomic Rootfs Installer, Elf64 Validator, & Backup/Restore.
*   **Proposed Changes:**
    *   `RootfsManifest` (`files/usr/etc/rootfs_manifest.json`): `{ rootfs_schema_version: Int, abi: String, applicationId: String, bootstrapSource: String, t3codeVersion: String, elfPageSizeKb: Int, installedAtEpochMs: Long }`.
    *   `BootstrapSource`: `DefaultCoreRootfs(manifestUrl)` (pinned GitHub Release core archive + SHA-256), `MinimalTermuxBootstrap(bootstrapUrl)` (`bootstrap-aarch64.zip` -> apply `SYMLINKS.txt` -> `TermuxRelocation` -> install `relocate-debs` hook -> `pkg install -y nodejs-lts git ripgrep openssl util-linux`), `LocalZipUri(uri)`.
    *   Primary-user guard: verify `context.filesDir` starts with `/data/user/0/` or `/data/data/`. Pre-flight check: `>= 2.5 GB` free internal space (`>= 2x` archive size for restore).
    *   Staging & atomic swap: extract into `files/.staging/<uuid>/`, validate `Elf64` `PT_LOAD` `p_align >= 16384` on staged binaries when host kernel `Os.sysconf(OsConstants._SC_PAGESIZE) == 16384` (aborting cleanly with an explicit incompatibility message on mismatch), unpack `assets/glibc-min-arm64.tar.xz` into `usr/glibc` (`nsswitch.conf`, `resolv.conf`, `hosts`), run `TermuxRelocation`, write `RootfsManifest`, swap `usr` -> `usr.bak` and staging -> `usr`, run `DoctorChecks.verifyCoreRuntime()`, delete `usr.bak` only on pass (or restore `usr.bak` on fail).
    *   `createBackupZip(outputUri: Uri, includeSecrets: Boolean, includeWorkspaces: Boolean = false)`: excludes caches always; excludes `home/workspaces/` unless `includeWorkspaces == true`; excludes `~/.ssh`, CLI auth dotfiles, and `home/state/secrets/*` unless `includeSecrets == true` (when `includeSecrets == true`, writes Keystore provider JSON as `home/.config/t3code/providers_backup.json` inside the ZIP).

#### 7. `app/src/main/java/com/t3code/supervisor/DaemonSupervisor.kt`, `DaemonForegroundService.kt`, `DaemonActionReceiver.kt`, `ProcessGuardian.kt`, & `ProviderProxy.kt` (Create)
*   **Type / Scope:** Service Lifecycle, `PGID` Supervision, `ProviderProxy`, & Loopback Bridges.
*   **Proposed Changes:**
    *   `DaemonForegroundService` & `DaemonActionReceiver`: explicit intent actions `com.t3code.action.STOP_DAEMON` and `com.t3code.action.OPEN_DIAGNOSTICS`; persistent notification showing server/turn status.
    *   `ProcessGuardian`: extracts `assets/app_server/` -> `files/app_server/` when `VERSION_CODE` mismatches `files/app_server/.version_code`; snapshots `files/home/state/` -> `files/home/state_backups/pre_<versionCode>/`; writes `0600` bootstrap JSON `{ "oneTimeToken": "<token>" }` unlinked via `sh -c 'exec 3< "$1"; rm -f "$1"; exec setsid ...'` (writing `files/run/t3code.pgid` and `files/run/t3code.pid`); verifies `/proc/<pgid>/cmdline` before signaling orphaned groups on restart (`SIGTERM` -> 1500 ms -> `SIGKILL`); recursively scans `files/home/workspaces/*/.git/**/*.lock` and emits non-blocking confirmation prompt.
    *   `DaemonSupervisor`: allocates server, proxy, and bridge ports (`ServerSocket(0)`); starts `node files/app_server/dist/bin.mjs --mode web --host 127.0.0.1 --port <port> --base-dir <files/home/state> --no-browser --bootstrap-fd 3`; consumes `one-time-token` once on boot to capture the session cookie for its `OrchestrationV2` WS listener and injects it into WebView `CookieManager`; exports `T3CODE_ANDROID_DISABLE_SPEECH=1`, `T3CODE_ANDROID_DISABLE_BROWSER=1`, `MAKEFLAGS=-j2`, `CARGO_BUILD_JOBS=2`, `npm_config_jobs=2`, `UV_THREADPOOL_SIZE=2`, `T3CODE_OPEN_BRIDGE_URL=http://127.0.0.1:<bridgePort>/open-url`, `T3CODE_OPEN_BRIDGE_TOKEN=<bridgeToken>`, `BROWSER=$PREFIX/bin/t3code-open`; writes `$PREFIX/bin/t3code-open` (`node -e` POST `{ "url": process.argv[1] }` with `Authorization: Bearer <bridgeToken>`) + symlink `$PREFIX/bin/xdg-open`; handles `POST /open-url` (`http`/`https` scheme validation, 1 req/s rate limit, `CustomTabsIntent` or notification fallback); ref-counts `PARTIAL_WAKE_LOCK` on `OrchestrationV2` `EXECUTING` turns.
    *   `ProviderProxy`: local HTTP server on `127.0.0.1:<proxyPort>` routing `/p/anthropic/*` and `/p/openai/*`, verifying `proxyAuthToken` on `x-api-key` / `Authorization: Bearer`, injecting active Keystore key onto outbound HTTPS requests, blocking `30x` redirects, and streaming SSE unbuffered.

#### 8. `app/src/main/assets/cli_catalog.json`, `app/src/main/java/com/t3code/cli/CliCatalogManager.kt`, `SecretStore.kt`, & `HeadlessPtyMediator.kt` (Create)
*   **Type / Scope:** Declarative CLI Agent Catalog, Keystore Secrets, & Real-PTY Setup/Login Runner.
*   **Proposed Changes:**
    *   `app/src/main/assets/cli_catalog.json`: concrete entries for `claude-code` (`installMethod: "curl-binary"`, `requiresGlibc: true`, `configAdapterType: "anthropic-env-proxy"`), `codex` (`installMethod: "npm"`, `requiresGlibc: false`, `configAdapterType: "openai-env-proxy"`), and `opencode` (`installMethod: "npm"`, `requiresGlibc: false`, `configAdapterType: "opencode-provider-proxy"`), each with `{ pinnedVersion, sourceUrlOrPkg, sha256OrIntegrity, binaryName, nonInteractiveFlags, oauthUrlRegex, deviceCodeRegex }`.
    *   `CliCatalogManager`: installs into `files/home/toolchains/<agent>/<version>/`, symlinks into `files/home/toolchains/bin/` (prepended to `t3code` server `PATH`), keeps `.prev/<agent>` rollback slots, writes `files/home/toolchains/toolchain_manifest.json`, writes `opencode` (`~/.config/opencode/opencode.json`) / `codex` (`~/.codex/config.toml`) proxy base URLs, and installs `claude` wrapper (`ld-linux-aarch64.so.1 --library-path` + `LD_PRELOAD` unset, `SHELL=$PREFIX/bin/bash`, `SSL_CERT_FILE=$PREFIX/etc/tls/cert.pem`, prepending `files/home/toolchains/bionic-shims/` restoring `LD_PRELOAD`).
    *   `SecretStore`: stores `List<ProviderProfile>` (`id`, `name`, `protocol` [`ANTHROPIC_COMPATIBLE` | `OPENAI_COMPATIBLE`], `baseUrl`, `apiKey`, `defaultModel`, `isActive`) in `EncryptedSharedPreferences` (`AES256_GCM`) and exposes `allSecretValues()` for `LogRedactor`.
    *   `HeadlessPtyMediator`: executes Kotlin setup/login jobs wrapped in `$PREFIX/bin/script -q -c "<cmd>" /dev/null`, strips ANSI escapes, emits 50 ms batched lines to `LogStore`, triggers OAuth (`CustomTabsIntent` or notification fallback) + copyable device-code dialogs, accepts `t3code://oauth/callback` payloads (forwarding code/state to local CLI callback or stdin if prompted), and opens the single-line stdin modal on prompt regex or 5 s alive-idle waits.

#### 9. `app/src/main/java/com/t3code/diagnostics/LogStore.kt`, `LogRedactor.kt`, & `DoctorChecks.kt` (Create)
*   **Type / Scope:** Observability, Exact-Secret Scrubbing, & Verification.
*   **Proposed Changes:**
    *   `LogStore`: bounded ring buffers (5,000 lines / 2 MB max per file) under `files/logs/` (`bootstrap.log`, `apt_hooks.log`, `server.log`, `cli.log`, `webview.log`).
    *   `LogRedactor`: scrubs exact strings from `SecretStore.allSecretValues()`, `proxyAuthToken`, `one-time-token`, `T3CODE_OPEN_BRIDGE_TOKEN`, plus bearer/API-key/OAuth-code regex patterns.
    *   `DoctorChecks`: splits `verifyCoreRuntime()` (`node`, `git`, `rg`, `glibc` loader, `$PREFIX/etc/tls/cert.pem` + `$PREFIX/glibc/etc/ssl/certs/ca-certificates.crt`) from `verifyServerHealth()` (`127.0.0.1` HTTP 200), plus `exportDiagnosticZip()` via `FileProvider`.

#### 10. `app/src/main/java/com/t3code/ui/MainActivity.kt`, `OnboardingScreen.kt`, `AgentsProvidersScreen.kt`, `InstallerDiagnosticsSheet.kt`, `T3WebViewScreen.kt`, & `WorkspaceSafBridge.kt` (Create)
*   **Type / Scope:** Compose UI Screens & WebView Host.
*   **Proposed Changes:**
    *   `MainActivity`: runtime permission onboarding (`POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), `t3code://oauth/callback` dispatch, and 3-tab navigation (**Workspace**, **Agents & Providers**, **Diagnostics**).
    *   `OnboardingScreen.kt`: displays storage check, **Install Environment** default CTA, collapsible **Advanced** (`Minimal Termux Bootstrap`, `Restore from ZIP`), live progress bar, and retry/repair actions.
    *   `AgentsProvidersScreen.kt`: shows `CliCatalogManager` status/install/update/rollback buttons per catalog agent, OAuth/device-code login actions, and custom provider CRUD form backed by `SecretStore` + `ProviderProxy`.
    *   `InstallerDiagnosticsSheet.kt`: streams `LogStore` tabs, runs `DoctorChecks`, prompts confirmation for stale `.git/**/*.lock` cleanup, displays single-line stdin input modal for `HeadlessPtyMediator`, and exports scrubbed diagnostic ZIPs.
    *   `T3WebViewScreen.kt`: loads `http://127.0.0.1:<port>/` using the `CookieManager` session synced by `DaemonSupervisor`, intercepts `index.html` and `http://127.0.0.1:<port>/__t3_android/{mobile.css,android_bridge.js}` via `shouldInterceptRequest` (forwarding `CookieManager` cookies to `OkHttp` and updating `Content-Length` / `Content-Security-Policy`), clears cache on `VERSION_CODE` change, caches committed origin on the main looper (`onPageStarted`) for origin-gating `@JavascriptInterface` (`t3AndroidBridge`: `copyText`, `importWorkspaceArchive`, `importWorkspaceFolder`, `exportWorkspace`, `openExternalUrl`), calls `WebView.destroy()` when backgrounded during active turns, and recreates + rehydrates on `onRenderProcessGone` or foreground return.
    *   `WorkspaceSafBridge.kt`: handles `onShowFileChooser`, `ACTION_OPEN_DOCUMENT_TREE`, `.zip`/`.tar.gz` archive import (zip-slip check + `chmod +x` restoration), and `ACTION_CREATE_DOCUMENT` archive export into/from `files/home/workspaces/<project>`, rejecting `/sdcard` paths with an import prompt.

#### 11. `upstream/t3code` (Submodule), `overlay/server-android/android-profile.patch`, & `overlay/server-android/build-android-server.mjs` (Create)
*   **Type / Scope:** `t3code` Server Android Profile & Build Script.
*   **Proposed Changes:**
    *   `android-profile.patch` (applied cleanly to a staging copy of `upstream/t3code` during `build-android-server.mjs`):
        *   `apps/server/src/binMain.ts` & `apps/server/src/preview/ServerBrowser.ts`: guard `transcribe-cpp` and `playwright-core` behind `T3CODE_ANDROID_DISABLE_SPEECH=1` and `T3CODE_ANDROID_DISABLE_BROWSER=1`.
        *   `apps/server/src/terminal/NodePtyAdapter.ts`: override `NodePtyModuleLoaderRef` default to try Termux `node-pty-android-arm64`, falling back to a `child_process` `IPty` adapter when PTY allocation fails or non-PTY pipe mode is flagged.
        *   Replace `@ff-labs/fff-node` native file search with `rg --files` / `fs.readdir` adapter in `apps/server/src/` and stub optional `ffi-rs` desktop helpers so no Rust/N-API desktop `.node` binaries are loaded on Android.
    *   `build-android-server.mjs`: applies `android-profile.patch` to staging worktree, runs `pnpm --filter t3 build` + `pnpm --filter @t3tools/web build`, bundles `node-pty-android-arm64`, and emits `build/app_server/`.

#### 12. `overlay/web-mobile/mobile.css`, `overlay/web-mobile/android_bridge.js`, & `overlay/web-mobile/overlay_test.mjs` (Create)
*   **Type / Scope:** Isolated Mobile WebView Overlay & Tests.
*   **Proposed Changes:**
    *   `mobile.css`: responsive rules for portrait viewports (`[data-slot="sidebar-inset"]`, composer form `[data-chat-composer]`, code/diff `<pre>` containers) setting `44px` minimum touch targets, `overscroll-behavior-x: contain`, and sticky composer pinned above `env(safe-area-inset-bottom)` + `--t3-android-vvh` under Android `adjustResize` (relying on `apps/web`'s built-in `AppSidebarLayout` mobile drawer).
    *   `android_bridge.js`: wraps `navigator.clipboard.writeText` fallback to `window.t3AndroidBridge.copyText`, binds `visualViewport.height` to `--t3-android-vvh`, and exposes workspace SAF import/export triggers.
    *   `overlay_test.mjs`: Node/jsdom unit test verifying `--t3-android-vvh` updates, touch-target CSS rules, and `t3AndroidBridge` clipboard fallback.

#### 13. `scripts/build-android-assets.sh`, `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `README.md`, & JVM Unit Tests (Create)
*   **Type / Scope:** Automation, CI/CD, Documentation, & Test Files.
*   **Proposed Changes:**
    *   `scripts/build-android-assets.sh`: supports `--rootfs-assets-only`, `--check-alignment`, and full build: compiles `tools/relocate-debs` -> `librelocate_debs.so`, fetches/verifies `glibc-min-arm64.tar.xz`, checks `PT_LOAD` `p_align >= 0x4000`, and invokes `overlay/server-android/build-android-server.mjs`.
    *   `.github/workflows/ci.yml` & `release.yml`: runs Go tests, server tests, `overlay_test.mjs`, Gradle `verifyPackageLength testDebugUnitTest assembleDebug`, and publishes signed release APKs + `t3code-rootfs-arm64.zip` + SHA-256 checksums.
    *   `README.md`: documents sideload installation (Android 14+ restricted-settings), 10-byte `applicationId` invariant, signing key custody, and submodule sync workflow.
    *   Explicit JVM unit test files to create:
        *   `app/src/test/java/com/t3code/rootfs/TermuxRelocationTest.kt`
        *   `app/src/test/java/com/t3code/rootfs/RootfsProvisionerTest.kt`
        *   `app/src/test/java/com/t3code/rootfs/BackupFilterTest.kt`
        *   `app/src/test/java/com/t3code/supervisor/DaemonSupervisorTest.kt`
        *   `app/src/test/java/com/t3code/supervisor/DaemonActionReceiverTest.kt`
        *   `app/src/test/java/com/t3code/supervisor/ProviderProxyTest.kt`
        *   `app/src/test/java/com/t3code/cli/CliCatalogManagerTest.kt`
        *   `app/src/test/java/com/t3code/cli/SecretStoreTest.kt`
        *   `app/src/test/java/com/t3code/cli/HeadlessPtyMediatorTest.kt`
        *   `app/src/test/java/com/t3code/diagnostics/LogRedactorTest.kt`
        *   `app/src/test/java/com/t3code/diagnostics/DoctorChecksTest.kt`
        *   `app/src/test/java/com/t3code/ui/WorkspaceSafBridgeTest.kt`
        *   `app/src/test/java/com/t3code/ui/T3WebViewScreenTest.kt`

### Verification Plan

*   **Compilation & Static Checks:**
    *   `cd tools/relocate-debs && go test ./...`
    *   `scripts/build-android-assets.sh --check-alignment` (asserts 16 KB `PT_LOAD` `p_align >= 0x4000`)
    *   `./gradlew verifyPackageLength testDebugUnitTest assembleDebug`
    *   `T3CODE_ANDROID_DISABLE_SPEECH=1 T3CODE_ANDROID_DISABLE_BROWSER=1 pnpm --filter t3 test`
    *   `node overlay/web-mobile/overlay_test.mjs`
*   **Unit & Contract Test Cases (Happy Path + Edge Cases):**
    *   `TermuxRelocationTest.kt`: verifies `com.termux` -> `com.t3code`/`dev.t3code` rewrites, symlinks, `.git/config`, `SKIPPED_EXTENSIONS`, `.termuxam` preservation, and `ai.antigem` migration.
    *   `RootfsProvisionerTest.kt`: verifies primary-user-0 guard, `< 2.5 GB` disk rejection, SHA-256 mismatch abort, `Elf64` 16 KB alignment rejection, atomic staging swap, and `usr.bak` rollback when `DoctorChecks.verifyCoreRuntime()` fails.
    *   `BackupFilterTest.kt`: verifies cache exclusion, `includeWorkspaces = false` default, and `includeSecrets = true` exporting `providers_backup.json` while `includeSecrets = false` excludes `home/state/secrets/*` and credentials.
    *   `DaemonSupervisorTest.kt`, `DaemonActionReceiverTest.kt`, & `ProviderProxyTest.kt`: verifies `OrchestrationV2` wake-lock sub-states, `PGID` kill escalation with `/proc/<pgid>/cmdline` check, stale `.git/**/*.lock` detection, receiver intent actions, and `ProviderProxy` outbound key injection + `30x` redirect blocking.
    *   `CliCatalogManagerTest.kt`, `SecretStoreTest.kt`, & `HeadlessPtyMediatorTest.kt`: verifies `files/home/toolchains/` isolation across `$PREFIX` swaps, `.prev` rollback, `bionic-shims/` `LD_PRELOAD` restoration, Keystore roundtrip, `script` PTY ANSI stripping, OAuth/device-code regexes, and idle stdin modal trigger.
    *   `LogRedactorTest.kt` & `DoctorChecksTest.kt`: verifies exact-value Keystore secret + token/regex scrubbing and split `verifyCoreRuntime()` vs `verifyServerHealth()` checks.
    *   `WorkspaceSafBridgeTest.kt` & `T3WebViewScreenTest.kt`: verifies zip-slip rejection, `/sdcard` error prompt, `ACTION_CREATE_DOCUMENT` export, `VERSION_CODE` cache clear, `MainLooper`-cached origin bridge gating, `CookieManager` forwarding in `shouldInterceptRequest`, and `WebView.destroy()` recovery.
*   **On-Device Integration Smoke Verification:**
    *   Install debug APK (`dev.t3code`) on Android ARM64 device -> complete CUJ 1 (`DoctorChecks.verifyCoreRuntime()` + `verifyServerHealth()` pass) -> execute CUJ 2 (`claude-code`/`opencode` install + `ProviderProxy` test + `glibc`/Bionic `git` child call) -> execute CUJ 3 (turn execution, 60 s backgrounding with `WebView.destroy()`, foreground rehydration).

--------------------------------------------------------------------------------

*Drafted with EGM*
