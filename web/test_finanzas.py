"""Finanzas (salario aproximado) sobre datos de prueba y una COPIA de data/shifter.db: python test_finanzas.py"""
import json
import os
import shutil
import sqlite3
import tempfile
from datetime import date

BASE = os.path.dirname(os.path.abspath(__file__))
tmp = os.path.join(tempfile.mkdtemp(), "shifter.db")
src = os.path.join(BASE, "data", "shifter.db")
if os.path.exists(src):
    shutil.copyfile(src, tmp)
os.environ["SHIFTER_DB_PATH"] = tmp

import finance  # noqa: E402
from tools.make_finance_cases import build  # noqa: E402

# la base de la boleta con la que se cuadraron las reglas: los valores de serie ya no la traen
SUELDO = 527.72

data = build()
case = {(c["person_id"], c["year"], c["month"]): c for c in data["cases"]}


def amount(c, prefix):
    return next((l["amount"] for l in c["lines"] if l["label"].startswith(prefix)), None)


# pago de diciembre 2026 de SALARIO.md: 554.24 al centavo
dic = case[(1, 2026, 12)]
assert dic["net"] == 554.24, dic
assert amount(dic, "Sueldo") == SUELDO and amount(dic, "Nocturnidad de septiembre") == 46.18
assert amount(dic, "AFP") == -41.61 and amount(dic, "ISSS") == -17.22 and amount(dic, "Fondo") == -6.33
assert amount(dic, "Alimentación de noviembre") == 17.50 and amount(dic, "Transporte de noviembre") == 28.00
assert any("aguinaldo" in n for n in dic["notes"])
# boleta de noviembre: agosto con 4 noches (40.43) y 15 h de asueto (63.84); un NT descuenta un día del sueldo
nov = case[(1, 2026, 11)]
assert amount(nov, "Nocturnidad de agosto") == 40.43 and amount(nov, "Asueto de agosto") == 63.84, nov["lines"]
assert amount(nov, "Sueldo") == 510.13 and "29 de 30" in nov["lines"][0]["detail"]
assert nov["pay_date"] == "2026-11-20", "excepción del día de pago"
# diciembre planificado: noche del 11 (9 h) + noche del 23 que entra al 24 (7 h) = 16 h → 68.09 en marzo
mar = case[(1, 2027, 3)]
assert amount(mar, "Asueto de diciembre") == 68.09 and amount(mar, "Nocturnidad de diciembre") == 40.43, mar["lines"]
assert amount(mar, "Sueldo") == 0 and mar["net"] == 97.39, "sin contrato: solo los extras (como SALARIO.md)"
# enero con contrato hasta el 20: parte proporcional
ene = case[(1, 2027, 1)]
assert amount(ene, "Sueldo") == finance.r2(SUELDO / 31 * 20)
# quincena 25: 50 % de la base; sin fecha de entrada se da por hecho que lleva más de un año
assert amount(ene, "Quincena 25") == finance.r2(SUELDO * 0.5), ene["lines"]
# marcada como interina sí se cuenta desde su primer día pintado (2026-05-01 son 269 días al 25 de enero)
cfg_i = finance.config({"finance": json.dumps({"base": SUELDO, "people": {"1": {"interino": True}}})})
q_i = finance.quincena25(cfg_i, 1, 2027, "2026-05-01")
assert q_i["amount"] == finance.r2(finance.r2(SUELDO * 0.5) * 269 / 365), q_i
assert finance.aguinaldo(cfg_i, 1, 2026, "2026-05-01")["detail"].count("proporcional"), "interina: aguinaldo proporcional"
assert "15 días" in finance.aguinaldo(finance.config({}), 1, 2026, "2026-05-01")["detail"], "sin fecha: un año o más"
assert any("Quincena 25" in n for n in ene["notes"])
assert amount(case[(1, 2027, 6)], "Quincena 25") is None, "solo en enero"
# bono al empleado: lo cobra quien estuvo en diciembre y no tenga «No trabajado» el 31.
# La 2 tiene su propio 60 % (base 625.50) y la 1 el 50 % general aunque librara el 31.
b2 = case[(2, 2027, 1)]
assert amount(b2, "Bono al empleado") == finance.r2(625.50 * 0.6), b2["lines"]
assert any("8 de enero" in n for n in b2["notes"])
assert amount(ene, "Bono al empleado") == finance.r2(SUELDO * 0.5), "libre el 31 también lo cobra"
assert amount(case[(2, 2027, 3)], "Bono al empleado") is None, "solo en enero"
# con «No trabajado» el 31 no hay bono
dic = [a for a in data["assignments"] if a["person_id"] == 1 and a["date"] != "2026-12-31"]
nt = dic + [{"id": 99999, "person_id": 1, "date": "2026-12-31", "shift_id": 9, "custom_start": None, "custom_end": None}]
sin_bono = finance.compute(data["settings"], data["shifts"], nt, 1, 2027, 1)
assert amount(sin_bono, "Bono al empleado") is None, "con NT el 31 no hay bono"
# un diciembre con solo asuetos pintados tampoco da bono: el asueto lo lleva todo el equipo
solo_a = [a for a in data["assignments"] if a["person_id"] == 1 and not a["date"].startswith("2026-12")]
solo_a += [{"id": 99900 + d, "person_id": 1, "date": f"2026-12-{d:02d}", "shift_id": 6,
            "custom_start": None, "custom_end": None} for d in (24, 25, 31)]
