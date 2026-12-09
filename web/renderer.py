import calendar
import io
import json
import os
import re
from datetime import datetime, timedelta

from PIL import Image, ImageDraw, ImageFont

from database import get_db
from routes import dump_state, month_bounds

BASE_DIR = os.path.dirname(os.path.abspath(__file__))

MONTHS = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto",
          "Septiembre", "Octubre", "Noviembre", "Diciembre"]
DAYS_MON = ["L", "M", "X", "J", "V", "S", "D"]
DAYS_SUN = ["D", "L", "M", "X", "J", "V", "S"]

FREE_GROUPS = {"libre", "asueto", "vacacion", "notrabajado", "promocion", "incapacidad", "descanso"}
WORK_GROUPS = ["mañana", "tarde", "noche"]

FONT_PATHS = [
    os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts", "segoeui.ttf"),
    os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts", "segoeuib.ttf"),
    os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts", "seguisb.ttf"),
    os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts", "segoeuiemoj.ttf") or "",
    os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts", "arial.ttf"),
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
]


def _font(size, bold=False, emoji=False):
    path = None
    for p in FONT_PATHS:
        if emoji and "emoj" in p.lower():
            if os.path.exists(p):
                return ImageFont.truetype(p, size)
            continue
        if not emoji and os.path.exists(p):
            path = p
            break
    if not path:
        return ImageFont.load_default()
    try:
        if bold and not emoji:
            b = path.replace("segoeui.ttf", "segoeuib.ttf")
            if os.path.exists(b):
                return ImageFont.truetype(b, size)
        return ImageFont.truetype(path, size)
    except OSError:
        return ImageFont.load_default()


def hex_to_rgb(color):
    c = str(color or "#888888").replace("#", "")
    if len(c) < 6:
        c += "0" * (6 - len(c))
    return tuple(int(c[i:i + 2], 16) for i in (0, 2, 4))


