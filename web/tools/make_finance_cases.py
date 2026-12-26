"""Casos de Finanzas para comparar la web con la app: python tools/make_finance_cases.py

Arma un equipo de prueba (sin datos reales) que reproduce las boletas de SALARIO.md, calcula varios pagos
con finance.py y los guarda en android/app/src/test/resources/finance.json para FinanceTest.kt.
"""
import json
import os
import sys
from datetime import date, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

import finance  # noqa: E402
import plan_crypto  # noqa: E402

SHIFTS = [
    {"id": 1, "abbr": "M", "shift_group": "mañana", "is_off": 0, "start_time": "07:00", "end_time": "15:00"},
    {"id": 2, "abbr": "T", "shift_group": "tarde", "is_off": 0, "start_time": "15:00", "end_time": "23:00"},
    {"id": 3, "abbr": "N", "shift_group": "noche", "is_off": 0, "start_time": "15:00", "end_time": "07:00"},
    {"id": 4, "abbr": "L", "shift_group": "libre", "is_off": 1, "start_time": None, "end_time": None},
    {"id": 5, "abbr": "D", "shift_group": "descanso", "is_off": 1, "start_time": None, "end_time": None},
    {"id": 6, "abbr": "A", "shift_group": "asueto", "is_off": 1, "start_time": None, "end_time": None},
    {"id": 7, "abbr": "I", "shift_group": "incapacidad", "is_off": 0, "start_time": None, "end_time": None},
    {"id": 9, "abbr": "NT", "shift_group": "notrabajado", "is_off": 1, "start_time": None, "end_time": None},
]
ABBR = {s["abbr"]: s["id"] for s in SHIFTS}


def month(y, m, pattern):
    """pattern: letras por día separadas por espacios; «-» = sin nada; «A+M» = varias el mismo día."""
    out = []
    for i, cell in enumerate(pattern.split()):
        if cell == "-":
            continue
        for ab in cell.split("+"):
            out.append((date(y, m, i + 1).isoformat(), ABBR[ab]))
    return out


def team():
    """Persona 1 (interino de SALARIO.md), persona 2 (con aumento y turno con horario propio), 3 (fuera de contrato)."""
    rows = []
    # 1 — mayo 2026 a enero 2027
    p1 = []
    p1 += month(2026, 5, " ".join(["M", "L"] * 15 + ["M"]))
    p1 += month(2026, 6, " ".join(["L", "M"] * 15))
    p1 += month(2026, 7, "N D L M T L N D L M N D L M T L N D L M N D L M L L M L L M L")
    # agosto: 4 noches, 15 h de asueto (mañana del 3 = 8 h, noche del 4 que entra al 5 = 7 h)
    p1 += month(2026, 8, "D L A+M N A+D A N D M L M L L M L N D M M L M L L M M L M L N D L")
    # septiembre: 4 noches y 2 tardes (46.18)
    p1 += month(2026, 9, "N D L M T L N D L M N D L M T L N D L M M L M M L M L M L L")
    p1 += month(2026, 10, " ".join(["M", "L"] * 15 + ["M"]))
    # noviembre: 14 días trabajados, uno «No trabajado»
    p1 += month(2026, 11, "L A M T L T L L N D L N D L N D L M T L M M M L M M N D L NT")
    # diciembre: noche del 11 en asueto (9 h) y noche del 23 que entra al asueto del 24 (7 h)
    p1 += month(2026, 12, "D M M M N D M L L M A+N D L M L M M M L L N D N A+D A M M L L M L")
    # enero 2027: contrato hasta el 20
    p1 += month(2027, 1, " ".join(["M", "L"] * 10) + " " + " ".join(["-"] * 11))
    rows += [(1, d, s) for d, s in p1]
    # 2 — noviembre y diciembre completos, con una incapacidad
    p2 = month(2026, 11, " ".join(["M", "N", "D", "L", "T", "I"] * 5))
    p2 += month(2026, 12, " ".join(["T", "L", "M"] * 10 + ["N"]))
    rows += [(2, d, s) for d, s in p2]
    # 3 — solo los asuetos del equipo (fuera de contrato)
    rows += [(3, d, 6) for d in ("2026-11-02", "2026-12-24", "2026-12-25")]
    asg = []
    for i, (pid, d, sid) in enumerate(rows):
        asg.append({"id": i + 1, "person_id": pid, "date": d, "shift_id": sid, "custom_start": None, "custom_end": None})
    # turno con horario propio en asueto: tarde de 13:00 a 21:00 el 24 de diciembre
    asg.append({"id": len(asg) + 1, "person_id": 2, "date": "2026-12-24", "shift_id": 2,
                "custom_start": "13:00", "custom_end": "21:00"})
    return asg


SETTINGS = {
    "pay_day": "22",
    "pay_day_2026-11": "20",
    # la 2 trabaja la noche del 31 de diciembre: le toca el bono del 8 de enero, con su propio 60 %
    # la base con la que se cuadró la boleta de diciembre: va en el caso, no en los valores de serie
    "finance": json.dumps({"base": 527.72, "people": {"2": {"base": 600, "bono": 60, "raises": [{"from": "2026-12", "amount": 25.5}]}}}),
}
CASES = [(1, 2026, 6), (1, 2026, 9), (1, 2026, 10), (1, 2026, 11), (1, 2026, 12), (1, 2027, 1), (1, 2027, 2),
         (1, 2027, 3), (1, 2027, 6), (2, 2026, 12), (2, 2027, 1), (2, 2027, 3), (3, 2026, 12)]


def build():
    asg = team()
    return {
        "settings": SETTINGS,
        "shifts": SHIFTS,
        "assignments": asg,
        "cases": [finance.compute(SETTINGS, SHIFTS, asg, pid, y, m) | {"person_id": pid} for pid, y, m in CASES],
    }


if __name__ == "__main__":
    out = os.path.join(HERE, "..", "..", "android", "app", "src", "test", "resources", "finance.json")
    data = build()
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
    # plan .shifter cifrado por la web, para comprobar que la app lo abre (FinanceTest.readsPlanEncryptedByTheWeb)
    plan = {
        "format": "shifter-plan", "version": 1, "exported_at": "2026-12-01 10:00", "person_id": 1,
        "settings": {"pay_day": "22", "finance_enabled": "1",
                     "finance": json.dumps({"base": 527.72, "people": {"1": {"raises": [{"from": "2026-12", "amount": 10}]}}})},
        "shifts": [s | {"name": s["abbr"], "color": "#888888", "sort_order": s["id"]} for s in SHIFTS],
        "people": [{"id": 1, "name": "Prueba", "color": "#4da3ff", "is_primary": 1}],
        "assignments": [a | {"task": "", "is_lead": 0} for a in data["assignments"] if a["person_id"] == 1],
        "swaps": [], "manual_changes": [], "balance": [],
    }
    with open(os.path.join(os.path.dirname(out), "plan_web.shifter"), "w", encoding="utf-8") as f:
        f.write(plan_crypto.encrypt(json.dumps(plan, ensure_ascii=False)))
    print(f"{len(data['cases'])} casos → {os.path.normpath(out)}")
    for c in data["cases"]:
        print(f"  persona {c['person_id']} · {c['label']:16} {c['net']:>8.2f}")
