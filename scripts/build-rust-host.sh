#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE_DIR="${ROOT_DIR}/rust/wjust-core"

echo "==> Building host libwjust_core for JVM tests..."
cargo build --manifest-path "${CRATE_DIR}/Cargo.toml" --release
ls -lh "${CRATE_DIR}/target/release/"libwjust_core.*