assert amount(finance.compute(data["settings"], data["shifts"], solo_a, 1, 2027, 1), "Bono al empleado") is None, \
    "solo asuetos en diciembre = sin bono"
cfg_b = finance.config({"finance": json.dumps({"bono31": 0})})
assert finance.bono_pct(cfg_b, 2) == 0, "0 % general = sin bono"
# quien no trabajó enero no la cobra, y tampoco quien gana más del tope
assert amount(case[(2, 2027, 1)], "Quincena 25") is None, "sin días en enero"
cfg_q = finance.config({"finance": json.dumps({"base": SUELDO, "q25_tope": 500})})
assert finance.quincena25(cfg_q, 1, 2027, "2020-01-01") is None, "la base de la boleta pasa de un tope de 500"
cfg_q = finance.config({"finance": json.dumps({"base": SUELDO, "q25_tope": 1500})})
q = finance.quincena25(cfg_q, 1, 2027, "2020-01-01")
assert q["amount"] == finance.r2(SUELDO / 2) and "un año o más" in q["detail"], q
# prima de junio: días de contrato de junio a mayo × 70 %
assert amount(case[(1, 2027, 6)], "Prima") == finance.r2(SUELDO * 233 / 365 * 0.7), case[(1, 2027, 6)]["lines"]
# base propia + aumento desde diciembre; en asueto: mañana del 24, tarde con horario propio 13–21 del 24 y tarde del 25
p2 = case[(2, 2026, 12)]
assert p2["base"] == 625.50 and amount(p2, "Sueldo") == 625.50
assert amount(case[(2, 2027, 3)], "Asueto de diciembre") == finance.r2(625.5 / 31 / 8 * 2 * 24), "M del 24 + tarde 13–21 del 24 + T del 25"
assert case[(2, 2027, 1)]["base"] == 625.50
# solo asuetos del equipo = fuera de contrato
assert case[(3, 2026, 12)]["net"] == 0 and amount(case[(3, 2026, 12)], "Sueldo") == 0

# la app guarda lo mismo que genera make_finance_cases.py
saved = os.path.join(BASE, "..", "android", "app", "src", "test", "resources", "finance.json")
with open(saved, encoding="utf-8") as f:
    assert json.load(f)["cases"] == data["cases"], "finance.json desactualizado: python tools/make_finance_cases.py"

# tarifas: lo que no es número se ignora
cfg = finance.config({"finance": '{"afp": "x", "alim": 2, "retraso": 50, "people": []}'})
assert cfg["afp"] == 7.25 and cfg["alim"] == 2 and cfg["retraso"] == 12 and cfg["people"] == {}
assert finance.config({"finance": "no es json"})["base"] == 408.80  # sin ajuste guardado se usa el mínimo del país
assert finance.r2(41.60775) == 41.61 and finance.r2(0.125) == 0.13
assert finance.next_pay_month({"pay_day": "22"}, date(2026, 12, 23)) == (2027, 1)
assert finance.next_pay_month({"pay_day": "22"}, date(2026, 12, 22)) == (2026, 12)
assert finance.pay_date({"pay_day": "22"}, 2026, 11) == date(2026, 11, 20), "domingo 22 → viernes 20"

# API sobre la copia
from app import app  # noqa: E402

c = app.test_client()
db = sqlite3.connect(tmp)
pid = db.execute("SELECT id FROM people ORDER BY id LIMIT 1").fetchone()[0]
r = c.get(f"/api/finance/salary?person_id={pid}&pay=2026-12")
assert r.status_code == 200, r.get_data(as_text=True)
body = r.get_json()
assert body["year"] == 2026 and body["month"] == 12 and body["lines"] and isinstance(body["net"], float)
assert c.get(f"/api/finance/salary?person_id={pid}").status_code == 200, "sin mes: el próximo pago"
assert c.get("/api/finance/salary?person_id=999999").status_code == 404
assert c.get(f"/api/finance/salary?person_id={pid}&pay=2026-13").status_code == 400
st = c.post("/api/settings", json={"finance_enabled": "1", "finance": json.dumps({"people": {str(pid): {"raises": [
    {"from": "2026-12", "amount": 100}]}}})}).get_json()["settings"]
assert st["finance_enabled"] == "1"
assert c.get(f"/api/finance/salary?person_id={pid}&pay=2026-12").get_json()["base"] == finance.r2(body["base"] + 100)
print(f"OK: Finanzas · {len(data['cases'])} pagos de prueba (diciembre 2026 = 554.24) y la API sobre la copia")
