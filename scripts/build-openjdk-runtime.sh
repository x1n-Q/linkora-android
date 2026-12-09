#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$repo_root/scripts/runtime_build_common.sh"
runtime_require_commands bash curl find flock git make patch python3 sha256sum tar zip

version="$(runtime_config_get openjdk version)"
cache_root="${LINKORA_RUNTIME_BUILD_CACHE:-$HOME/.cache/linkora-runtime-builds}"
payload_root="${LINKORA_RUNTIME_PAYLOAD_ROOT:?candidate runner must provide an isolated payload root}"
mkdir -p "$cache_root/openjdk" "$cache_root/locks"

cache_key="$(python3 - "$repo_root/runtime-build-config.json" <<'PY'
import hashlib
import json
import sys

config = json.load(open(sys.argv[1], encoding="utf-8"))["runtimes"]["openjdk"]
print(hashlib.sha256(json.dumps(config, sort_keys=True, separators=(",", ":")).encode()).hexdigest()[:20])
PY
)"
work_path="$cache_root/openjdk/openjdk-$version-$cache_key"
mkdir -p "$work_path"
work="$(cd "$work_path" && pwd -P)"
exec 9>"$work/.build.lock"
flock 9

read_manifest_input() {
  python3 - "$repo_root/runtime-build-config.json" "$1" "$2" <<'PY'
import json
import sys

value = json.load(open(sys.argv[1], encoding="utf-8"))["runtimes"]["openjdk"][sys.argv[2]]
for part in sys.argv[3].split("."):
    value = value[int(part)] if isinstance(value, list) else value[part]
print(value)
PY
}

download_input() {
  local key="$1" url="$2" digest="$3" name="$4"
  local destination="$work/downloads/$name"
  runtime_download_verified "$url" "$destination" "$digest"
  printf '%s\n' "$destination"
}

source_archive="$(download_input source "$(runtime_config_get openjdk source.url)" "$(runtime_config_get openjdk source.sha256)" "openjdk-$version-source.tar.gz")"
recipe_archive="$(download_input recipe "$(runtime_config_get openjdk buildRecipe.url)" "$(runtime_config_get openjdk buildRecipe.sha256)" "openjdk-android-build-recipe.tar.gz")"
boot_jdk_archive="$(download_input boot-jdk "$(runtime_config_get openjdk buildToolchain.url)" "$(runtime_config_get openjdk buildToolchain.sha256)" "temurin17-boot-jdk.tar.gz")"

while IFS=$'\t' read -r name url digest; do
  download_input dependency "$url" "$digest" "$name" >/dev/null
done < <(python3 - "$repo_root/runtime-build-config.json" <<'PY'
import json
import sys

runtime = json.load(open(sys.argv[1], encoding="utf-8"))["runtimes"]["openjdk"]
for dependency in runtime["androidSourceDependencies"]:
    print("\t".join((dependency["name"], dependency["url"], dependency["sha256"])))
PY
)

cmake_version="$(runtime_config_get openjdk buildHostTools.cmake.version)"
cmake_archive_name="$(runtime_config_get openjdk buildHostTools.cmake.archive)"
cmake_archive="$(download_input cmake "$(runtime_config_get openjdk buildHostTools.cmake.url)" "$(runtime_config_get openjdk buildHostTools.cmake.sha256)" "$cmake_archive_name")"
cmake_root="$work/tools/$(runtime_config_get openjdk buildHostTools.cmake.rootDirectory)"
if [[ ! -x "$cmake_root/bin/cmake" ]]; then
  mkdir -p "$work/tools"
  tar -xzf "$cmake_archive" -C "$work/tools"
fi
cmake_bin="$cmake_root/bin/cmake"
actual_cmake_version="$("$cmake_bin" --version | sed -n '1s/^cmake version //p')"
[[ "$actual_cmake_version" == "$cmake_version" ]] || {
  echo "Pinned CMake version mismatch: expected $cmake_version, got ${actual_cmake_version:-unknown}." >&2
  exit 1
}

marker="$work/build-complete.json"
candidate_root="$work/candidate-root"
if [[ -f "$marker" ]]; then
  cached_launcher="$work/openjdk-payload/jniLibs/arm64-v8a/libjava_runtime.so"
  if [[ ! -f "$cached_launcher" ]] || ! readelf -d "$cached_launcher" 2>/dev/null | grep -Eq '\((GNU_)?HASH\)'; then
    echo "Invalidating stale OpenJDK cache missing Android ELF symbol hash table (DT_HASH/DT_GNU_HASH)."
    rm -rf "$marker" "$work/jre-image-built" "$work/openjdk-payload" "$candidate_root/openjdk"
  fi
