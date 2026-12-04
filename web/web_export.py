import base64
import json
import logging
import os
import subprocess
import threading
import time
import urllib.request

import websocket

APP_URL = os.environ.get("SHIFTER_BOT_APP_URL", "http://127.0.0.1:5050/")
CHROME_ENV = os.environ.get("CHROME_PATH", "")


def _chrome_candidates():
    cands = []
    if CHROME_ENV:
        cands.append(CHROME_ENV)
    cands += [
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
    ]
    return cands


def _find_chrome():
    for c in _chrome_candidates():
        if os.path.exists(c):
            return c
    return None


class ChromeRenderer:
    def __init__(self, port=9334):
        self.port = port
        self.proc = None
        self.profile = os.path.join(os.environ.get("TEMP", "/tmp"), "shifter_bot_chrome_profile")
        self.lock = threading.Lock()

    def _start(self):
        chrome = _find_chrome()
        if not chrome:
            raise RuntimeError("Chrome no encontrado")
        cmd = [
            chrome,
            "--headless=new",
            "--disable-gpu",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-extensions",
            f"--remote-debugging-port={self.port}",
            f"--remote-allow-origins=http://127.0.0.1:{self.port}",  # solo este programa, no páginas web
            "--remote-debugging-address=127.0.0.1",
            f"--user-data-dir={self.profile}",
            "--window-size=1400,1000",
            "about:blank",
        ]
        self.proc = subprocess.Popen(
            cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=0x08000000
        )
        for _ in range(50):
            if self._page_target() is not None:
                return
            time.sleep(0.2)
        raise RuntimeError("Chrome no respondió")

    def _page_target(self):
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{self.port}/json", timeout=2) as f:
                targets = json.load(f)
        except Exception:
            return None
        for t in targets:
            if t.get("type") == "page":
                return t
        return None

    def _ensure_page(self):
        target = self._page_target()
        if target is None:
            return None
        return target["webSocketDebuggerUrl"]

    def _eval(self, ws, expr, await_promise=False, timeout=60):
        payload = {
            "id": int(time.time() * 1000) % 1000000,
            "method": "Runtime.evaluate",
            "params": {"expression": expr, "awaitPromise": await_promise, "returnByValue": True},
        }
        ws.send(json.dumps(payload))
        deadline = time.time() + timeout
        while time.time() < deadline:
            ws.settimeout(deadline - time.time())
            msg = json.loads(ws.recv())
            if msg.get("id") == payload["id"]:
                result = msg.get("result", {}).get("result", {})
                if result.get("subtype") == "error":
                    raise RuntimeError(result.get("description") or "error JS")
                if "value" in result:
                    return result["value"]
                raise RuntimeError("sin valor en la respuesta JS")
        raise TimeoutError("timeout en la página")

    API_VERSION = 8

    def _call(self, js):
        with self.lock:
            ws = None
            try:
                if self.proc is None or self.proc.poll() is not None:
                    self._start()
                ws_url = self._ensure_page()
                if ws_url is None:
                    raise RuntimeError("no hay página abierta")
                ws = websocket.create_connection(ws_url, timeout=60, origin=f"http://127.0.0.1:{self.port}")
                ready_expr = (
                    f"typeof window.shifterRender === 'object' "
                    f"&& window.shifterRender.v === {self.API_VERSION}"
                )
                ready = self._eval(ws, ready_expr, timeout=30)
                if not ready:
                    self._eval(ws, "location.href = " + json.dumps(APP_URL), timeout=10)
                    for _ in range(60):
                        time.sleep(0.5)
                        try:
                            if self._eval(ws, ready_expr, timeout=5):
                                break
                        except Exception:
                            pass
                return self._eval(ws, js, await_promise=True, timeout=90)
            finally:
                if ws:
                    try:
                        ws.close()
                    except Exception:
                        pass

    def render(self, kind, year, month, person_id, compare_ids=None, mode="libres", anchor=None):
        compare = list(compare_ids or [])
        js = (
            f"(async () => {{ window.shifterRender.setActive({person_id}); "
            f"window.shifterRender.setCompare({json.dumps(compare)}); "
            f"window.shifterRender.setMode({json.dumps(mode)}); "
        )
        if kind == "stats":
            js += f"return await window.shifterRender.renderStats({year}, {month}); }}"
        elif kind == "week":
            js += f"return await window.shifterRender.renderWeek({year}, {month}, {json.dumps(anchor)}); }}"
        elif kind == "day":
            day = int(str(anchor).split("-")[2]) if anchor else 1
            js += f"return await window.shifterRender.renderDay({year}, {month}, {day}); }}"
        else:
            js += f"return await window.shifterRender.renderMonth({year}, {month}); }}"
        js += ")()"
        data_url = self._call(js)
        if not isinstance(data_url, str) or "," not in data_url:
            raise RuntimeError("respuesta inesperada del render")
        return base64.b64decode(data_url.split(",", 1)[1])

    def stop(self):
        if self.proc and self.proc.poll() is None:
            try:
                self.proc.terminate()
            except Exception:
                pass
        self.proc = None


_renderer = None
_renderer_lock = threading.Lock()


def get_renderer():
    global _renderer
    with _renderer_lock:
        if _renderer is None:
            _renderer = ChromeRenderer()
        return _renderer


def render_png(kind, year, month, person_id, compare_ids=None, mode="libres", anchor=None):
    chrome_error = None
    try:
        return get_renderer().render(kind, year, month, person_id, compare_ids, mode, anchor)
    except Exception as e:
        chrome_error = e
        logging.getLogger("shifter_bot").warning(
            "Render web falló (%s); usando respaldo PIL", e)
    from renderer import render_month as pil_month
    from renderer import render_stats as pil_stats
    from renderer import render_week as pil_week
    from renderer import render_day as pil_day
    from renderer import to_png_bytes
    img = None
    if kind == "stats":
        img = pil_stats(year, month, person_id)
    elif kind == "week":
        img = pil_week(year, month, anchor or f"{year:04d}-{month:02d}-01", person_id, compare_ids, mode)
    elif kind == "day":
        day = int(str(anchor).split("-")[2]) if anchor else 1
        img = pil_day(year, month, day, person_id)
    else:
        img = pil_month(year, month, person_id, compare_ids, mode)
    return to_png_bytes(img)
