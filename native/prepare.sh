#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
abi="${1:-arm64-v8a}"
case "$abi" in arm64-v8a|x86_64) ;; *) echo 'Expected arm64-v8a or x86_64'; exit 2;; esac
ref=a7a98e0fffed794396b3fbad4dcdbbc184963645
sha=ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a
out="$PWD/offline"
work="$PWD/build/native/$abi"
model="$out/assets/qwen3-q4.gguf"
mkdir -p "$out/assets" "$out/jniLibs/$abi" "$work"
if ! (echo "$sha  $model" | sha256sum --check --status 2>/dev/null); then
  curl --retry 4 --retry-all-errors -fLsS --max-time 360 -o "$model.part" \
    'https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf?download=true'
  echo "$sha  $model.part" | sha256sum -c -
  mv "$model.part" "$model"
fi
sha256sum "$model"
if [ "${USE_CACHED_ENGINE:-0}" = 1 ] && [ -s "$out/jniLibs/$abi/libsvitlo.so" ]; then exit 0; fi
ndk="${ANDROID_NDK_HOME:-}"
if [ ! -f "$ndk/build/cmake/android.toolchain.cmake" ]; then
  ndk="$(find "$ANDROID_HOME/ndk" -maxdepth 1 -mindepth 1 -type d | sort -V | tail -1)"
fi
echo "Compiling $abi with $ndk"
mkdir -p "$work/llama"
curl --retry 4 -fsSL "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$ref" -o "$work/llama.tgz"
tar xzf "$work/llama.tgz" --strip-components=1 -C "$work/llama"
cmake -S native -B "$work/cmake" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release \
  -DLLAMA_DIR="$work/llama"
cmake --build "$work/cmake" --target svitlo --parallel 4
striptool="$(find "$ndk/toolchains/llvm/prebuilt" -name llvm-strip -type f | head -1)"
"$striptool" --strip-unneeded "$work/cmake/libsvitlo.so" -o "$out/jniLibs/$abi/libsvitlo.so"
ls -l "$out/jniLibs/$abi/libsvitlo.so"
