#!/usr/bin/env bash
# Build librashader (RetroArch slang shader presets, GitHub #74, as FF7Recomp's #114) for Android
# arm64, OpenGL runtime only (the engine draws with OpenGL ES 3; librashader-runtime-gl picks GLSL
# 300/310/320 es on an ES context). Needs rustup with the aarch64-linux-android target and the NDK.
# Source: librashader-capi-v0.12.1 (MPL-2.0 OR GPL-3.0), copied from FF7Recomp's external/librashader
# when it is beside this repository, else cloned at that tag. Output: out/librashader/librashader.so
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
TAG=librashader-capi-v0.12.1
SRC="$ROOT/build/librashader-src"
SDK=${ANDROID_SDK:-$LOCALAPPDATA/Android/Sdk}
NDKBIN="$SDK/ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin"
export PATH="$HOME/.cargo/bin:$PATH"
if [ ! -f "$SRC/Cargo.toml" ]; then
  mkdir -p "$ROOT/build"
  FF7="${FF7RECOMP:-$ROOT/../FF7Recomp}/external/librashader"
  [ -f "$FF7/Cargo.toml" ] || FF7="$(cd "$ROOT" && git rev-parse --path-format=absolute --git-common-dir 2>/dev/null)/../../FF7Recomp/external/librashader"
  if [ -f "$FF7/librashader-capi/Cargo.toml" ] && grep -q '^version = "0.12.1"' "$FF7/librashader-capi/Cargo.toml"; then
    echo "librashader: source from $FF7"
    mkdir -p "$SRC"
    (cd "$FF7" && tar --exclude=./target --exclude=./.git -cf - .) | (cd "$SRC" && tar -xf -)
  else
    git clone --depth 1 --branch "$TAG" https://github.com/SnowflakePowered/librashader.git "$SRC"
  fi
fi
export CARGO_TARGET_DIR="$ROOT/build/librashader-target"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDKBIN/aarch64-linux-android29-clang.cmd"
export CC_aarch64_linux_android="$NDKBIN/aarch64-linux-android29-clang.cmd"
export CXX_aarch64_linux_android="$NDKBIN/aarch64-linux-android29-clang++.cmd"
export AR_aarch64_linux_android="$NDKBIN/llvm-ar.exe"
export CARGO_PROFILE_RELEASE_STRIP=symbols
# The APK has no libc++_shared.so: link the C++ runtime (glslang, SPIRV-Cross) statically.
export CXXSTDLIB_aarch64_linux_android=c++_static
# No paths of this PC in the library (build_apk.sh refuses the user name): sources under the user's
# folder (cargo's registry, rustup, this checkout) are named from "~".
HOMEW="$(cygpath -w "$HOME" 2>/dev/null || echo "$HOME")"
HOMEM="$(cygpath -m "$HOME" 2>/dev/null || echo "$HOME")"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-lc++abi -C link-arg=-Wl,-soname,librashader.so --remap-path-prefix=$HOMEW=~ --remap-path-prefix=$HOMEM=~"
export CFLAGS_aarch64_linux_android="-ffile-prefix-map=$HOMEW=~ -ffile-prefix-map=$HOMEM=~"
export CXXFLAGS_aarch64_linux_android="$CFLAGS_aarch64_linux_android"
cd "$SRC"
cargo build -p librashader-capi --release --target aarch64-linux-android \
  --no-default-features --features runtime-opengl --lib
mkdir -p "$ROOT/out/librashader"
cp "$CARGO_TARGET_DIR/aarch64-linux-android/release/liblibrashader_capi.so" "$ROOT/out/librashader/librashader.so"
ls -la "$ROOT/out/librashader"
