#!/usr/bin/env bash
#
# SPDX-FileCopyrightText: 2023-2026 IacobIacob01
# SPDX-License-Identifier: Apache-2.0
#
# Cross-compiles libjxl (decode-only, static, with skcms + brotli + highway + jxl_threads) for
# Android using the NDK CMake toolchain, and installs the resulting static libs + headers into
#   app/androidApp/src/main/cpp/jxlcodec/<abi>/{include,lib}
# so the app's CMakeLists can link them without any build-time downloads.
#
# Run once per machine (and again only when bumping LIBJXL_VERSION):
#   scripts/native/build-jxl.sh            # builds arm64-v8a (device/dev ABI)
#   scripts/native/build-jxl.sh all        # builds all four ABIs for release
#
# Requires: internet access, the pinned NDK, and CMake — SDK CMake 3.31.x is preferred, but a
# CMake 4 system cmake also works via NATIVE_CMAKE_POLICY_MIN.
set -euo pipefail

# --- Pinned versions (third_party commits match libjxl v0.13.0 deps.sh) ----------------------
LIBJXL_VERSION="0.13.0"
LIBJXL_SHA="24d18c9af2d1f5a17730b3f8d3f70a5c16e5ac303f5d9d5fe9dc00cf7ca82af2"

BROTLI_COMMIT="db24a98aed38a16de78cc05ca15cdd8dc2a0d92d"
BROTLI_SHA="113b9685dfc14dd2f3360d077283266eec2fbdfb0fe3e5600f11be151da0d68e"

HIGHWAY_COMMIT="457c891775a7397bdb0376bb1031e6e027af1c48"
HIGHWAY_SHA="5124b0501c98d9930dbb065bfa1a5bbbd59ce0f12facb7e1e33aaef01a5f1f1a"

SKCMS_COMMIT="96d9171c94b937a1b5f0293de7309ac16311b722"
SKCMS_SHA="9bb4b5bba0b7c04f6c2bce9ff713d61e23c9a20c4945161ae16290498ad74627"

ANDROID_API=29                          # matches app minSdk
CMAKE_VERSION="3.31.6"                  # preferred SDK CMake; 4.x works via NATIVE_CMAKE_POLICY_MIN

# --- Paths -----------------------------------------------------------------------------------
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
source "$SCRIPT_DIR/native-common.sh"
OUT_ROOT="${NATIVE_OUTPUT_BASE:-$REPO_ROOT/app/androidApp/src/main/cpp}/jxlcodec"

# Resolve the Android SDK from local.properties (sdk.dir) or the environment.
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
    SDK="$(native_read_property "$REPO_ROOT/local.properties" sdk.dir || true)"
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
    echo "ERROR: Android SDK not found. Set ANDROID_HOME or sdk.dir in local.properties." >&2
    exit 1
fi

NDK_VERSION="$(sed -n 's/^refra\.ndkVersion=//p' "$REPO_ROOT/gradle.properties" | head -n1)"
NDK_DIR="$SDK/ndk/$NDK_VERSION"
TOOLCHAIN="$NDK_DIR/build/cmake/android.toolchain.cmake"
if [ -z "$NDK_VERSION" ] || [ ! -f "$TOOLCHAIN" ] ||
    ! grep -Fqx "Pkg.Revision = $NDK_VERSION" "$NDK_DIR/source.properties"; then
    echo "ERROR: Pinned NDK $NDK_VERSION not found or invalid. Install ndk;$NDK_VERSION." >&2
    exit 1
fi

CMAKE_BIN="$SDK/cmake/$CMAKE_VERSION/bin/cmake"
NINJA_BIN="$SDK/cmake/$CMAKE_VERSION/bin/ninja"
if [ ! -x "$CMAKE_BIN" ]; then
    CMAKE_BIN="$(command -v cmake || true)"
    NINJA_BIN="$(command -v ninja || true)"
fi
if [ -z "$CMAKE_BIN" ]; then echo "ERROR: cmake $CMAKE_VERSION not found." >&2; exit 1; fi

echo "SDK      = $SDK"
echo "NDK      = $NDK_DIR"
echo "CMake    = $CMAKE_BIN"
echo "Out      = $OUT_ROOT"

# --- Source download (cached in NATIVE_DOWNLOAD_CACHE) ---------------------------------------
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
JXL_SRC="$WORK/libjxl"
native_set_reproducible_env

# Exclude tools/benchmark/metrics symlinks that Windows tar cannot create; tools are disabled.
native_prepare_source LIBJXL_SOURCE_DIR libjxl "$JXL_SRC" \
    "https://github.com/libjxl/libjxl/archive/refs/tags/v$LIBJXL_VERSION.tar.gz" \
    "$LIBJXL_SHA" CMakeLists.txt "*/tools/benchmark/metrics/*"
native_prepare_source LIBJXL_BROTLI_SOURCE_DIR libjxl-brotli "$JXL_SRC/third_party/brotli" \
    "https://github.com/google/brotli/archive/$BROTLI_COMMIT.tar.gz" \
    "$BROTLI_SHA" CMakeLists.txt
native_prepare_source LIBJXL_HIGHWAY_SOURCE_DIR libjxl-highway "$JXL_SRC/third_party/highway" \
    "https://github.com/google/highway/archive/$HIGHWAY_COMMIT.tar.gz" \
    "$HIGHWAY_SHA" CMakeLists.txt
native_prepare_source LIBJXL_SKCMS_SOURCE_DIR libjxl-skcms "$JXL_SRC/third_party/skcms" \
    "https://github.com/google/skcms/archive/$SKCMS_COMMIT.tar.gz" \
    "$SKCMS_SHA" skcms.cc

