#!/usr/bin/env python3
"""herdr-deck: tailnet web/voice deck for herdr tabs and Codex/Claude sessions.

Binds 127.0.0.1 only; Tailscale Serve publishes it tailnet-only over HTTPS.
Every /api call needs the bearer token from HERDR_DECK_TOKEN.
All herdr calls use argv lists (no shell) with validated arguments.
"""
import hmac
import json
import os
import re
import subprocess
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

ROOT = Path(__file__).resolve().parent
STATIC = ROOT / "static"
HOST = os.environ.get("HERDR_DECK_HOST", "127.0.0.1")
PORT = int(os.environ.get("HERDR_DECK_PORT", "8742"))
HERDR = os.environ.get("HERDR_BIN", str(Path.home() / ".local/bin/herdr"))
HOME = str(Path.home())
TOKEN = os.environ.get("HERDR_DECK_TOKEN", "")

PANE_RE = re.compile(r"^w[0-9A-Za-z]+:p[0-9A-Za-z]+$")
TAB_RE = re.compile(r"^w[0-9A-Za-z]+:t[0-9A-Za-z]+$")
WS_RE = re.compile(r"^w[0-9A-Za-z]+$")
NAME_RE = re.compile(r"^[a-z][a-z0-9_-]{0,31}$")
KINDS = {"codex", "claude"}
KEYS = {
    "enter", "esc", "tab", "up", "down", "left", "right", "backspace",
    "ctrl-c", "ctrl-d", "ctrl-l", "ctrl-o", "ctrl-r", "ctrl-t",
    "shift-tab", "space", "1", "2", "3", "4", "y", "n",
}
MAX_TEXT = 20000
CONTENT_TYPES = {
    ".html": "text/html; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".json": "application/json",
    ".webmanifest": "application/manifest+json",
    ".svg": "image/svg+xml",
    ".png": "image/png",
}


class HerdrError(Exception):
    pass


def herdr(*args, timeout=20):
    try:
        proc = subprocess.run(
            [HERDR, *args], capture_output=True, text=True, timeout=timeout,
            env={**os.environ, "HOME": HOME},
        )
    except subprocess.TimeoutExpired as exc:
        raise HerdrError(f"herdr timed out: {' '.join(args[:2])}") from exc
    out = proc.stdout.strip()
    if proc.returncode != 0:
        msg = (proc.stderr or out or "herdr failed").strip()
        raise HerdrError(msg[:2000])
    return out


def herdr_json(*args, timeout=20):
    out = herdr(*args, timeout=timeout)
    if not out:
        return {"type": "ok"}
    try:
        data = json.loads(out)
    except json.JSONDecodeError as exc:
        raise HerdrError(f"unexpected herdr output: {out[:300]}") from exc
    if "error" in data:
        raise HerdrError(json.dumps(data["error"])[:2000])
    return data.get("result", data)


def state():
    tabs = herdr_json("tab", "list").get("tabs", [])
    agents = herdr_json("agent", "list").get("agents", [])
    panes = {}
    try:
        for pane in herdr_json("pane", "list").get("panes", []):
            panes.setdefault(pane.get("tab_id"), []).append(pane)
    except HerdrError:
        pass
    by_tab = {}
    for agent in agents:
        by_tab.setdefault(agent.get("tab_id"), []).append(agent)
    rows = []
    for tab in tabs:
        tab_agents = by_tab.get(tab["tab_id"], [])
        primary = tab_agents[0] if tab_agents else None
        tab_panes = panes.get(tab["tab_id"], [])
        rows.append({
            "tab_id": tab["tab_id"],
            "workspace_id": tab.get("workspace_id"),
            "label": tab.get("label") or f"tab {tab.get('number')}",
            "number": tab.get("number"),
            "focused": tab.get("focused", False),
            "status": tab.get("agent_status") or (primary or {}).get("agent_status") or "shell",
            "pane_id": (primary or {}).get("pane_id") or (tab_panes[0].get("pane_id") if tab_panes else None),
            "agent": (primary or {}).get("agent"),
            "name": (primary or {}).get("name"),
            "title": (primary or {}).get("terminal_title_stripped") or "",
            "cwd": (primary or {}).get("foreground_cwd") or (primary or {}).get("cwd"),
            "agents": [
                {k: a.get(k) for k in ("pane_id", "agent", "agent_status", "name", "terminal_title_stripped")}
                for a in tab_agents
            ],
        })
    workspaces = sorted({r["workspace_id"] for r in rows if r["workspace_id"]})
    return {"tabs": rows, "workspaces": workspaces}


def read_pane(pane, lines):
    if not PANE_RE.match(pane):
        raise ValueError("bad pane id")
    lines = max(20, min(int(lines), 2000))
    # Only the on-screen text. herdr's default "recent" source captures an idle
    # full-screen agent's history by scrolling it, which makes every attached
    # herdr client showing that tab jump; polling it every second is unusable.
    return herdr("pane", "read", pane, "--source", "visible", "--format", "text")


def prompt(pane, text):
    if not PANE_RE.match(pane):
        raise ValueError("bad pane id")
    text = (text or "").strip()
    if not text or len(text) > MAX_TEXT:
        raise ValueError("text must be 1-20000 characters")
    return herdr_json("agent", "prompt", pane, text)


def send_text(pane, text, enter):
    if not PANE_RE.match(pane):
        raise ValueError("bad pane id")
    if not text or len(text) > MAX_TEXT:
        raise ValueError("text must be 1-20000 characters")
    result = herdr_json("pane", "send-text", pane, text)
    if enter:
        herdr_json("pane", "send-keys", pane, "enter")
    return result


