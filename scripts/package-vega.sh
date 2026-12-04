#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../receivers/vega-os"
npm ci
npm run build
npm run package
echo "To install on Vega TV: kdb install dist/cytv-vega.vpkg"
