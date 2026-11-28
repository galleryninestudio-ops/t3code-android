# T3 Code Android (`t3code-android`)

Standalone GitHub-distributed Android app that runs [`pingdotgg/t3code`](https://github.com/pingdotgg/t3code) locally on unrooted Android ARM64 devices using Termux bootstrap relocation (`targetSdk = 28`, 10-byte `applicationId`) without requiring an external Termux app or PC.

## Architecture Highlights

- **10-Byte Termux Relocation (`com.t3code` / `dev.t3code`):** Uses `TermuxRelocation` and a static Go `.deb` relocator (`tools/relocate-debs` -> `librelocate_debs.so`) so Termux packages and binaries execute natively without `proot`.
- **Foreground Supervisor & `ProviderProxy`:** `DaemonSupervisor` manages `t3code` (`apps/server`) on `127.0.0.1` with `one-time-token` -> `HttpOnly` cookie auth, `OrchestrationV2` wake-lock ref-counting, `PGID` cleanup, and an outbound `ProviderProxy` keeping Keystore API keys out of child `environ`.
- **Mobile-Adapted WebView UI:** Injects `overlay/web-mobile/{mobile.css,android_bridge.js}` over `t3code`'s `apps/web` with `visualViewport` keyboard insets, SAF archive/folder import-export into `files/home/workspaces/`, and `CustomTabsIntent` OAuth handling.
- **Isolated CLI Toolchains & Diagnostics:** Installs `Claude Code`, `Codex`, and `OpenCode` in `files/home/toolchains/` (outside `$PREFIX`) with `glibc` wrapper isolation, real OS PTY (`script`) setup mediation, `DoctorChecks`, and secret-scrubbed diagnostic ZIP export.

## Sideload Installation Notes

- Distributed via **GitHub Releases** only (`targetSdk = 28` is incompatible with Google Play Store rules).
- On Android 14+, allow **Install unknown apps** for your browser/installer, and tap **Allow restricted settings** in App Info if prompted for notifications or battery-optimization exemption.
- Supports **primary user (`user 0`)** only (`/data/user/0/com.t3code`); Work Profiles are unsupported because of 10-byte `/data/data/com.termux` path relocation.

## Development & Verification

- **Package ID Invariant:** Both `release` (`com.t3code`) and `debug` (`dev.t3code`) must remain exactly 10 bytes. Enforced by `./gradlew verifyPackageLength`.
- **Build & Test:**
  - `./scripts/build-android-assets.sh --rootfs-assets-only --check-alignment`
  - `node overlay/web-mobile/overlay_test.mjs`
  - `./gradlew verifyPackageLength testDebugUnitTest assembleDebug`

See [docs/designs/t3code-android.md](docs/designs/t3code-android.md) for the full design specification.