build_abi() {
    local ABI="$1"
    echo "================================================================"
    echo "==> Building libjxl (decoder) for $ABI"
    echo "================================================================"
    local BUILD="$WORK/build-$ABI"
    local OUT="$OUT_ROOT/$ABI"
    rm -rf "$OUT"
    mkdir -p "$OUT/lib" "$OUT/include/jxl"

    # Disable rarely-used Highway multiversion targets (SVE/SVE2/BF16/EMU128/AVX3) so the static
    # archive and final .so stay compact while keeping full NEON / SSE4 / AVX2 acceleration.
    local FLAGS="-Os -ffunction-sections -fdata-sections ${NATIVE_REPRO_FLAGS}"
    # Highway disables NEON on armv7 without VFPv4, and the NDK's armeabi-v7a default is VFPv3, so
    # EMU128 is the only baseline target there and has to stay enabled.
    local HWY_EMU128=OFF
    if [ "$ABI" = "armeabi-v7a" ]; then HWY_EMU128=ON; fi

    "$CMAKE_BIN" -S "$JXL_SRC" -B "$BUILD" -G Ninja \
        -DCMAKE_MAKE_PROGRAM="$NINJA_BIN" \
        -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
        -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$ANDROID_API" \
        -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_C_FLAGS="$FLAGS" -DCMAKE_CXX_FLAGS="$FLAGS" \
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_SKIP_RPATH=ON \
        -DBUILD_SHARED_LIBS=OFF -DBUILD_TESTING=OFF "$NATIVE_CMAKE_POLICY_MIN" \
        -DJPEGXL_ENABLE_TOOLS=OFF \
        -DJPEGXL_ENABLE_DOXYGEN=OFF \
        -DJPEGXL_ENABLE_MANPAGES=OFF \
        -DJPEGXL_ENABLE_BENCHMARK=OFF \
        -DJPEGXL_ENABLE_EXAMPLES=OFF \
        -DJPEGXL_ENABLE_JNI=OFF \
        -DJPEGXL_ENABLE_SJPEG=OFF \
        -DJPEGXL_ENABLE_OPENEXR=OFF \
        -DJPEGXL_ENABLE_FUZZERS=OFF \
        -DJPEGXL_ENABLE_SKCMS=ON \
        -DJPEGXL_ENABLE_TRANSCODE_JPEG=OFF \
        -DJPEGXL_ENABLE_BOXES=ON \
        -DJPEGXL_FORCE_SYSTEM_BROTLI=OFF \
        -DJPEGXL_FORCE_SYSTEM_HWY=OFF \
        -DJPEGXL_ENABLE_HWY_SVE=OFF \
        -DJPEGXL_ENABLE_HWY_SVE2=OFF \
        -DJPEGXL_ENABLE_HWY_SVE2_128=OFF \
        -DJPEGXL_ENABLE_HWY_NEON_BF16=OFF \
        -DJPEGXL_ENABLE_HWY_EMU128="$HWY_EMU128" \
        -DJPEGXL_ENABLE_HWY_AVX3=OFF \
        -DJPEGXL_ENABLE_HWY_AVX3_DL=OFF \
        -DBROTLI_DISABLE_TESTS=ON \
        -DHWY_ENABLE_TESTS=OFF \
        -DHWY_ENABLE_EXAMPLES=OFF \
        -DHWY_ENABLE_CONTRIB=OFF

    # Build only the decoder, CMS (skcms), and thread runner libraries — skip the encoder.
    "$CMAKE_BIN" --build "$BUILD" --target jxl_dec jxl_cms jxl_threads

    cp -f "$BUILD/lib/libjxl_dec.a" "$OUT/lib/"
    cp -f "$BUILD/lib/libjxl_cms.a" "$OUT/lib/"
    cp -f "$BUILD/lib/libjxl_threads.a" "$OUT/lib/"
    cp -f "$BUILD/third_party/highway/libhwy.a" "$OUT/lib/"
    cp -f "$BUILD/third_party/brotli/libbrotlidec.a" "$OUT/lib/"
    cp -f "$BUILD/third_party/brotli/libbrotlicommon.a" "$OUT/lib/"
    cp -f "$BUILD/lib/include/jxl/"*.h "$OUT/include/jxl/"

    native_normalize_archives "$OUT/lib/"*.a
    echo "==> Installed $ABI: $(ls -1 "$OUT/lib")"
}

# --- ABI selection ---------------------------------------------------------------------------
declare -a ABIS=()
add_abi() {
    local a="$1"
    for existing in "${ABIS[@]:-}"; do [ "$existing" = "$a" ] && return; done
    ABIS+=("$a")
}
if [ "$#" -eq 0 ]; then
    add_abi "arm64-v8a"
else
    for arg in "$@"; do
        case "$(echo "$arg" | tr '[:upper:]' '[:lower:]')" in
            all|universal)   add_abi "arm64-v8a"; add_abi "armeabi-v7a"; add_abi "x86_64"; add_abi "x86" ;;
            arm64-v8a|arm64) add_abi "arm64-v8a" ;;
            armeabi-v7a|arm) add_abi "armeabi-v7a" ;;
            x86_64)          add_abi "x86_64" ;;
            x86)             add_abi "x86" ;;
            ci)              : ;;
            *) echo "WARNING: unknown ABI arg '$arg', skipping" >&2 ;;
        esac
    done
fi
if [ "${#ABIS[@]}" -eq 0 ]; then add_abi "arm64-v8a"; fi

for abi in "${ABIS[@]}"; do
    build_abi "$abi"
done

echo "DONE. Prebuilt libs under: $OUT_ROOT"
