#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ROOTFS_ONLY=0
CHECK_ALIGNMENT=0

for arg in "$@"; do
  case "$arg" in
    --rootfs-assets-only) ROOTFS_ONLY=1 ;;
    --check-alignment) CHECK_ALIGNMENT=1 ;;
  esac
done

mkdir -p "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a" "$ROOT_DIR/build/assets"

echo "=== Building tools/relocate-debs (GOOS=linux GOARCH=arm64 CGO_ENABLED=0) ==="
(
  cd "$ROOT_DIR/tools/relocate-debs"
  go test ./...
  GOOS=linux GOARCH=arm64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" \
    -o "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a/librelocate_debs.so" .
)

if [ "$CHECK_ALIGNMENT" = 1 ]; then
  READELF_BIN=""
  if command -v llvm-readelf >/dev/null 2>&1; then
    READELF_BIN="llvm-readelf"
  elif command -v readelf >/dev/null 2>&1; then
    READELF_BIN="readelf"
  fi
  if [ -n "$READELF_BIN" ]; then
    echo "=== Verifying 16 KB ELF PT_LOAD alignment ==="
    for so in "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a/"*.so; do
      [ -f "$so" ] || continue
      "$READELF_BIN" -l "$so" | awk '
        /LOAD/ { align = $NF }
        /R E|RW|R / {
          if (index($0, "LOAD") > 0 || align != "") {
            # handled below
          }
        }
      ' >/dev/null
      python3 - "$so" <<'PY'
import struct, sys
path = sys.argv[1]
with open(path, "rb") as f:
    hdr = f.read(64)
assert hdr[:4] == b"\x7fELF" and hdr[4] == 2, f"{path}: not ELF64"
phoff = struct.unpack_from("<Q", hdr, 32)[0]
phentsize, phnum = struct.unpack_from("<HH", hdr, 54)
for i in range(phnum):
    f_pos = phoff + i * phentsize
    with open(path, "rb") as f2:
        f2.seek(f_pos)
        ph = f2.read(phentsize)
    p_type = struct.unpack_from("<I", ph, 0)[0]
    if p_type == 1:
        p_align = struct.unpack_from("<Q", ph, 48)[0]
        assert p_align >= 16384, f"{path}: PT_LOAD align {p_align} < 16384"
print(f"OK 16KB+ alignment: {path}")
PY
    done
  fi
fi

if [ "$ROOTFS_ONLY" = 1 ]; then
  echo "Completed --rootfs-assets-only build."
  exit 0
fi

if [ -f "$ROOT_DIR/upstream/t3code/package.json" ]; then
  echo "=== Building t3code Android server bundle ==="
  node "$ROOT_DIR/overlay/server-android/build-android-server.mjs"
else
  echo "Skipping t3code server bundle (upstream/t3code submodule not initialized)."
fi