fi
if [[ ! -f "$marker" ]]; then
  recipe_root="$work/android-build-recipe"
  source_root="$recipe_root/openjdk-17"
  boot_jdk="$work/boot-jdk-17"
  dependencies="$work/dependencies"
  mkdir -p "$source_root" "$recipe_root" "$boot_jdk" "$dependencies"
  if [[ ! -f "$work/source-ready" ]]; then
    rm -rf "$recipe_root" "$boot_jdk" "$dependencies"
    mkdir -p "$recipe_root" "$source_root" "$boot_jdk" "$dependencies"
    tar -xzf "$recipe_archive" -C "$recipe_root" --strip-components=1
    tar -xzf "$source_archive" -C "$source_root" --strip-components=1
    tar -xzf "$boot_jdk_archive" -C "$boot_jdk" --strip-components=1
    while IFS=$'\t' read -r name _url _digest; do
      case "$name" in
        freetype-*.tar.gz) mkdir -p "$recipe_root/freetype-2.15.0"; tar -xzf "$work/downloads/$name" -C "$recipe_root/freetype-2.15.0" --strip-components=1 ;;
        cups-*.tar.gz) mkdir -p "$recipe_root/cups-2.2.4"; tar -xzf "$work/downloads/$name" -C "$recipe_root/cups-2.2.4" --strip-components=1 ;;
        termux-elf-cleaner-*.tar.gz) mkdir -p "$dependencies/elf-cleaner"; tar -xzf "$work/downloads/$name" -C "$dependencies/elf-cleaner" --strip-components=1 ;;
        *) echo "Unexpected pinned OpenJDK dependency: $name" >&2; exit 1 ;;
      esac
    done < <(python3 - "$repo_root/runtime-build-config.json" <<'PY'
import json
import sys

for dependency in json.load(open(sys.argv[1], encoding="utf-8"))["runtimes"]["openjdk"]["androidSourceDependencies"]:
    print("\t".join((dependency["name"], dependency["url"], dependency["sha256"])))
PY
    )
    rm -f "$work/source-ready"
    : > "$work/source-ready"
  fi

  jdk_commit="$(runtime_config_get openjdk source.commit)"
  jdk_tree="$(runtime_config_get openjdk source.tree)"
  recipe_commit="$(runtime_config_get openjdk buildRecipe.commit)"
  recipe_tree="$(runtime_config_get openjdk buildRecipe.tree)"
  [[ "$(runtime_config_get openjdk source.url)" == "https://github.com/openjdk/jdk17u/archive/$jdk_commit.tar.gz" ]] || {
    echo "OpenJDK source archive URL is not bound to pinned commit $jdk_commit." >&2
    exit 1
  }
  [[ "$(runtime_config_get openjdk buildRecipe.url)" == "https://github.com/AngelAuraMC/angelauramc-openjdk-build/archive/$recipe_commit.tar.gz" ]] || {
    echo "OpenJDK recipe archive URL is not bound to pinned commit $recipe_commit." >&2
    exit 1
  }
  printf 'Pinned OpenJDK commit/tree: %s / %s\n' "$jdk_commit" "$jdk_tree"
  printf 'Pinned recipe commit/tree (archive digest is the integrity pin): %s / %s\n' "$recipe_commit" "$recipe_tree"

  recipe_patch_path="$repo_root/$(runtime_config_get openjdk buildRecipePatches.0.path)"
  recipe_patch_sha="$(sha256sum "$recipe_patch_path" | cut -d ' ' -f 1)"
  expected_recipe_patch_sha="$(runtime_config_get openjdk buildRecipePatches.0.sha256)"
  if [[ "$recipe_patch_sha" != "$expected_recipe_patch_sha" ]]; then
    echo "OpenJDK recipe compatibility patch digest does not match runtime-build-config.json." >&2
    exit 1
  fi
post_patch_path="$repo_root/$(runtime_config_get openjdk postRecipePatches.0.path)"
post_patch_sha="$(sha256sum "$post_patch_path" | cut -d ' ' -f 1)"
expected_post_patch_sha="$(runtime_config_get openjdk postRecipePatches.0.sha256)"
if [[ "$post_patch_sha" != "$expected_post_patch_sha" ]]; then
  echo "OpenJDK post-recipe compatibility patch digest does not match runtime-build-config.json." >&2
  exit 1
