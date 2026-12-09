"""Genera el caso de prueba que compara las reglas de la PC con las del móvil (Engine.kt).

python tools/make_parity.py ../shifter-android/app/src/test/resources/parity.json

Usa una base temporal con datos inventados: lanza cambios aleatorios contra la API real y guarda,
tras cada uno, si la PC lo aceptó y cómo quedaron los días de esa persona.
"""
import datetime
import json
import os
import random
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.environ["SHIFTER_DB_PATH"] = os.path.join(tempfile.mkdtemp(), "shifter.db")

from app import app  # noqa: E402

out = sys.argv[1]
rnd = random.Random(7)
c = app.test_client()
for name in ("Ana", "Beto", "Caro"):
    c.post("/api/people", json={"name": name, "color": "#336699"})
start = c.get("/api/sync").get_json()
shifts = {s["abbr"]: s["id"] for s in start["shifts"]}
people = [p["id"] for p in start["people"]]
days = [f"2026-11-{d:02d}" for d in range(20, 31)] + [f"2026-12-{d:02d}" for d in range(1, 21)]
work = ["M", "T", "N"]
tasks = ["A", "B", "E", "F", "G", "H", "MT", "REL", "I", "J", "K", "CE", "FG", "X"]


def sig(pid):
    rows = c.get("/api/sync").get_json()["assignments"]
    by = {}
    for a in rows:
        if a["person_id"] == pid:
            by.setdefault(a["date"], []).append(f'{a["shift_id"]}/{a["task"]}/{bool(a["is_lead"])}/{a["custom_start"]}/{a["custom_end"]}')
    return {d: sorted(v) for d, v in sorted(by.items())}


def all_ids(pid):
    return [a["id"] for a in c.get("/api/sync").get_json()["assignments"] if a["person_id"] == pid]


def work_rows(pid, near=None):
    st = c.get("/api/sync").get_json()
    groups = {s["id"]: s["shift_group"] for s in st["shifts"]}
    rows = [a for a in st["assignments"] if a["person_id"] == pid and groups.get(a["shift_id"]) in ("mañana", "tarde", "noche")]
    if near:
        d0 = days.index(near) if near in days else 0
        rows = [a for a in rows if a["date"] in days[max(0, d0 - 3): d0 + 4]]
    return rows


