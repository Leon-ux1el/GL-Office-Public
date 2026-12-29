#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export OFFICE_PREVIEW=1
export OFFICE_KEYSTORE="$PWD/signing/preview.p12"
: "${OFFICE_SIGN_PASSWORD:?Set local preview signing password}"
export OFFICE_SIGN_PASSWORD
bash tools/build.sh