fi
  if [[ ! -f "$work/recipe-patched" || "$(cat "$work/recipe-patched")" != "$recipe_patch_sha" ]] ||
      ! grep -Fq 'LINKORA_ANDROID_NDK_HOME' "$recipe_root/setdevkitpath.sh"; then
    patch --batch --forward --fuzz=0 -p1 -d "$recipe_root" < "$repo_root/scripts/patches/openjdk-android-api26-recipe.patch"
    printf '%s\n' "$recipe_patch_sha" > "$work/recipe-patched"
  fi

  export CI=1
  export TARGET_VERSION=17
  export TARGET=aarch64-linux-android
  export TARGET_JDK=aarch64
  export TARGET_SHORT=arm64
  export JVM_VARIANTS=server
  export JDK_DEBUG_LEVEL=release
  export BUILD_FREETYPE_VERSION=2.15.0
  export LINKORA_ANDROID_API=26
  export LINKORA_ANDROID_INCLUDE="$work/android-include"
  fontconfig_include="${LINKORA_FONTCONFIG_INCLUDE:-/usr/include/fontconfig}"
  if [[ ! -f "$fontconfig_include/fontconfig.h" ]]; then
    echo "OpenJDK build requires fontconfig/fontconfig.h; set LINKORA_FONTCONFIG_INCLUDE or install the host Fontconfig development package." >&2
    exit 1
  fi
  export LINKORA_FONTCONFIG_INCLUDE="$fontconfig_include"
  ANDROID_NDK_HOME="$(runtime_get_ndk openjdk)" || exit 1
  export ANDROID_NDK_HOME
  export LINKORA_ANDROID_NDK_HOME="$ANDROID_NDK_HOME"
  ndk_toolchain="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
  TOOLCHAIN="$ndk_toolchain"
  export TOOLCHAIN
  ndk_clang="$ndk_toolchain/bin/${TARGET}${LINKORA_ANDROID_API}-clang"
  if [[ ! -x "$ndk_clang" ]]; then
    echo "Pinned Android NDK compiler is missing or not executable: $ndk_clang" >&2
    exit 1
  fi
  "$ndk_clang" --version >/dev/null
  export JAVA_HOME="$boot_jdk"
  export PATH="$JAVA_HOME/bin:$PATH"
  # The upstream recipe otherwise adds host headers inside the installed NDK.
  export ANDROID_INCLUDE="$work/android-include"
  mkdir -p "$ANDROID_INCLUDE"
  ln -sfn /usr/include/X11 "$ANDROID_INCLUDE/X11"
  ln -sfn "$LINKORA_FONTCONFIG_INCLUDE" "$ANDROID_INCLUDE/fontconfig"
  x11_include="${LINKORA_X11_INCLUDE:-/usr/include}"
  [[ -f "$x11_include/X11/extensions/Xrender.h" ]] || {
    echo "OpenJDK build requires X11/extensions/Xrender.h; install libxrender-dev or set LINKORA_X11_INCLUDE." >&2
    exit 1
  }
  export FREETYPE_DIR="$recipe_root/freetype-2.15.0/build_android-arm64"
  export CUPS_DIR="$recipe_root/cups-2.2.4"
  export LINKORA_OPENJDK_POST_PATCH="$post_patch_path"
  export OPENJDK_BUILD_JOBS="${LINKORA_OPENJDK_BUILD_JOBS:-2}"

  if [[ ! -f "$work/freetype-built" ]]; then
    rm -rf "$recipe_root/freetype-2.15.0"
    mkdir -p "$recipe_root/freetype-2.15.0"
    tar -xzf "$work/downloads/freetype-2.15.0.tar.gz" -C "$recipe_root/freetype-2.15.0" --strip-components=1
    export thecc="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${TARGET}${LINKORA_ANDROID_API}-clang"
    export thecxx="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${TARGET}${LINKORA_ANDROID_API}-clang++"
    export TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
    (
      cd "$recipe_root" &&
        env -u CFLAGS -u CXXFLAGS -u CPPFLAGS -u PKG_CONFIG_PATH -u PKG_CONFIG_SYSROOT_DIR \
          PKG_CONFIG=false \
          PKG_CONFIG_LIBDIR="" \
          EXTRA_ARGS="--with-bzip2=no --with-brotli=no --with-librsvg=no" \
          bash ./4_buildlibs.sh
    )
    : > "$work/freetype-built"
  fi

  if [[ ! -f "$work/jdk-built" ]]; then
    if [[ -f "$work/jdk-build-started" && ( ! -f "$work/jdk-patches-applied" || ! -f "$source_root/.linkora-android-patches-applied" ) ]]; then
      rm -rf "$source_root"
      rm -f "$work/jdk-patches-applied" "$work/jdk-build-started"
      mkdir -p "$source_root"
      tar -xzf "$source_archive" -C "$source_root" --strip-components=1
    fi
    if [[ ! -d "$source_root/.git" ]]; then
      git -C "$source_root" init -q
    fi
    : > "$work/jdk-build-started"
    if [[ ! -f "$work/jdk-patches-applied" ]]; then
      while IFS=$'\t' read -r patch_path patch_digest; do
        [[ "$(sha256sum "$repo_root/$patch_path" | cut -d ' ' -f 1)" == "$patch_digest" ]] || {
          echo "OpenJDK compatibility patch digest changed: $patch_path" >&2
          exit 1
        }
        git -C "$source_root" apply --check --whitespace=error "$repo_root/$patch_path"
        git -C "$source_root" apply --whitespace=error "$repo_root/$patch_path"
      done < <(python3 - "$repo_root/runtime-build-config.json" <<'PY'
import json
import sys

for patch in json.load(open(sys.argv[1], encoding="utf-8"))["runtimes"]["openjdk"]["patches"]:
    print("\t".join((patch["path"], patch["sha256"])))
PY
      )
      config_sub_result="$(cd "$source_root/make/autoconf/build-aux" && sh ./config.sub aarch64-linux-android)"
      [[ "$config_sub_result" == "aarch64-linux-android" ]] || {
        echo "OpenJDK source did not accept the pinned Android target triplet: $config_sub_result" >&2
        exit 1
      }
      : > "$work/jdk-patches-applied"
    fi
    export TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
    export API="$LINKORA_ANDROID_API"
    export thecc="$TOOLCHAIN/bin/${TARGET}${API}-clang"
    export thecxx="$TOOLCHAIN/bin/${TARGET}${API}-clang++"
    export CFLAGS="-I$ANDROID_INCLUDE"
    cp "$recipe_root/devkit.info.arm64" "$TOOLCHAIN/devkit.info.arm64"
    (cd "$recipe_root" && bash ./6_buildjdk.sh) 2>&1 | tee "$work/openjdk-build.log"
    : > "$work/jdk-built"
  fi

  if [[ ! -f "$work/jre-image-built" ]]; then
    export TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
    export API="$LINKORA_ANDROID_API"
    export thecc="$TOOLCHAIN/bin/${TARGET}${API}-clang"
    export thecxx="$TOOLCHAIN/bin/${TARGET}${API}-clang++"
    (cd "$recipe_root" && bash ./7_removejdkdebuginfo.sh) 2>&1 | tee "$work/openjdk-jlink.log"
    : > "$work/jre-image-built"
  fi

  elf_cleaner_source="$dependencies/elf-cleaner"
  elf_cleaner_build="$work/elf-cleaner-host-build"
  "$cmake_bin" -S "$elf_cleaner_source" -B "$elf_cleaner_build" -DCMAKE_BUILD_TYPE=Release
  "$cmake_bin" --build "$elf_cleaner_build" --parallel 2
  elf_cleaner="$elf_cleaner_build/termux-elf-cleaner"
  [[ -x "$elf_cleaner" ]] || { echo "Pinned ELF cleaner did not produce its expected tool." >&2; exit 1; }

  while IFS= read -r -d '' file; do
    if "$TOOLCHAIN/bin/llvm-readelf" -h "$file" >/dev/null 2>&1; then
      "$elf_cleaner" --api-level "$LINKORA_ANDROID_API" "$file"
      if [[ "$file" == *.so ]]; then "$TOOLCHAIN/bin/llvm-strip" "$file"; fi
    fi
  done < <(find "$recipe_root/jreout" -type f -print0)

  jsound_library="$recipe_root/jreout/lib/libjsound.so"
  [[ -f "$jsound_library" ]] || {
    echo "OpenJDK Android image did not retain the Java Sound JNI compatibility library." >&2
    exit 1
  }
  jsound_dynamic="$($ndk_toolchain/bin/llvm-readelf -d "$jsound_library")"
  if grep -Fq 'libasound.so' <<<"$jsound_dynamic"; then
    echo "Android Java Sound library unexpectedly depends on Linux libasound.so." >&2
    exit 1
  fi
  jsound_undefined="$($ndk_toolchain/bin/llvm-nm -D --undefined-only "$jsound_library")"
  if grep -Eq '[[:space:]]snd_[[:alnum:]_]+' <<<"$jsound_undefined"; then
    echo "Android Java Sound library unexpectedly references ALSA symbols." >&2
    exit 1
  fi
  java_sound_classes="$("$JAVA_HOME/bin/jimage" list "$recipe_root/jreout/lib/modules")"
  for class in \
      javax/sound/sampled/AudioSystem.class \
      javax/sound/midi/MidiSystem.class \
      com/sun/media/sound/DirectAudioDeviceProvider.class; do
    grep -Fq "$class" <<<"$java_sound_classes" || {
      echo "OpenJDK image is missing Java Sound API/provider class $class." >&2
      exit 1
    }
  done

  image_release="$recipe_root/jreout/release"
  grep -Fq "JAVA_VERSION=\"$version\"" "$image_release" || {
    echo "jlink image release metadata does not match OpenJDK $version." >&2
    exit 1
  }
  mkdir -p "$candidate_root/openjdk/jniLibs/arm64-v8a" "$candidate_root/openjdk/assets"
  install -m 0755 "$recipe_root/jreout/bin/java" "$candidate_root/openjdk/jniLibs/arm64-v8a/libjava_runtime.so"
  (
    cd "$recipe_root/jreout"
    zip -q -r -1 "$candidate_root/openjdk/assets/openjdk-runtime.zip" bin conf legal lib release
  )
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -h "$candidate_root/openjdk/jniLibs/arm64-v8a/libjava_runtime.so" | grep -q 'AArch64'
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -l "$candidate_root/openjdk/jniLibs/arm64-v8a/libjava_runtime.so" | grep -q '/system/bin/linker64'
  python3 - "$candidate_root/openjdk" "$version" "$jdk_commit" "$jdk_tree" "$recipe_commit" "$recipe_tree" "$repo_root/runtime-build-config.json" <<'PY'
