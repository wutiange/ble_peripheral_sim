#!/bin/sh
set -eu

PLUGIN_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd "$PLUGIN_DIR"
npm run build
npx --no-install @ble-peripheral/plugin-core package "$PLUGIN_DIR" \
  --use-repository-version
