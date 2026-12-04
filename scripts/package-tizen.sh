#!/usr/bin/env bash
set -euo pipefail
TV_IP="${1:?Usage: $0 <tizen-tv-ip>}"
cd "$(dirname "$0")/../receivers/web-shared"
npm ci && npm run build
cd ../tizen-web
tizen build-web -- .
tizen package -t wgt -o dist -- .
sdb connect "${TV_IP}:26101"
tizen install -n dist/*.wgt -t "${TV_IP}"