def send_keys(pane, keys):
    if not PANE_RE.match(pane):
        raise ValueError("bad pane id")
    if not keys or not all(k in KEYS for k in keys):
        raise ValueError(f"keys must be from {sorted(KEYS)}")
    # herdr spells modifiers as ctrl+x / shift+tab.
    keys = [k.replace("ctrl-", "ctrl+").replace("shift-", "shift+") for k in keys]
    try:
        return herdr_json("agent", "send-keys", pane, *keys)
    except HerdrError:
        return herdr_json("pane", "send-keys", pane, *keys)


def new_session(kind, label, cwd, workspace, args):
    if kind not in KINDS:
        raise ValueError("kind must be codex or claude")
    name = re.sub(r"[^a-z0-9_-]+", "-", (label or kind).lower()).strip("-")[:32] or kind
    if not name[0].isalpha():
        name = f"{kind[0]}-{name}"[:32]
    if not NAME_RE.match(name):
        raise ValueError("label must start with a letter")
    cwd = os.path.realpath(os.path.expanduser(cwd or HOME))
    if not (cwd == HOME or cwd.startswith(HOME + os.sep)) or not os.path.isdir(cwd):
        raise ValueError("cwd must be an existing directory under the home folder")
    extra = []
    if args == "yolo" and kind == "codex":
        extra = ["--yolo"]
    create = ["tab", "create", "--cwd", cwd, "--label", label or name, "--no-focus"]
    if workspace:
        if not WS_RE.match(workspace):
            raise ValueError("bad workspace id")
        create[2:2] = ["--workspace", workspace]
    created = herdr_json(*create)
    pane = created["root_pane"]["pane_id"]
    existing = {a.get("name") for a in herdr_json("agent", "list").get("agents", [])}
    base, n = name, 2
    while name in existing:
        suffix = f"-{n}"
        name = base[: 32 - len(suffix)] + suffix
        n += 1
    start = ["agent", "start", name, "--kind", kind, "--pane", pane, "--timeout", "60000"]
    if extra:
        start += ["--", *extra]
    started = herdr_json(*start, timeout=75)
    return {"tab": created.get("tab"), "pane_id": pane, "name": name, "start": started}


def focus(pane):
    if not PANE_RE.match(pane):
        raise ValueError("bad pane id")
    return herdr_json("agent", "focus", pane)


def close_tab(tab):
    if not TAB_RE.match(tab):
        raise ValueError("bad tab id")
    return herdr_json("tab", "close", tab)


class Handler(BaseHTTPRequestHandler):
    server_version = "herdr-deck/1"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, self.path.split("?")[0]))

    def _send(self, code, body, ctype="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Permissions-Policy", "microphone=(self)")
        self.end_headers()
        self.wfile.write(data)

    def _authed(self):
        if not TOKEN:
            return False
        header = self.headers.get("Authorization", "")
        supplied = header[7:] if header.startswith("Bearer ") else ""
        return hmac.compare_digest(supplied.encode(), TOKEN.encode())

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length > 64 * 1024:
            raise ValueError("body too large")
        return json.loads(self.rfile.read(length) or b"{}")

    def _static(self, path):
        rel = "index.html" if path in ("", "/") else path.lstrip("/")
        target = (STATIC / rel).resolve()
        if STATIC.resolve() not in target.parents or not target.is_file():
            return self._send(404, {"error": "not found"})
        self._send(200, target.read_bytes(), CONTENT_TYPES.get(target.suffix, "application/octet-stream"))

    def do_GET(self):
        url = urlparse(self.path)
        if not url.path.startswith("/api/"):
            return self._static(url.path)
        if url.path == "/api/ping":
            return self._send(200, {"ok": True, "auth": self._authed()})
        if not self._authed():
            return self._send(401, {"error": "unauthorized"})
        q = parse_qs(url.query)
        try:
            if url.path == "/api/state":
                return self._send(200, state())
            if url.path == "/api/read":
                text = read_pane(q.get("pane", [""])[0], q.get("lines", ["300"])[0])
                return self._send(200, {"text": text})
        except (HerdrError, ValueError) as exc:
            return self._send(400, {"error": str(exc)})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        url = urlparse(self.path)
        if not self._authed():
            return self._send(401, {"error": "unauthorized"})
        try:
            body = self._body()
            routes = {
                "/api/prompt": lambda: prompt(body.get("pane", ""), body.get("text", "")),
                "/api/text": lambda: send_text(body.get("pane", ""), body.get("text", ""), bool(body.get("enter"))),
                "/api/keys": lambda: send_keys(body.get("pane", ""), body.get("keys") or []),
                "/api/new": lambda: new_session(
                    body.get("kind", ""), body.get("label", ""), body.get("cwd", ""),
                    body.get("workspace", ""), body.get("args", "")),
                "/api/focus": lambda: focus(body.get("pane", "")),
                "/api/close": lambda: close_tab(body.get("tab", "")),
            }
            if url.path not in routes:
                return self._send(404, {"error": "not found"})
            return self._send(200, {"ok": True, "result": routes[url.path]()})
        except (HerdrError, ValueError, json.JSONDecodeError) as exc:
            return self._send(400, {"error": str(exc)})


def main():
    if not TOKEN or len(TOKEN) < 24:
        sys.exit("HERDR_DECK_TOKEN missing or too short")
    if HOST not in ("127.0.0.1", "::1", "localhost"):
        sys.exit("herdr-deck binds loopback only; publish with tailscale serve")
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    print(f"herdr-deck on http://{HOST}:{PORT}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
