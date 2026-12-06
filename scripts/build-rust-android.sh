#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE_DIR="${ROOT_DIR}/rust/wjust-core"
OUT_JNI_DIR="${ROOT_DIR}/native-core/src/main/jniLibs"
MIN_SDK="${WJUST_RUST_MIN_SDK:-24}"
ABIS_CSV="${WJUST_RUST_ABIS:-arm64-v8a,armeabi-v7a}"

resolve_ndk() {
  if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "${ANDROID_NDK_HOME}" ]; then
    echo "${ANDROID_NDK_HOME}"
    return 0
  fi
  if [ -n "${ANDROID_NDK_LATEST_HOME:-}" ] && [ -d "${ANDROID_NDK_LATEST_HOME}" ]; then
    echo "${ANDROID_NDK_LATEST_HOME}"
    return 0
  fi
  if [ -n "${ANDROID_NDK_ROOT:-}" ] && [ -d "${ANDROID_NDK_ROOT}" ]; then
    echo "${ANDROID_NDK_ROOT}"
    return 0
  fi
  local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
  if [ -d "${sdk}/ndk" ]; then
    local latest
    latest="$(ls -1 "${sdk}/ndk" | sort -V | tail -n 1 || true)"
    if [ -n "${latest}" ] && [ -d "${sdk}/ndk/${latest}" ]; then
      echo "${sdk}/ndk/${latest}"
      return 0
    fi
  fi
  return 1
}

NDK_DIR="$(resolve_ndk)" || {
  echo "ERROR: Android NDK tidak ditemukan. Set ANDROID_NDK_HOME atau instal NDK via sdkmanager." >&2
  exit 1
}

HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m)"
case "${HOST_TAG}" in
  linux-x86_64) HOST_PREBUILT="linux-x86_64" ;;
  darwin-arm64|darwin-x86_64) HOST_PREBUILT="darwin-x86_64" ;;
  *) HOST_PREBUILT="linux-x86_64" ;;
esac

TOOLCHAIN_BIN="${NDK_DIR}/toolchains/llvm/prebuilt/${HOST_PREBUILT}/bin"
if [ ! -d "${TOOLCHAIN_BIN}" ]; then
  echo "ERROR: NDK LLVM toolchain tidak ditemukan di ${TOOLCHAIN_BIN}" >&2
  exit 1
fi

echo "==> Building libwjust_core.so using NDK: ${NDK_DIR} (ABIs: ${ABIS_CSV}, minSdk: ${MIN_SDK})"
mkdir -p "${OUT_JNI_DIR}"

IFS=',' read -ra ABIS <<< "${ABIS_CSV}"
for abi in "${ABIS[@]}"; do
  abi="$(echo "${abi}" | xargs)"
  case "${abi}" in
    arm64-v8a)
      TARGET="aarch64-linux-android"
      LINKER="${TOOLCHAIN_BIN}/aarch64-linux-android${MIN_SDK}-clang"
      LINKER_ENV="CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
      ;;
    armeabi-v7a)
      TARGET="armv7-linux-androideabi"
      LINKER="${TOOLCHAIN_BIN}/armv7a-linux-androideabi${MIN_SDK}-clang"
      LINKER_ENV="CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER"
      ;;
    x86_64)
      TARGET="x86_64-linux-android"
      LINKER="${TOOLCHAIN_BIN}/x86_64-linux-android${MIN_SDK}-clang"
      LINKER_ENV="CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER"
      ;;
    *)
      echo "ERROR: ABI tidak didukung: ${abi}" >&2
      exit 1
      ;;
  esac

  if [ ! -x "${LINKER}" ]; then
    echo "ERROR: NDK linker tidak ditemukan: ${LINKER}" >&2
    exit 1
  fi

  echo "--> Compiling ${abi} (${TARGET})..."
  RUSTFLAGS_ENV=""
  RUSTFLAGS_VAL=""
  if [[ "${abi}" == "arm64-v8a" ]]; then
    RUSTFLAGS_ENV="CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS"
    RUSTFLAGS_VAL="-C link-arg=-Wl,-z,max-page-size=16384"
  elif [[ "${abi}" == "x86_64" ]]; then
    RUSTFLAGS_ENV="CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS"
    RUSTFLAGS_VAL="-C link-arg=-Wl,-z,max-page-size=16384"
  fi

  (
    cd "${CRATE_DIR}"
    if [ -n "${RUSTFLAGS_ENV}" ]; then
      env "${LINKER_ENV}=${LINKER}" \
        "${RUSTFLAGS_ENV}=${RUSTFLAGS_VAL}" \
        "AR_${TARGET//-/_}=${TOOLCHAIN_BIN}/llvm-ar" \
        cargo build --release --target "${TARGET}"
    else
      env "${LINKER_ENV}=${LINKER}" \
        "AR_${TARGET//-/_}=${TOOLCHAIN_BIN}/llvm-ar" \
        cargo build --release --target "${TARGET}"
    fi
  )

  SO_SRC="${CRATE_DIR}/target/${TARGET}/release/libwjust_core.so"
  SO_DST_DIR="${OUT_JNI_DIR}/${abi}"
  mkdir -p "${SO_DST_DIR}"
  cp "${SO_SRC}" "${SO_DST_DIR}/libwjust_core.so"
  ls -lh "${SO_DST_DIR}/libwjust_core.so"

  if [[ "${abi}" == "arm64-v8a" || "${abi}" == "x86_64" ]] && command -v readelf >/dev/null 2>&1; then
    echo "    Checking 16 KB ELF LOAD alignment for ${abi}:"
    LOAD_LINES="$(readelf -lW "${SO_DST_DIR}/libwjust_core.so" | grep -E '^\s*LOAD\s')"
    echo "${LOAD_LINES}"
    if [ -z "${LOAD_LINES}" ]; then
      echo "ERROR: No LOAD segments found in ${abi} libwjust_core.so!" >&2
      exit 1
    fi
    while IFS= read -r line; do
      align_hex="$(echo "${line}" | awk '{print $NF}')"
      align_dec=$((align_hex))
      if [ "${align_dec}" -lt 16384 ]; then
        echo "ERROR: ${abi} libwjust_core.so LOAD alignment ${align_hex} (< 16 KB)!" >&2
        exit 1
      fi
    done <<< "${LOAD_LINES}"
  fi
done

echo "==> Done! Native libraries staged in ${OUT_JNI_DIR}"