steps = []
suggest_cases = []
while len(steps) < 400:
    pid = rnd.choice(people)
    date = rnd.choice(days)
    if rnd.random() < 0.09:
        # cambio con otra persona (proponer o aprobar), que el móvil ahora hace sin conexión
        pend = [s for s in c.get("/api/sync").get_json()["swaps"] if s["status"] == "pendiente" and s["person_a"] != s["person_b"]]
        if pend and rnd.random() < 0.4:
            op = ("POST", f"/api/swaps/{rnd.choice(pend)['id']}/approve", {"exception": rnd.random() < 0.5})
        else:
            mine = work_rows(pid)
            if not mine:
                continue
            a = rnd.choice(mine)
            other = rnd.choice([p for p in people if p != pid])
            theirs = work_rows(other, a["date"])
            if not theirs:
                continue
            ids_b = [rnd.choice(theirs)["id"]]
            if len(theirs) > 1 and rnd.random() < 0.3:
                ids_b = [t["id"] for t in rnd.sample(theirs, 2)]
            # modo pasado solo si hay días pasados (si no, la PC valida con todas las reglas)
            all_dates = [a["date"]] + [t["date"] for t in theirs if t["id"] in ids_b]
            past = min(all_dates) < datetime.date.today().isoformat()
            op = ("POST", "/api/swaps", {"person_a": pid, "person_b": other, "ids_a": [a["id"]], "ids_b": ids_b,
                                         "allow_past": past, "year": 2026, "month": 12})
            if len(suggest_cases) < 25:
                body = {"person_a": pid, "ids_a": [a["id"]], "allow_past": True}
                if rnd.random() < 0.3:
                    body["person_b"] = other
                before_s = c.get("/api/sync").get_json()
                resp_s = c.post("/api/swaps/suggestions", json=body)
                suggest_cases.append({"before": before_s, "body": body, "status": resp_s.status_code,
                                      "result": resp_s.get_json(silent=True)})
        method, path, body = op
        before = c.get("/api/sync").get_json()
        resp = c.open(path, method=method, json=body)
        ok = resp.status_code < 400
        now = c.get("/api/sync").get_json()
        steps.append({"before": before, "method": method, "path": path, "body": body, "ok": ok,
                      "error": None if ok else (resp.get_json(silent=True) or {}).get("error"),
                      "person": pid, "after": sig(pid),
                      "manual": sorted([m["person_id"], m["date"]] for m in now["manual_changes"]),
                      "saldo": sum(b["minutes"] for b in now["balance"] if b["person_id"] == pid),
                      "adjusts": sum(1 for s in now["swaps"] if s["person_a"] == pid and s["person_b"] == pid)})
        # a veces se aprueba en seguida el cambio recién propuesto (el calendario aún no cambió)
        if ok and path == "/api/swaps" and rnd.random() < 0.7:
            newest = [s for s in now["swaps"] if s["status"] == "pendiente" and s["person_a"] != s["person_b"]]
            if newest:
                ap = f"/api/swaps/{max(s['id'] for s in newest)}/approve"
                resp = c.post(ap, json={"exception": False})
                after_now = c.get("/api/sync").get_json()
                steps.append({"before": now, "method": "POST", "path": ap, "body": {"exception": False},
                              "ok": resp.status_code < 400,
                              "error": None if resp.status_code < 400 else (resp.get_json(silent=True) or {}).get("error"),
                              "person": pid, "after": sig(pid),
                              "manual": sorted([m["person_id"], m["date"]] for m in after_now["manual_changes"]),
                              "saldo": sum(b["minutes"] for b in after_now["balance"] if b["person_id"] == pid),
                              "adjusts": sum(1 for s in after_now["swaps"] if s["person_a"] == pid and s["person_b"] == pid)})
        continue
    r = rnd.random()
    if r < 0.45:
        abbr = rnd.choice(work * 3 + ["L", "D", "V", "I", "P", "NT", "A"])
        op = ("POST", "/api/assignments/set", {"person_id": pid, "date": date, "shift_id": shifts[abbr]})
    elif r < 0.50:
        op = ("POST", "/api/assignments/set", {"person_id": pid, "date": date, "shift_id": None})
    elif r < 0.62:
        op = ("POST", "/api/assignments/settask", {"person_id": pid, "date": date, "task": rnd.choice(tasks), "year": 2026, "month": 12})
    elif r < 0.67:
        op = ("POST", "/api/assignments/togglelead", {"person_id": pid, "date": date, "group": rnd.choice(["", "mañana", "noche"])})
    elif r < 0.72:
        toks = [rnd.choice(work + ["L", "D", "-", "A"]) for _ in range(rnd.randint(1, 7))]
        op = ("POST", "/api/assignments/sequence", {"person_id": pid, "start_date": date, "tokens": toks})
    elif r < 0.75:
        toks = [rnd.choice(tasks[:-1]) for _ in range(rnd.randint(1, 4))]
        op = ("POST", "/api/assignments/task_sequence", {"person_id": pid, "start_date": date, "tokens": toks})
    elif r < 0.79:
        op = ("POST", "/api/assignments/fill", {"person_id": pid, "year": 2026, "month": rnd.choice([11, 12])})
    elif r < 0.81:
        op = ("POST", "/api/assignments/clear", {"person_id": pid, "year": 2026, "month": rnd.choice([11, 12])})
    elif r < 0.87:
        op = ("POST", "/api/assignments", {"person_id": pid, "date": date, "shift_id": shifts[rnd.choice(work + ["D"])],
                                           "task": rnd.choice(["", "A", "J"]), "custom_start": rnd.choice([None, "08:00"]), "custom_end": None})
    elif r < 0.93:
        ids = all_ids(pid)
        if not ids:
            continue
        aid = rnd.choice(ids)
        body = {"shift_id": shifts[rnd.choice(work + ["L"])], "task": rnd.choice(["", "f", "B", "K"]), "is_lead": rnd.random() < 0.3}
        if rnd.random() < 0.5:
            body["custom_end"] = "14:00"
        op = ("PUT", f"/api/assignments/{aid}", body)
    elif r < 0.95:
        ids = all_ids(pid)
        if not ids:
            continue
        op = ("DELETE", f"/api/assignments/{rnd.choice(ids)}", None)
    elif r < 0.965:
        op = ("POST", "/api/manual-changes/toggle", {"person_id": pid, "date": date})
    elif r < 0.985:
        # ajuste «Solo yo» (lo hace también el móvil sin conexión): 1 o 2 días seguidos
        d0 = days.index(date)
        n = rnd.choice([1, 1, 2])
        entries = [{"date": days[min(d0 + i, len(days) - 1)], "shift_id": shifts[rnd.choice(["M", "N", "L", "T", "D", "A"])]}
                   for i in range(n)]
        op = ("POST", "/api/swaps", {"person_a": pid, "no_receiver": True, "ids_a": [], "allow_past": True,
                                     "entries": entries, "reason": rnd.choice(["", "cubrió"])})
    elif r < 0.993:
        sws = [s["id"] for s in c.get("/api/sync").get_json()["swaps"] if pid in (s["person_a"], s["person_b"])]
        if not sws:
            continue
        op = ("DELETE", f"/api/swaps/{rnd.choice(sws)}", None)
    else:
        bal = [b for b in c.get("/api/sync").get_json()["balance"] if b["person_id"] == pid and not b["swap_id"]]
        if bal and rnd.random() < 0.4:
            op = ("DELETE", f"/api/balance/{bal[0]['id']}", None)
        else:
            op = ("POST", "/api/balance", {"person_id": pid, "date": date, "minutes": rnd.choice([480, -480, 0, 90]),
                                           "reason": rnd.choice(["pagado", ""])})
    method, path, body = op
    before = c.get("/api/sync").get_json()
    resp = c.open(path, method=method, json=body) if body is not None else c.open(path, method=method)
    ok = resp.status_code < 400
    error = None if ok else (resp.get_json(silent=True) or {}).get("error")
    now = c.get("/api/sync").get_json()
    steps.append({"before": before,
                  "method": method, "path": path, "body": body, "ok": ok, "error": error,
                  "person": pid, "after": sig(pid),
                  "manual": sorted([m["person_id"], m["date"]] for m in now["manual_changes"]),
                  # saldo y ajustes propios de la persona (el móvil los crea/borra sin conexión)
                  "saldo": sum(b["minutes"] for b in now["balance"] if b["person_id"] == pid),
                  "adjusts": sum(1 for s in now["swaps"] if s["person_a"] == pid and s["person_b"] == pid)})

with open(out, "w", encoding="utf-8") as fh:
    # el dia en que se genero: el movil lo usa como «hoy» al repetir los pasos. Si no, la regla de
    # los dias pasados dice una cosa hoy y otra el mes que viene, y el test se cae el solo.
    json.dump({"generated": datetime.date.today().isoformat(), "steps": steps, "suggestions": suggest_cases},
              fh, ensure_ascii=False)
print(f"{len(steps)} pasos, {sum(not s['ok'] for s in steps)} rechazados por la PC -> {out}")
