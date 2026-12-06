"""Descanso automático tras una Noche, sobre una base temporal vacía: python test_descanso.py"""
import os
import tempfile

os.environ["SHIFTER_DB_PATH"] = os.path.join(tempfile.mkdtemp(), "shifter.db")

from app import app  # noqa: E402  (importa después de fijar la ruta de la BD)
from database import get_db  # noqa: E402

c = app.test_client()
SH = {s["abbr"]: s["id"] for s in c.get("/api/state").get_json()["shifts"]}
ABBR = {v: k for k, v in SH.items()}
P = 1


def reset(**days):
    conn = get_db()
    conn.execute("DELETE FROM assignments")
    for key, abbrs in days.items():
        for a in abbrs:
            conn.execute("INSERT INTO assignments (person_id, date, shift_id) VALUES (?, ?, ?)", (P, day(key), SH[a]))
    conn.commit()
    conn.close()


def day(key):  # d30n = 30 de noviembre; d01 = 1 de diciembre
    return f"2026-11-{key[1:3]}" if key.endswith("n") else f"2026-12-{key[1:3]}"


def at(key):
    conn = get_db()
    rows = conn.execute("SELECT shift_id FROM assignments WHERE person_id = ? AND date = ?", (P, day(key))).fetchall()
    conn.close()
    return sorted(ABBR[r["shift_id"]] for r in rows)


def paint(key, abbr):
    return c.post("/api/assignments/set", json={"person_id": P, "date": day(key), "shift_id": SH[abbr]})


def check(key, expected):
    assert at(key) == sorted(expected), (key, at(key), expected)


# pintar: cruza de mes, y convierte Libre
reset(); assert paint("d30n", "N").status_code == 200; check("d01", ["D"])
reset(d02=["L"]); paint("d01", "N"); check("d02", ["D"])
# no pisa trabajo, vacación, incapacidad ni permiso
for other in ("T", "V", "I", "P", "NT"):
    reset(d02=[other]); paint("d01", "N"); check("d02", [other])
# asueto solo: Descanso junto a él (regla de Rellenar mes)
reset(d02=["A"]); paint("d01", "N"); check("d02", ["A", "D"])
# noches seguidas: la segunda sustituye al Descanso
reset(); paint("d01", "N"); paint("d02", "N"); check("d02", ["N"]); check("d03", ["D"])
# otro turno no añade nada; al quitar la Noche se quita también su Descanso
reset(); paint("d01", "M"); check("d02", [])
reset(); paint("d01", "N"); paint("d01", "N"); check("d01", []); check("d02", [])
# si el día siguiente tiene algo más (asueto), el Descanso se queda
reset(d02=["A"]); paint("d01", "N"); check("d02", ["A", "D"]); paint("d01", "N"); check("d02", ["A", "D"])
# el Descanso de la Noche es obligatorio: va aunque haga 5 libres seguidos
reset(d02=[], d03=["L"], d04=["L"], d05=["L"], d06=["L"])
assert paint("d01", "N").status_code == 200
check("d01", ["N"]); check("d02", ["D"])
# un Libre a mano en ese mismo hueco sí se rechaza
reset(d03=["L"], d04=["L"], d05=["L"], d06=["L"])
assert paint("d02", "L").status_code == 400; check("d02", [])
# Noche rechazada: no deja Descanso
reset(d02=["M"]); assert paint("d01", "N").status_code == 400; check("d01", []); check("d02", ["M"])


# por asignación (I/J/K) y sobre un Descanso previo
def task(key, code):
    return c.post("/api/assignments/settask", json={"person_id": P, "date": day(key), "task": code, "year": 2026, "month": 12})


# la asignación dice de qué iba ese día: necesita un turno puesto y no lo inventa
reset(); assert task("d01", "J").status_code == 400; check("d01", [])
reset(); paint("d01", "N"); check("d01", ["N"]); check("d02", ["D"])
task("d01", "J"); check("d01", ["N"])
assert task("d02", "K").status_code == 400, "el Descanso no es turno de trabajo"


# secuencia que acaba en Noche, también a fin de mes; y sin duplicar las intermedias
def seq(start, *tokens):
    r = c.post("/api/assignments/sequence", json={"person_id": P, "start_date": start, "tokens": list(tokens)})
    assert r.status_code == 200, r.get_data(as_text=True)


reset(); seq("2026-12-01", "M", "N"); check("d03", ["D"])
reset(); seq("2026-11-30", "N"); check("d01", ["D"])
reset(); seq("2026-12-01", "N", "M"); check("d02", ["D"]); check("d03", ["M"]); check("d04", [])
reset(); seq("2026-12-01", "N", "D"); check("d02", ["D"]); check("d03", [])


# popover: añadir y editar
def add(key, abbr):
    r = c.post("/api/assignments", json={"person_id": P, "date": day(key), "shift_id": SH[abbr]})
    assert r.status_code == 201
    return r.get_json()["id"]


reset(); add("d01", "N"); check("d02", ["D"])
add("d02", "N"); check("d02", ["N"])
reset(); aid = add("d01", "T")
c.put(f"/api/assignments/{aid}", json={"shift_id": SH["N"]}); check("d02", ["D"])
# editar solo la asignación de una Noche no recrea un Descanso borrado a propósito
conn = get_db(); conn.execute("DELETE FROM assignments WHERE date = '2026-12-02'"); conn.commit(); conn.close()
c.put(f"/api/assignments/{aid}", json={"shift_id": SH["N"], "task": "J"}); check("d02", [])

# Rellenar mes sigue igual (Libre, Descanso tras Noche, y junto a Asueto)
reset(d01=["N"], d05=["N"], d06=["A"])
c.post("/api/assignments/fill", json={"person_id": P, "year": 2026, "month": 12})
check("d02", ["D"]); check("d06", ["A", "D"]); check("d03", ["L"])

# Rellenar mes: la vacación también cubre el asueto (si no, ese día quedaba sin rellenar)
reset(d01=["V"], d03=["A"], d05=["M"])
c.post("/api/assignments/fill", json={"person_id": P, "year": 2026, "month": 12})
check("d01", ["V"]); check("d02", ["V"]); check("d03", ["A", "V"]); check("d04", ["V"])
check("d05", ["M"])  # el trabajo se respeta

print("OK: Descanso automático")
