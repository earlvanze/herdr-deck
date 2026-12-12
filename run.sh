#!/usr/bin/env bash
# Loads HERDR_DECK_TOKEN (and optional HERDR_DECK_PORT) from an env file, then runs the server.
# Default env file: ~/.config/herdr-deck/env  (override with HERDR_DECK_ENV_FILE)
set -euo pipefail
ENV_FILE="${HERDR_DECK_ENV_FILE:-$HOME/.config/herdr-deck/env}"
read_var() { grep -E "^$1=" "$ENV_FILE" 2>/dev/null | tail -1 | cut -d= -f2- | tr -d "\"'" || true; }
if [[ -z "${HERDR_DECK_TOKEN:-}" ]]; then HERDR_DECK_TOKEN="$(read_var HERDR_DECK_TOKEN)"; fi
if [[ -z "${HERDR_DECK_PORT:-}" ]]; then HERDR_DECK_PORT="$(read_var HERDR_DECK_PORT)"; fi
export HERDR_DECK_TOKEN HERDR_DECK_PORT="${HERDR_DECK_PORT:-8742}"
exec python3 -I "$(dirname "$(readlink -f "$0")")/server.py"
