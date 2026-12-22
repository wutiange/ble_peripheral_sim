#!/bin/sh
set -eu

PLUGIN_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd "$PLUGIN_DIR"
npm run build
python3 ../package.py "$PLUGIN_DIR" --use-repository-version