import hashlib
import json
import sys
from pathlib import Path

root = Path(sys.argv[1])
def digest(path):
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(block)
    return value.hexdigest()

manifest = {
    "runtime": "openjdk",
    "version": sys.argv[2],
    "upstreamCommit": sys.argv[3],
    "upstreamTree": sys.argv[4],
    "buildRecipeCommit": sys.argv[5],
    "buildRecipeTree": sys.argv[6],
    "compatibilityPatches": [
        {"path": patch["path"], "sha256": patch["sha256"]}
        for patch in json.load(open(sys.argv[7], encoding="utf-8"))["runtimes"]["openjdk"]["patches"]
    ] + [
        {"path": patch["path"], "sha256": patch["sha256"]}
        for patch in json.load(open(sys.argv[7], encoding="utf-8"))["runtimes"]["openjdk"]["postRecipePatches"]
    ],
    "androidApi": 26,
    "abi": "arm64-v8a",
    "launcherSha256": digest(root / "jniLibs/arm64-v8a/libjava_runtime.so"),
    "runtimeAssetSha256": digest(root / "assets/openjdk-runtime.zip"),
}
(root / "candidate-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
(root / "assets/openjdk-runtime-manifest.json").write_text(
    json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
)
PY
  cp "$candidate_root/openjdk/candidate-manifest.json" "$work/candidate-manifest.json"
  cp -a "$candidate_root/openjdk" "$work/openjdk-payload"
  cp "$work/candidate-manifest.json" "$marker"
else
  rm -rf "$candidate_root"
  mkdir -p "$candidate_root"
  cp -a "$work/openjdk-payload" "$candidate_root/openjdk"
  cp "$marker" "$candidate_root/candidate-manifest.json"
fi

mkdir -p "$payload_root"
rm -rf "$payload_root/openjdk"
cp -a "$candidate_root/openjdk" "$payload_root/openjdk"

echo "OpenJDK $version Android ARM64/API26 candidate payload staged at $candidate_root/openjdk"
