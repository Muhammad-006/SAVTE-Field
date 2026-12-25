#!/usr/bin/env sh
# Starts the gateway on Linux or macOS. The first run sets up its Python packages.
set -e
cd "$(dirname "$0")"
[ -x .venv/bin/python ] || { python3 -m venv .venv && .venv/bin/python -m pip install -q -r requirements.txt; }
exec .venv/bin/python -m savte_gateway "$@"
