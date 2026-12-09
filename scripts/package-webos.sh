#!/usr/bin/env bash
set -euo pipefail
TV_NAME="${1:?Usage: $0 <ares-device-name>}"
cd "$(dirname "$0")/../receivers/web-shared"
npm ci && npm run build
cd ../webos-ipk
ares-package . -o dist
ares-install -d "${TV_NAME}" dist/*.ipk
ares-launch -d "${TV_NAME}" com.synch.receiver.webos
