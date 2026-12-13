"""Drives the egress guard addon's own hooks outside mitmproxy (GuardAddonHookSpec and the record
wire identity spec of fix-egress-denial-channel).

Standard input: one JSON object with
  "script"    the addon's text, run unmodified;
  "allowlist" the rendered allowlist JSON array, served as /gnomish-guard/allowlist.json;
  "settings"  the rendered settings JSON object, served as /gnomish-guard/settings.json;
  "steps"     a list, run in order. The addon is loaded once before the first step, and again,
              as a fresh start of the guard, at every step {"load": true}. Any other step is one
              flow through one hook: {"hook": "http_connect" | "request", "host": ..., "port": ...,
              "method": ..., "path": ...}, optionally "raiseOnHost": true (reading the request's
              host raises) and "failingStderr": true (a write to standard error raises).

Standard output: one JSON line per step, in order. A load step prints {"load": true, "stderr": s};
a flow step prints {"status": n or null, "body": text or null, "raised": name or null,
"stderr": s}, where status and body are the response the addon set on the flow, raised names an
exception that left the hook, and s is everything the addon wrote to standard error during the
step. The addon's standard error is captured in the harness, never on the process's own, so an
interpreter's noise there cannot be mistaken for a record.
"""

import builtins
import io
import json
import sys
import types

# Imported before any capture: an interpreter may print noise on standard error at the first
# import of these, and the addon's own import then finds them loaded.
import hashlib  # noqa: F401
import secrets  # noqa: F401

document = json.load(sys.stdin)


class _Response:
    @staticmethod
    def make(status_code, content=b"", headers=None):
        return types.SimpleNamespace(status_code=status_code, content=content)


mitmproxy = types.ModuleType("mitmproxy")
mitmproxy.http = types.SimpleNamespace(Response=_Response)
sys.modules["mitmproxy"] = mitmproxy

_mounted = {
    "/gnomish-guard/allowlist.json": document["allowlist"],
    "/gnomish-guard/settings.json": document["settings"],
}
_real_open = builtins.open


def _open(path, *args, **kwargs):
    if path in _mounted:
        return io.StringIO(_mounted[path])
    return _real_open(path, *args, **kwargs)


class _FailingStderr:
    def write(self, text):
        raise OSError("standard error refused the write")

    def flush(self):
        raise OSError("standard error refused the flush")


class _Request:
    def __init__(self, step):
        self._step = step
        self.port = step.get("port", 443)
        self.method = step.get("method", "CONNECT")
        self.path = step.get("path", "")

    @property
    def host(self):
        if self._step.get("raiseOnHost"):
            raise RuntimeError("the request's host could not be read")
        return self._step["host"]


def _captured(action, failing):
    """Runs action with the addon's standard error captured; answers what it wrote."""
    buffer = io.StringIO()
    real = sys.stderr
    sys.stderr = _FailingStderr() if failing else buffer
    try:
        action()
    finally:
        sys.stderr = real
    return buffer.getvalue()


def _load():
    namespace = {"__name__": "guard"}
    builtins.open = _open
    try:
        exec(compile(document["script"], "guard.py", "exec"), namespace)
    finally:
        builtins.open = _real_open
    return namespace


def _flow(addon, step):
    flow = types.SimpleNamespace(request=_Request(step), response=None)
    outcome = {"raised": None}

    def run():
        try:
            addon[step["hook"]](flow)
        except Exception as e:  # reported, not fatal: a spec may assert that a hook raised
            outcome["raised"] = type(e).__name__

    stderr = _captured(run, step.get("failingStderr", False))
    response = flow.response
    return {
        "status": None if response is None else response.status_code,
        "body": None if response is None else response.content.decode("utf-8"),
        "raised": outcome["raised"],
        "stderr": stderr,
    }


holder = {"addon": None}
_captured(lambda: holder.update(addon=_load()), False)
for step in document["steps"]:
    if step.get("load"):
        text = _captured(lambda: holder.update(addon=_load()), False)
        print(json.dumps({"load": True, "stderr": text}))
    else:
        print(json.dumps(_flow(holder["addon"], step)))
