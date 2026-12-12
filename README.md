# herdr-deck

Drive your [herdr](https://herdr.dev) coding-agent tabs from a phone, a browser,
or a pair of display glasses, by voice or touch. See every Codex and Claude Code
session and whether it's working, blocked or done. Read its terminal, send prompts and keys,
and start new sessions without opening an SSH client.

- **Server**: one Python file, standard library only. It wraps the `herdr` CLI
  and listens on loopback, so you publish it over Tailscale Serve, an SSH tunnel or a reverse proxy.
- **Web app**: an installable PWA with Web Speech voice control. It works in any
  modern browser, including Samsung DeX windows.
- **Android app**: native, no dependencies. It uses on-device speech recognition, text-to-speech, and a
  full-screen **HUD on any external display**: ASUS AirVision M1, XREAL,
  VITURE, Rokid, or a DeX monitor. The phone becomes the controller.

> herdr-deck is an independent project and is not affiliated with herdr.

## How it works

```
phone / browser / glasses ──HTTPS──▶ tailscale serve ──▶ 127.0.0.1:8742 server.py ──▶ herdr CLI ──▶ herdr session
```

The server calls `herdr tab list`, `herdr agent list|read|prompt|send-keys|start`,
`herdr tab create|close` and `herdr pane read|send-text|send-keys`. Every call uses a fixed argv list, with no shell.
Inputs are checked first: pane, tab and workspace ids by pattern, keys against an
allowlist, new-session folders must be under `$HOME`, and agent kinds are limited to `codex` or `claude`.

## Server setup

Requirements: herdr ≥ 0.9 with a running server, Python ≥ 3.9, and a systemd user session (optional).

```bash
git clone https://github.com/earlvanze/herdr-deck ~/herdr-deck
~/herdr-deck/contrib/install.sh          # creates ~/.config/herdr-deck/env with a random token, starts the service
tailscale serve --bg --https=28742 http://127.0.0.1:8742   # tailnet-only HTTPS (needed for the browser mic)
```

Open `https://<host>.<tailnet>.ts.net:28742/#token=<token>` once on each device.
The page stores the token locally and removes it from the address bar.

Configuration (env file or environment):

| Variable | Default | Meaning |
|---|---|---|
| `HERDR_DECK_TOKEN` | required, ≥ 24 chars | Bearer token for every `/api` call |
| `HERDR_DECK_PORT` | `8742` | Loopback port |
| `HERDR_DECK_ENV_FILE` | `~/.config/herdr-deck/env` | Where `run.sh` reads the variables |
| `HERDR_BIN` | `~/.local/bin/herdr` | herdr binary |

The server refuses to bind anything but loopback. Publish it only on a private
network such as a tailnet, never directly on the internet. Anyone with the token can type
into your agent terminals.

## Voice commands

The same grammar works in the web app and the Android app:

| Say | Does |
|---|---|
| `switch host to <name>` / `connect to <name>` | change host (Android) |
| `switch to <tab>` / `open <tab>` | select a tab (matches label, agent name, prefix or title) |
| `tell <tab> to <message>` | prompt that tab without switching |
| `press enter / escape / interrupt / up / down / tab / shift tab / yes / no / one / two / three` | send keys (approvals, menus, Ctrl-C) |
| `new claude called <name>` / `new codex called <name>` | open a new herdr tab and start the agent in it |
| `status` | spoken summary of working and blocked agents |
| `read back` | speak the last few lines of the selected agent |
| `next tab` / `previous tab`, `bigger` / `smaller` | navigation and HUD text size (Android) |
| anything else | dictated to the selected agent (review first, or turn on auto-send) |

Both apps announce "*tab* finished" when an agent goes from working to idle, and
"*tab* needs approval" when it becomes blocked.

## Android app

```bash
cd android
ANDROID_HOME=~/Android/Sdk ./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
# provision without typing the token on the phone:
adb shell am start -n app.herdrdeck/.MainActivity \
  --es deckUrl https://<host>.<tailnet>.ts.net:28742 --es deckToken "$HERDR_DECK_TOKEN"
```

Or tap the host button (top right) → **+ Add host**. You can save several hosts, one per
machine running herdr-deck. Each host remembers which tab you had selected.

- **Switch hosts:** tap the host button and pick one. Long-press the host button to jump to the next host.
- **Keyboard:** Alt+H opens the host list, and Alt+Shift+←/→ cycles through hosts.
- **Voice:** say "switch host to *name*" or "connect to *name*".
- **adb:** re-run the `am start` command above with `--es deckName <name>` to add or update a host.

**Phone (controller):** tab chips with live status, a selectable terminal view, a key strip
(Enter, Esc, Ctrl-C, arrows, Tab, Shift-Tab, 1/2/3, y/n), the composer and a large mic button.
The ⚙ sheet has server settings, HUD size, the spoken-alert and auto-send toggles, and *Start session*.

**HUD (external display):** starts automatically on the first presentation display.
- The background is pure black, which birdbath and waveguide optics show as transparent. Text is soft white rather than pure white.
- Content stays inside a safe inset away from the blurry lens edges. HUD size can be set from 60 to 100%.
- Monospace output is wrapped to fit the display and follows the bottom of the terminal.
- Tab chips sit across the top, and a voice and status line sits along the bottom.

**Input:**
- Keyboard (DeX, Bluetooth): Alt+M mic, Alt+1…9 tabs, Alt+←/→ cycle tabs,
  Page Up/Down scroll the HUD, Enter sends, Shift+Enter adds a newline.
- Headset button (play/pause or hook): push to talk.
- ASUS AirVision M1 touchbar, through a companion app that rebroadcasts gestures as
  `app.herdrdeck.action.COMPANION_INPUT` (extras `event`, `phase`):

| Gesture | Action |
|---|---|
| one click | talk |
| double click | next tab |
| long click | spoken status |
| two-finger click / long click | Enter / Esc |
| slide forward / backward | scroll HUD |
| long-press slide | previous / next tab |

## API

All routes except `/api/ping` need `Authorization: Bearer <token>`.

| Method | Path | Body | |
|---|---|---|---|
| GET | `/api/state` | | tabs and agents merged |
| GET | `/api/read?pane=w1:p1&lines=300` | | terminal text |
| POST | `/api/prompt` | `{pane, text}` | `herdr agent prompt` |
| POST | `/api/text` | `{pane, text, enter}` | raw text to a shell pane |
| POST | `/api/keys` | `{pane, keys: [...]}` | allowlisted keys |
| POST | `/api/new` | `{kind, label, cwd}` | new tab with an agent started in it |
| POST | `/api/focus` | `{pane}` | focus in the herdr TUI |
| POST | `/api/close` | `{tab}` | close a tab |

## License

MIT
