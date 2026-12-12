#!/usr/bin/env bash
# One-time setup: token file + systemd user service. Prints the token once so you can pair a client.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CONF="$HOME/.config/herdr-deck"
mkdir -p "$CONF" "$HOME/.config/systemd/user"
if ! grep -q '^HERDR_DECK_TOKEN=' "$CONF/env" 2>/dev/null; then
  umask 077
  printf 'HERDR_DECK_TOKEN=%s\nHERDR_DECK_PORT=8742\n' "$(python3 -c 'import secrets;print(secrets.token_urlsafe(32))')" > "$CONF/env"
fi
sed "s|%h/herdr-deck/run.sh|$ROOT/run.sh|" "$ROOT/contrib/herdr-deck.service" > "$HOME/.config/systemd/user/herdr-deck.service"
systemctl --user daemon-reload
systemctl --user enable --now herdr-deck
echo "herdr-deck running on 127.0.0.1:$(grep '^HERDR_DECK_PORT=' "$CONF/env" | cut -d= -f2)"
echo "Token is in $CONF/env"