def contrast_rgb(rgb):
    r, g, b = rgb
    return (26, 26, 26) if (0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.6 else (255, 255, 255)


def display_name(person):
    return (person.get("nick") or "").strip() or person["name"]


def cap_name(person):
    return person["name"]


def to_min(t):
    if not t:
        return None
    try:
        h, m = t.split(":")
        return int(h) * 60 + int(m)
    except (ValueError, AttributeError):
        return None


def dur_of(assign, shifts_by_id):
    s = shifts_by_id.get(assign["shift_id"])
    if not s:
        return 0
    if (s.get("shift_group") or "") == "asueto":
        return 0
    st = assign.get("custom_start") or s.get("start_time")
    en = assign.get("custom_end") or s.get("end_time")
    if not st or not en:
        return 0
    sm, em = to_min(st), to_min(en)
    if em <= sm:
        em += 1440
    return em - sm


def fmt_hours(minutes):
    return f"{round(minutes / 60)}h"


class StateData:
    def __init__(self, year, month):
        conn = get_db()
        try:
            self.settings = {r["key"]: r["value"] for r in conn.execute("SELECT * FROM settings")}
            self.shifts = [dict(r) for r in conn.execute("SELECT * FROM shifts ORDER BY sort_order, id")]
            self.people = [dict(r) for r in conn.execute("SELECT * FROM people ORDER BY is_primary DESC, name")]
            start, end = month_bounds(year, month)
            self.assignments = [dict(r) for r in conn.execute(
                "SELECT * FROM assignments WHERE date >= ? AND date < ? ORDER BY date", (start, end))]
            self.swaps = []
            for row in conn.execute("SELECT * FROM swaps ORDER BY id DESC"):
                sw = dict(row)
                sw["ids_a"] = json.loads(sw["ids_a"] or "[]")
                sw["ids_b"] = json.loads(sw["ids_b"] or "[]")
                from routes import resolve_swap_details
                sw["details"] = resolve_swap_details(conn, row)
                dates = [x["date"] for x in sw["details"]["a"] + sw["details"]["b"]]
                if sw["status"] == "pendiente" or any(start <= d < end for d in dates):
                    self.swaps.append(sw)
        finally:
            conn.close()
        self.shift_by_id = {s["id"]: s for s in self.shifts}
        self.person_by_id = {p["id"]: p for p in self.people}
        self.by_person_date = {}
        for a in self.assignments:
            self.by_person_date.setdefault(a["person_id"], {}).setdefault(a["date"], []).append(a)
        self.effective = {pid: {d: list(v) for d, v in m.items()} for pid, m in self.by_person_date.items()}
        for sw in self.swaps:
            if sw["status"] != "pendiente":
                continue
            for key in ("a", "b"):
                pid = sw[f"person_{key}"]
                leave = set(sw[f"ids_{key}"])
                for det in sw["details"][key]:
                    det_id = det.get("id")
                    if det_id in leave:
                        for d in (self.effective.get(pid) or {}):
                            self.effective[pid][d] = [x for x in self.effective[pid][d] if x["id"] != det_id]
                for det in sw["details"][key]:
                    det_id = det.get("id")
                    if det_id not in leave and det.get("date"):
                        day = self.effective.setdefault(pid, {}).setdefault(det["date"], [])
                        if not any(x["id"] == det_id for x in day):
                            day.append(det)

    def assigns_of(self, pid, date, effective=False):
        m = self.effective if effective else self.by_person_date
        return (m.get(pid) or {}).get(date) or []

    def swap_overlay(self, pid, date):
        ov = {"leaving": [], "proposed": [], "pending": False, "applied": False, "other": None}
        for sw in self.swaps:
            is_a = sw["person_a"] == pid
            is_b = sw["person_b"] == pid
            if not is_a and not is_b:
                continue
            mine = sw["details"]["a"] if is_a else sw["details"]["b"]
            theirs = sw["details"]["b"] if is_a else sw["details"]["a"]
            other = sw["person_b"] if is_a else sw["person_a"]
            if sw["status"] == "pendiente":
                for det in mine:
                    if det.get("date") == date:
                        ov["pending"] = True
                        if det.get("id"):
                            ov["leaving"].append(det)
                for det in theirs:
                    if det.get("date") == date:
                        ov["pending"] = True
                        ov["proposed"].append(det)
                if ov["pending"]:
                    ov["other"] = other
            elif sw["status"] == "aprobado":
                for det in mine:
                    if det.get("date") == date:
                        ov["applied"] = True
                        ov["other"] = other
                for det in theirs:
                    if det.get("date") == date:
                        ov["applied"] = True
                        ov["other"] = other
        return ov


def is_marker(s):
    return (s.get("shift_group") or "") in ("asueto", "incapacidad")


def is_nt(assign, shifts_by_id):
    s = shifts_by_id.get(assign["shift_id"])
    return s and (s.get("shift_group") or "") == "notrabajado"


def free_match_score(st, pid, date, compare_ids):
    if not compare_ids:
        return None
    aps = [a for a in st.assigns_of(pid, date, effective=True) if not is_nt(a, st.shift_by_id)]
    cell = 3
    for oid in compare_ids:
        bps = [a for a in st.assigns_of(oid, date, effective=True) if not is_nt(a, st.shift_by_id)]
        if not aps or not bps:
            cell = min(cell, 1)
            continue
        has_work = lambda lst: any(
            s and not s.get("is_off") and (s.get("shift_group") or "") in WORK_GROUPS
            for s in (st.shift_by_id.get(a["shift_id"]) for a in lst))
        best = 1
        if not has_work(aps) and not has_work(bps):
            a_free = [a for a in aps if (st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") in FREE_GROUPS]
            b_free = [a for a in bps if (st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") in FREE_GROUPS]
            if a_free and b_free:
                ga = {(st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") for a in a_free}
                gb = {(st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") for a in b_free}
                best = 3 if ga & gb else 2
        cell = min(cell, best)
    return cell


def match_intervals(st, pid, date):
    """Horas de la persona ese día, en minutos desde la medianoche: la noche de ayer entra con
    números negativos (empieza en −540 = ayer 15:00 y sale hoy en 420 = 07:00)."""
    out = []
    prev = (datetime.strptime(date, "%Y-%m-%d") - timedelta(days=1)).strftime("%Y-%m-%d")
    for day, back in ((date, False), (prev, True)):
        for a in st.assigns_of(pid, day, effective=True):
            if is_nt(a, st.shift_by_id):
                continue
            sh = st.shift_by_id.get(a["shift_id"])
            if not sh:
                continue
            start = to_min(a.get("custom_start") or sh.get("start_time"))
            end = to_min(a.get("custom_end") or sh.get("end_time"))
            if start is None or end is None:
                continue
            if end <= start:
                end += 1440
            if back:
                if end > 1440:
                    out.append((start - 1440, end - 1440))
            else:
                out.append((start, end))
    return out


def turno_match_score(st, pid, date, compare_ids):
    """Verde: entran a la misma hora. Amarillo: se cruzan, aunque sea solo el relevo (uno sale
    cuando el otro entra, contando la noche que termina esta mañana). Rojo: ni se ven."""
    if not compare_ids:
        return None
    aps = [a for a in st.assigns_of(pid, date, effective=True) if not is_nt(a, st.shift_by_id)]
    mine = match_intervals(st, pid, date)
    cell = 3
    for oid in compare_ids:
        bps = [a for a in st.assigns_of(oid, date, effective=True) if not is_nt(a, st.shift_by_id)]
        if not aps or not bps:
            cell = min(cell, 1)
            continue
        best = 1
        for sa, ea in mine:
            for sb, eb in match_intervals(st, oid, date):
                if sa == sb:
                    best = 3
                elif min(ea, eb) >= max(sa, sb):
                    best = max(best, 2)
        cell = min(cell, best)
    return cell


WEEK_TARGET = 40


AWAY_DAY_GROUPS = ("permiso", "incapacidad", "notrabajado", "promocion")


def day_hours(st, pid, date):
    """Minutos de esa persona ese día. Un permiso, una incapacidad o un «no trabajado» mandan en el
    día: el turno que cubren no se trabaja, así que no suma horas."""
    assigns = st.assigns_of(pid, date)
    if any((st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") in AWAY_DAY_GROUPS for a in assigns):
        return 0
    return sum(dur_of(a, st.shift_by_id) for a in assigns)


def week_hours(st, pid, date):
    d = datetime.strptime(date, "%Y-%m-%d")
    total = 0
    for i in range(7):
        day = (d - timedelta(days=d.weekday()) + timedelta(days=i)).strftime("%Y-%m-%d")
        total += day_hours(st, pid, day)
    return total


def cell_blocks(st, pid, date):
    assigns = sorted(st.assigns_of(pid, date), key=lambda a: st.shift_by_id.get(a["shift_id"], {}).get("sort_order", 0))
    work = [a for a in assigns if not is_marker(st.shift_by_id.get(a["shift_id"], {}))]
    markers = [a for a in assigns if is_marker(st.shift_by_id.get(a["shift_id"], {}))]
    offs = [a for a in work if (st.shift_by_id.get(a["shift_id"], {}) or {}).get("is_off")]
    busy = [a for a in work if not (st.shift_by_id.get(a["shift_id"], {}) or {}).get("is_off")]
    return offs + busy + markers


def shown_task(st, a):
    """La asignacion que se dibuja. El asueto guarda en «task» si es nacional o institucional:
    eso es solo del backend, nunca se muestra."""
    s = st.shift_by_id.get(a["shift_id"], {}) or {}
    if (s.get("shift_group") or "") == "asueto":
        return ""
    return "/".join(t for t in re.split(r"[\s/,+]+", (a.get("task") or "").strip()) if t)


def draw_text(draw, xy, text, font, fill, anchor=None):
    if anchor:
        draw.text(xy, text, font=font, fill=fill, anchor=anchor)
    else:
        draw.text(xy, text, font=font, fill=fill)


def render_month(year, month, active_id, compare_ids=None, match_mode="libres", show_tasks=None):
    st = StateData(year, month)
    compare_ids = [i for i in (compare_ids or []) if i != active_id]
    settings = st.settings
    first_day = settings.get("first_day", "monday")
    highlight_wknd = settings.get("highlight_weekends", "1") != "0"
    show_weeks = settings.get("show_week_of_month", "1") != "0"
    show_hours = settings.get("show_week_hours", "1") != "0"
    show_tasks = (settings.get("export_tasks", "0") == "1") if show_tasks is None else show_tasks

    dark_bg = (20, 22, 26)
    bg2 = (29, 32, 38)
    fg = (232, 234, 237)
    muted = (154, 160, 168)
    weekend_border = hex_to_rgb(settings.get("weekend_border_color", "#f1c40f"))
    letter_color = hex_to_rgb(settings.get("weekend_letter_color", "#e74c3c"))

    if first_day == "monday":
        off = (datetime(year, month, 1).weekday() + 6) % 7
    else:
        off = datetime(year, month, 1).weekday()
    dim = calendar.monthrange(year, month)[1]
    rows = (off + dim + 6) // 7

    cw, ch, hw, margin, weekw, gap = 130, 84, 30, 20, 62, 4
    title_h = 88 if compare_ids else 64
    width = margin * 2 + weekw + gap + 7 * cw + 6 * gap
    height = margin * 2 + title_h + hw + gap + rows * (ch + gap)

    img = Image.new("RGB", (width, height), dark_bg)
    draw = ImageDraw.Draw(img)

    title_f = _font(20, bold=True)
    draw.text((margin, margin), f"{MONTHS[month - 1]} {year}", font=title_f, fill=fg)
    active = st.person_by_id.get(active_id) or (st.people[0] if st.people else None)
    if active:
        draw.text((width / 2, margin + 12), cap_name(active), font=_font(15, bold=True), fill=fg, anchor="ma")
    if compare_ids:
        y = margin + 46
        draw.line([(margin + 40, y), (width - margin - 40, y)], fill=muted, width=1)
        names = ", ".join(cap_name(st.person_by_id[i]) for i in compare_ids if i in st.person_by_id)
        label = f"{'Buscar libres con' if match_mode == 'libres' else 'Buscar turno con'}: {names}"
        draw.text((width / 2, y + 16), label, font=_font(12), fill=muted, anchor="ma")

    day_names = DAYS_MON if first_day == "monday" else DAYS_SUN
    wd_weekend = {5, 6} if first_day == "monday" else {0, 6}
    grid_x = margin + weekw + gap
    header_y = margin + title_h
    for i, name in enumerate(day_names):
        color = letter_color if i in wd_weekend else muted
        draw.text((grid_x + i * (cw + gap) + cw / 2, header_y + hw / 2 + 4), name,
                  font=_font(12), fill=color, anchor="mm")

    today = datetime.now().strftime("%Y-%m-%d")
    cell_y = header_y + hw + gap
    for r in range(rows):
        y0 = cell_y + r * (ch + gap)
        hours = 0
        for col in range(7):
            day = r * 7 - off + col + 1
            if day < 1 or day > dim:
                continue
            hours += day_hours(st, active_id, f"{year:04d}-{month:02d}-{day:02d}")
        if show_weeks:
            draw.text((margin + weekw / 2 - 26, y0 + ch / 2 - 10), f"S{r + 1}", font=_font(12, bold=True), fill=muted, anchor="mm")
        if show_hours:
            draw.text((margin + weekw / 2 - 26, y0 + ch / 2 + 10), fmt_hours(hours), font=_font(13, bold=True), fill=fg, anchor="mm")

        for col in range(7):
            day = r * 7 - off + col + 1
            if day < 1 or day > dim:
                continue
            x0 = grid_x + col * (cw + gap)
            date = f"{year:04d}-{month:02d}-{day:02d}"
            draw.rounded_rectangle([x0, y0, x0 + cw, y0 + ch], radius=10, fill=bg2)
            weekday = datetime(year, month, day).weekday()
            if highlight_wknd and weekday in (5, 6):
                draw.rounded_rectangle([x0, y0, x0 + cw, y0 + ch], radius=10, outline=weekend_border, width=2)
            score = None
            if match_mode == "libres":
                score = free_match_score(st, active_id, date, compare_ids)
            elif match_mode == "turnos":
                score = turno_match_score(st, active_id, date, compare_ids)
            if score is not None:
                border = {3: (46, 204, 113), 2: (241, 196, 15), 1: (231, 76, 60)}[score]
                eff = st.assigns_of(active_id, date, effective=True)
                width_b = 5 if len([a for a in eff if st.shift_by_id.get(a["shift_id"])]) >= 2 else 3
                draw.rounded_rectangle([x0, y0, x0 + cw, y0 + ch], radius=10, outline=border, width=width_b)
            if date == today:
                draw.rounded_rectangle([x0 - 2, y0 - 2, x0 + cw + 2, y0 + ch + 2], radius=10, outline=fg, width=1)

            blocks = cell_blocks(st, active_id, date)
            if blocks:
                n = len(blocks)
                pct = 100.0 / n
                font_px = 15 if n <= 2 else 12
                for i, a in enumerate(blocks):
                    s = st.shift_by_id.get(a["shift_id"], {})
                    color = hex_to_rgb(s.get("color", "#888888"))
                    top = y0 + int(ch * i * pct / 100)
                    hgt = int(ch * pct / 100) + 1
                    draw.rectangle([x0, top, x0 + cw, min(top + hgt, y0 + ch)], fill=color)
                    c = contrast_rgb(color)
                    draw.text((x0 + 6, top + hgt / 2 - 8), s.get("abbr", ""), font=_font(font_px, bold=True), fill=c)
                    tsk = shown_task(st, a)
                    if show_tasks and tsk:
                        draw.text((x0 + 6, top + hgt / 2 + 8), tsk, font=_font(11), fill=c)
            if date == today:
                pass
            draw.text((x0 + 8, y0 + 8), str(day), font=_font(12, bold=True), fill=fg)

    return img


def render_week(year, month, anchor_date, active_id, compare_ids=None, match_mode="libres", show_tasks=None):
    st = StateData(year, month)
    settings = st.settings
    first_day = settings.get("first_day", "monday")
    show_tasks = (settings.get("export_tasks", "0") == "1") if show_tasks is None else show_tasks

    anchor = datetime.strptime(anchor_date, "%Y-%m-%d")
    monday = anchor - timedelta(days=anchor.weekday())
    days = [monday + timedelta(days=i) for i in range(7)]
    dark_bg = (20, 22, 26)
    bg2 = (29, 32, 38)
    fg = (232, 234, 237)
    muted = (154, 160, 168)
    letter_color = hex_to_rgb(settings.get("weekend_letter_color", "#e74c3c"))

    cw, ch, hw, margin, gap = 150, 120, 30, 20, 6
    title_h = 74
    width = margin * 2 + 7 * cw + 6 * gap
    height = margin * 2 + title_h + hw + gap + ch + gap + 40
    img = Image.new("RGB", (width, height), dark_bg)
    draw = ImageDraw.Draw(img)
    active = st.person_by_id.get(active_id) or (st.people[0] if st.people else None)
    draw.text((margin, margin), f"Semana del {days[0].day} de {MONTHS[days[0].month - 1]}", font=_font(20, bold=True), fill=fg)
    if active:
        draw.text((width / 2, margin + 12), cap_name(active), font=_font(15, bold=True), fill=fg, anchor="ma")
    day_names = DAYS_MON if first_day == "monday" else DAYS_SUN
    header_y = margin + title_h
    for i, name in enumerate(day_names):
        color = letter_color if i in (5, 6) else muted
        draw.text((margin + i * (cw + gap) + cw / 2, header_y + hw / 2 + 4), name,
                  font=_font(12), fill=color, anchor="mm")
    today = datetime.now().strftime("%Y-%m-%d")
    y0 = header_y + hw + gap
    for i, d in enumerate(days):
        date = d.strftime("%Y-%m-%d")
        x0 = margin + i * (cw + gap)
        draw.rounded_rectangle([x0, y0, x0 + cw, y0 + ch], radius=10, fill=bg2)
        if date == today:
            draw.rounded_rectangle([x0 - 2, y0 - 2, x0 + cw + 2, y0 + ch + 2], radius=10, outline=fg, width=2)
        score = None
        if match_mode == "libres":
            score = free_match_score(st, active_id, date, compare_ids or [])
        elif match_mode == "turnos":
            score = turno_match_score(st, active_id, date, compare_ids or [])
        if score is not None:
            border = {3: (46, 204, 113), 2: (241, 196, 15), 1: (231, 76, 60)}[score]
            draw.rounded_rectangle([x0, y0, x0 + cw, y0 + ch], radius=10, outline=border, width=3)
        blocks = cell_blocks(st, active_id, date)
        if blocks:
            n = len(blocks)
            pct = 100.0 / n
            font_px = 16 if n <= 2 else 12
            for j, a in enumerate(blocks):
                s = st.shift_by_id.get(a["shift_id"], {})
                color = hex_to_rgb(s.get("color", "#888888"))
                top = y0 + int(ch * j * pct / 100)
                hgt = int(ch * pct / 100) + 1
                draw.rectangle([x0, top, x0 + cw, min(top + hgt, y0 + ch)], fill=color)
                c = contrast_rgb(color)
                draw.text((x0 + 8, top + hgt / 2 - 8), s.get("abbr", ""), font=_font(font_px, bold=True), fill=c)
                tsk = shown_task(st, a)
                if show_tasks and tsk:
                    draw.text((x0 + 8, top + hgt / 2 + 8), tsk, font=_font(12), fill=c)
        draw.text((x0 + 10, y0 + 10), f"{d.day} {MONTHS[d.month - 1][:3]}", font=_font(12, bold=True), fill=fg)
        hours = day_hours(st, active_id, date)
        draw.text((x0 + cw / 2, y0 + ch + 16), fmt_hours(hours), font=_font(13, bold=True), fill=fg, anchor="mm")
    return img


def render_day(year, month, day, active_id=None):
    date = f"{year:04d}-{month:02d}-{day:02d}"
    st = StateData(year, month)
    if active_id not in st.person_by_id:
        active_id = st.people[0]["id"] if st.people else None
    dark_bg = (20, 22, 26)
    bg2 = (29, 32, 38)
    fg = (232, 234, 237)
    muted = (154, 160, 168)
    width = 620
    row_h = 64
    pad = 22
    title_h = 82
    gap = 8

    def time_rank(a):
        s = st.shift_by_id.get(a["shift_id"], {})
        stm = a.get("custom_start") or s.get("start_time")
        return to_min(stm) if stm else 9999

    def sort_rank(a):
        return st.shift_by_id.get(a["shift_id"], {}).get("sort_order", 999)

    rows = []
    for p in st.people:
        assigns = [a for a in st.assigns_of(p["id"], date)
                   if st.shift_by_id.get(a["shift_id"])]
        assigns = [a for a in assigns
                   if (st.shift_by_id.get(a["shift_id"], {}).get("shift_group") or "") not in ("libre", "asueto")]
        if not assigns:
            continue
        assigns.sort(key=lambda a: sort_rank(a))
        rows.append((p, assigns))

    def row_key(item):
        p, assigns = item
        a = assigns[0]
        is_d = (st.shift_by_id.get(a["shift_id"], {}).get("shift_group") or "") == "descanso"
        return (0 if is_d else 1, time_rank(a), sort_rank(a), display_name(p).lower())

    rows.sort(key=row_key)

    height = pad * 2 + title_h + len(rows) * (row_h + gap)
    img = Image.new("RGB", (width, height), dark_bg)
    draw = ImageDraw.Draw(img)
    d = datetime(year, month, day)
    draw.text((pad, pad), f"{day} de {MONTHS[month - 1]} de {year}", font=_font(20, bold=True), fill=fg)
    draw.text((pad, pad + 28), d.strftime("%A").capitalize(), font=_font(13), fill=muted)
    y = pad + title_h
    if not rows:
        draw.text((width / 2, y + 20), "Sin turnos este día", font=_font(15), fill=muted, anchor="mm")
    for p, assigns in rows:
        first = st.shift_by_id.get(assigns[0]["shift_id"], {})
        bar = hex_to_rgb(first.get("color") or p.get("color", "#888888"))
        draw.rounded_rectangle([pad, y, width - pad, y + row_h], radius=12, fill=bg2)
        draw.rounded_rectangle([pad, y, pad + 5, y + row_h], radius=3, fill=bar)
        name = display_name(p) + (" (principal)" if p.get("is_primary") else "")
        draw.text((pad + 16, y + row_h / 2 + 1), name, font=_font(15, bold=True),
                  fill=(77, 163, 255) if active_id and p["id"] == active_id else fg, anchor="lm")
        if active_id and p["id"] == active_id:
            draw.rounded_rectangle([pad, y, width - pad, y + row_h], radius=12, outline=fg, width=1)
        x = width - pad - 8
        for a in reversed(assigns):
            s = st.shift_by_id.get(a["shift_id"], {})
            c = hex_to_rgb(s.get("color", "#888888"))
            cc = contrast_rgb(c)
            task = shown_task(st, a)
            abbr_f = _font(15, bold=True)
            abbr_w = draw.textlength(s.get("abbr", "?"), font=abbr_f)
            chip_w = abbr_w + 20
            task_w = 0
            if task:
                task_f = _font(11)
                task_w = draw.textlength(task, font=task_f) + 10
                chip_w += task_w + 4
            x -= chip_w + 6
            if x < pad + 220:
                break
            draw.rounded_rectangle([x, y + row_h / 2 - 19, x + chip_w, y + row_h / 2 + 19], radius=10, fill=c)
            draw.text((x + 10, y + row_h / 2 + 1), s.get("abbr", "?"), font=abbr_f, fill=cc, anchor="lm")
            if task:
                tx = x + abbr_w + 14
                draw.rounded_rectangle([tx, y + row_h / 2 - 10, tx + task_w, y + row_h / 2 + 10],
                                       radius=6, fill=(0, 0, 0))
                draw.text((tx + task_w / 2, y + row_h / 2 + 1), task, font=_font(11), fill=cc, anchor="mm")
        y += row_h + gap
    return img


def classify_day(st, assigns):
    groups = set()
    has_work = False
    has_off = False
    has_marker = False
    has_incap = False
    has_nt = False
    has_other = False
    for a in assigns:
        s = st.shift_by_id.get(a["shift_id"])
        if not s:
            continue
        g = s.get("shift_group") or ""
        if g == "incapacidad":
            has_incap = True
            continue
        if g == "notrabajado":
            has_nt = True
            continue
        if s.get("is_off"):
            has_off = True
            continue
        if is_marker(s):
            has_marker = True
            continue
        has_work = True
        if g in WORK_GROUPS:
            groups.add(g)
        else:
            has_other = True
    if has_nt:
        return "nt"
    if has_incap:
        return "libre"
    if not has_work:
        return "libre" if (has_off or has_marker) else "vacío"
    if len(groups) == 1 and not has_other:
        return next(iter(groups))
    g = "+".join(sorted(groups))
    if g == "mañana+noche" and not has_other:
        return "24h"
    if g == "mañana+tarde" and not has_other:
        return "completo"
    return "otros"


def month_counts(st, pid, year, month):
    counts = {"mañana": 0, "tarde": 0, "noche": 0, "completo": 0, "24h": 0, "otros": 0, "libre": 0, "vacío": 0}
    worked = 0
    hours = 0
    total = 0
    dim = calendar.monthrange(year, month)[1]
    for d in range(1, dim + 1):
        date = f"{year:04d}-{month:02d}-{d:02d}"
        assigns = st.assigns_of(pid, date)
        if any(is_nt(a, st.shift_by_id) for a in assigns):
            continue
        if any((st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") == "incapacidad" for a in assigns):
            counts["libre"] += 1
            continue
        total += sum(1 for a in assigns if (st.shift_by_id.get(a["shift_id"]) or {}).get("is_off") is False
                     and not is_marker(st.shift_by_id.get(a["shift_id"], {})))
        for a in assigns:
            hours += dur_of(a, st.shift_by_id)
        counts[classify_day(st, assigns)] += 1
        units = 0
        for a in assigns:
            s = st.shift_by_id.get(a["shift_id"])
            if not s or s.get("is_off") or is_marker(s):
                continue
            units += 2 if (s.get("shift_group") or "") == "noche" else 1
        worked += units
    return {**counts, "worked": worked, "hours": hours, "total": total}


def asueto_stats(st, pid):
    hours = 0
    days = 0
    for date, arr in (st.by_person_date.get(pid) or {}).items():
        if any((st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") == "incapacidad" for a in arr):
            continue
        asu = next((a for a in arr if (st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group") == "asueto"), None)
        if not asu:
            continue
        co = next((a for a in arr if (st.shift_by_id.get(a["shift_id"]) or {}).get("shift_group")
                   in ("mañana", "tarde", "noche", "descanso")), None)
        if not co:
            continue
        days += 1
        g = (st.shift_by_id.get(co["shift_id"]) or {}).get("shift_group") or ""
        if g == "noche":
            hours += 9 * 60
        elif g == "descanso":
            hours += 7 * 60
        else:
            hours += dur_of(co, st.shift_by_id)
    return {"hours": hours, "days": days}


def render_stats(year, month, person_id):
    st = StateData(year, month)
    p = st.person_by_id.get(person_id) or (st.people[0] if st.people else None)
    if not p:
        return render_day(year, month, 1, None)
    m = month_counts(st, p["id"], year, month)
    asu = asueto_stats(st, p["id"])
    dim = calendar.monthrange(year, month)[1]

    dark_bg = (20, 22, 26)
    bg2 = (29, 32, 38)
    fg = (232, 234, 237)
    muted = (154, 160, 168)
    accent = (77, 163, 255)

    width = 760
    pad = 22
    title_h = 70
    cards_h = 92
    combos_n = 3
    gap = 10
    height = pad * 2 + title_h + cards_h + gap + combos_n * 44 + 20
    img = Image.new("RGB", (width, height), dark_bg)
    draw = ImageDraw.Draw(img)
    draw.text((pad, pad), f"Estadísticas de {MONTHS[month - 1]} {year}", font=_font(20, bold=True), fill=fg)
    draw.text((pad, pad + 28), display_name(p), font=_font(14, bold=True), fill=accent)

    avg = round((m["hours"] / m["worked"]) / 60) if m["worked"] else 0
    cards = [
        (str(m["worked"]), f"días trabajados / {dim}"),
        (fmt_hours(m["hours"]), "horas del mes"),
        (str(m["total"]), "asignaciones"),
        (f"{avg}h", "media por día trabajado"),
    ]
    cw = (width - pad * 2 - gap * 3) / 4
    y = pad + title_h
    for i, (val, lbl) in enumerate(cards):
        x = pad + i * (cw + gap)
        draw.rounded_rectangle([x, y, x + cw, y + cards_h], radius=12, fill=bg2)
        draw.text((x + cw / 2, y + 34), val, font=_font(22, bold=True), fill=fg, anchor="mm")
        draw.text((x + cw / 2, y + 66), lbl, font=_font(11), fill=muted, anchor="mm")

    combos = [
        ("M", m["mañana"], (246, 169, 43)),
        ("T", m["tarde"], (232, 117, 58)),
        ("N", m["noche"], (123, 108, 240)),
        ("M/T", m["completo"], (52, 211, 153)),
        ("24h", m["24h"], (45, 212, 191)),
        ("Libre", m["libre"], (154, 160, 166)),
        ("Otros", m["otros"], (138, 138, 138)),
        (f"Asueto {asu['days']}d · {fmt_hours(asu['hours'])}", None, (45, 212, 191)),
    ]
    x = pad
    y = pad + title_h + cards_h + gap + 10
    row = 0
    for label, count, color in combos:
        text = label if count is None else f"{label} {count}"
        w = 14 + draw.textlength(text, font=_font(12, bold=True)) + 14
        if x + w > width - pad and x > pad:
            x = pad
            y += 44
            row += 1
        draw.rounded_rectangle([x, y, x + w, y + 30], radius=15, outline=color, width=2)
        draw.text((x + 14, y + 15), text, font=_font(12, bold=True), fill=color, anchor="lm")
        x += w + 8
    return img


def to_png_bytes(img):
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def to_jpeg_bytes(img, quality=85):
    buf = io.BytesIO()
    img.convert("RGB").save(buf, format="JPEG", quality=quality)
    return buf.getvalue()
