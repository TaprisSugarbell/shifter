"""Genera el caso de prueba que compara las reglas de la PC con las del móvil (Engine.kt).

python tools/make_parity.py ../shifter-android/app/src/test/resources/parity.json

Usa una base temporal con datos inventados: lanza cambios aleatorios contra la API real y guarda,
tras cada uno, si la PC lo aceptó y cómo quedaron los días de esa persona.
"""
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


steps = []
for _ in range(400):
    pid = rnd.choice(people)
    date = rnd.choice(days)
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
    elif r < 0.96:
        ids = all_ids(pid)
        if not ids:
            continue
        op = ("DELETE", f"/api/assignments/{rnd.choice(ids)}", None)
    else:
        op = ("POST", "/api/manual-changes/toggle", {"person_id": pid, "date": date})
    method, path, body = op
    before = c.get("/api/sync").get_json()
    resp = c.open(path, method=method, json=body) if body is not None else c.open(path, method=method)
    ok = resp.status_code < 400
    error = None if ok else (resp.get_json(silent=True) or {}).get("error")
    steps.append({"before": before,
                  "method": method, "path": path, "body": body, "ok": ok, "error": error,
                  "person": pid, "after": sig(pid),
                  "manual": sorted([m["person_id"], m["date"]] for m in c.get("/api/sync").get_json()["manual_changes"])})

with open(out, "w", encoding="utf-8") as fh:
    json.dump({"steps": steps}, fh, ensure_ascii=False)
print(f"{len(steps)} pasos, {sum(not s['ok'] for s in steps)} rechazados por la PC -> {out}")
