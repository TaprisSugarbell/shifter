const $ = (sel) => document.querySelector(sel);

const MONTHS = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
const DAYS_MON = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"];
const DAYS_SUN = ["Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb"];
const WEEK_SHORT = ["dom", "lun", "mar", "mié", "jue", "vie", "sáb"];
const WORK_GROUPS = ["mañana", "tarde", "noche"];
// separación máxima entre los días de un mismo cambio (igual que SWAP_SPAN_DAYS del servidor)
const SWAP_SPAN_DAYS = 15;
// paleta para alguien nuevo (la misma que la app): se le da uno que no tenga nadie
const PERSON_PALETTE = [
  "#4da3ff", "#f472b6", "#34d399", "#fbbf24", "#a78bfa", "#f87171", "#2dd4bf", "#fb923c",
  "#a0649c", "#7b6cf0", "#e8753a", "#f6a92b", "#10b981", "#64748b", "#94a3b8", "#1e3a8a",
];
const PERSON_COLORS = ["#4da3ff", "#f472b6", "#34d399", "#fbbf24", "#a78bfa", "#f87171", "#2dd4bf", "#fb923c", "#eab308", "#22d3ee"];
const TASKS = [
  { code: "A", group: "mañana" }, { code: "B", group: "mañana" }, { code: "E", group: "mañana" },
  { code: "F", group: "mañana" }, { code: "G", group: "mañana" }, { code: "H", group: "mañana" },
  { code: "MT", group: "mañana" }, { code: "PR", group: "mañana" }, { code: "FG", group: "mañana" },
  { code: "CE", group: "mañana" }, { code: "HD", group: "mañana" }, { code: "CD", group: "mañana" },
  { code: "CAP", group: "mañana" }, // capacitación: no obligatoria, la pueden tener varias personas
  { code: "REL", group: "tarde" },
  { code: "I", group: "noche" }, { code: "J", group: "noche" }, { code: "K", group: "noche" },
];
const TASK_GROUPS_UI = [
  { label: "Día", group: "mañana", codes: ["A", "B", "CD", "E", "F", "H"] },
  { label: "Extra", group: "mañana", codes: ["PR", "MT", "CAP"] },
  { label: "Tarde", group: "tarde", codes: ["REL"] },
  { label: "Noche", group: "noche", codes: ["J", "K", "I"] },
];
// Variantes que aparecen al tocar su asignación, en vez de ir todas juntas al final de la barra:
// así CD y CE (o H y HD) quedan juntas y no hay dos C seguidas hasta el fondo.
const TASK_EXPAND = { CD: ["CE"], H: ["HD"], F: ["G", "FG"] };
/** Todas las asignaciones, las desplegables incluidas (para buscar por teclado y validar). */
function allTaskCodes() {
  return TASK_GROUPS_UI.flatMap((g) => g.codes).flatMap((c) => [c, ...(TASK_EXPAND[c] || [])]);
}
// Las pueden tener varias personas el mismo día; el resto pide confirmación si ya las tiene alguien.
const REPEATABLE_TASKS = new Set(["PR", "MT", "H", "E", "CAP", "REL"]);

/** ¿Quién más tiene ya la asignación code ese día? (nombres) */
function taskHolders(date, code, exceptPid) {
  const c = code.toUpperCase();
  const names = [];
  for (const a of state.assignments) {
    if (a.date !== date || a.person_id === exceptPid) continue;
    const codes = taskParts(a.task)
      .flatMap((x) => (x === "FG" ? ["F", "G"] : [x]));
    if (codes.includes(c) || (c === "FG" && (codes.includes("F") || codes.includes("G")))) {
      const p = personById(a.person_id);
      if (p) names.push(displayName(p));
    }
  }
  return names;
}

function savedSection() {
  try {
    const v = localStorage.getItem("shifter_section");
    if (v === "swaps") return "swaps";
    if (v === "finance") return "finance";
    if (v === "stats_me" || v === "stats_all") return "stats";
    return "calendar";
  } catch (e) { return "calendar"; }
}

function savedStatsAll() {
  try { return localStorage.getItem("shifter_section") === "stats_all"; } catch (e) { return false; }
}

function savedStatsInterval() {
  try {
    const v = JSON.parse(localStorage.getItem("shifter_stats_interval") || "null");
    if (Array.isArray(v) && v.length === 2 && v[0] && v[1]) return v;
  } catch (e) {}
  return null;
}

function savedActivePerson() {
  try { const v = localStorage.getItem("shifter_activePerson"); return v ? Number(v) : null; } catch (e) { return null; }
}

function savedView() {
  try {
    const v = localStorage.getItem("shifter_view");
    if (v) {
      const parts = v.split("-").map(Number);
      if (parts.length === 2 && parts[0] && parts[1] >= 1 && parts[1] <= 12) {
        return { year: parts[0], month: parts[1] };
      }
    }
  } catch (e) {}
  const n = new Date();
  return { year: n.getFullYear(), month: n.getMonth() + 1 };
}

const state = {
  settings: {},
  shifts: [],
  people: [],
  assignments: [],
  swaps: [],
  balance: [],
  stats: null,
  view: savedView(),
  activePersonId: savedActivePerson(),
  paintShiftId: null,
  swap: null,
  selectedSearch: new Set(),
  openDay: null,
  seqStart: null,
  taskSeqStart: null,
  section: savedSection(),
  sideOpen: { people: true, shifts: true },
  pickerYear: null,
  statsAll: savedStatsAll(),
  matchMode: "turnos",
  taskSort: { key: "count", dir: -1 },
  topSort: { key: "total", dir: -1 },
  panelSort: { key: "total", dir: -1 },
  panelTaskKey: null,
  comboPanelSort: { key: "total", dir: -1 },
  comboPanelKey: null,
  comboPanelScope: "me",
  turnoSort: { key: "mañana", dir: -1 },
  comboSort: { key: "name", dir: 1 },
  peopleSort: { key: "name", dir: 1 },
  statsLimit: 10,
  peopleQuery: "",
  searchOpen: false,
  payHighlight: false,
  meetHighlight: false,
  statsInterval: savedStatsInterval(),
  payPersist: false,
  meetPersist: false,
  recentBadges: [],
  suggestions: [],
  quickMode: "shifts",
  paintTask: null,
  leadMode: false,
  qbCollapsed: window.matchMedia("(max-width: 860px)").matches, // en móvil la barra tapa el calendario: empieza plegada
  trayLog: [],
  trayUnread: 0,
  trayOpen: false,
  manualChangeMode: false,
  manualChanges: [],
  dragPerson: null,
  taskQuery: "",
  swapPending: false,
  pastMode: false,
  searchPeople: new Set(),
  pendingMode: null,
  clearDayMode: false,
  modalStack: [],
  adjAssigns: {},
  adjTags: {},
  adjRequest: {},
  adjLoading: new Set(),
};

let confirmResolver = null;

function pad(n) { return String(n).padStart(2, "0"); }
function fmtDate(y, m, d) { return `${y}-${pad(m)}-${pad(d)}`; }
function todayStr() { const n = new Date(); return fmtDate(n.getFullYear(), n.getMonth() + 1, n.getDate()); }
function esc(s) { return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function escAttr(s) { return esc(s).replace(/`/g, "&#96;"); }
/** Texto como argumento JS dentro de onclick="…": literal JSON y escapado para el atributo (el navegador decodifica &#39; antes de ejecutar). */
function jsArg(s) { return escAttr(JSON.stringify(String(s ?? ""))); }
function toMin(t) { if (!t) return null; const [h, m] = t.split(":").map(Number); return h * 60 + m; }
function fmtHours(min) { return `${Math.round(min / 60)}h`; }
function contrastColor(hex) {
  const c = String(hex || "#888888").replace("#", "");
  if (c.length < 6) return "#1a1a1a";
  const r = parseInt(c.substring(0, 2), 16), g = parseInt(c.substring(2, 4), 16), b = parseInt(c.substring(4, 6), 16);
  return (0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.6 ? "#1a1a1a" : "#ffffff";
}

function shiftById(id) { return state.shifts.find((s) => s.id === id); }
function personById(id) { return state.people.find((p) => p.id === id); }
function primaryPerson() { return state.people.find((p) => p.is_primary) || state.people[0] || null; }
function displayName(p) { return (p.nick || "").trim() || p.name; }
function labelOf(p) { return `${displayName(p)}${p.emoji ? ` ${p.emoji}` : ""}${p.is_primary ? " (principal)" : ""}`.trim(); }

function intervalOf(a) {
  const s = shiftById(a.shift_id);
  if (!s) return null;
  if ((s.shift_group || "") === "asueto") return null;
  const st = a.custom_start || s.start_time;
  const en = a.custom_end || s.end_time;
  if (!st || !en) return null;
  let sm = toMin(st), em = toMin(en);
  if (em <= sm) em += 1440;
  return [sm, em];
}
function durOf(a) { const iv = intervalOf(a); return iv ? iv[1] - iv[0] : 0; }
// Horas de un día: un permiso, una incapacidad o un «no trabajado» mandan en el día y el turno que
// cubren no se trabaja, así que ese día no suma horas.
function dayMinutes(assigns) {
  const list = assigns || [];
  if (list.some(isPermisoAssignment) || list.some(isIncapAssignment) || list.some(isNtAssignment)) return 0;
  return list.reduce((t, a) => t + durOf(a), 0);
}
function hoursText(a) {
  const s = shiftById(a.shift_id);
  const st = a.custom_start || (s ? s.start_time : null);
  const en = a.custom_end || (s ? s.end_time : null);
  return st && en ? `${st}–${en}` : "sin horario";
}

function firstWeekdayOffset() {
  const d = new Date(state.view.year, state.view.month - 1, 1);
  const wd = d.getDay();
  return state.settings.first_day === "monday" ? (wd + 6) % 7 : wd;
}
function daysInMonth() { return new Date(state.view.year, state.view.month, 0).getDate(); }
function weekOfMonth(dayNum, offset) { return Math.floor((dayNum + offset - 1) / 7) + 1; }
function isWeekend(dayNum) { const d = new Date(state.view.year, state.view.month - 1, dayNum); const wd = d.getDay(); return wd === 0 || wd === 6; }
function dayNames() { return state.settings.first_day === "monday" ? DAYS_MON : DAYS_SUN; }

function payDayForMonth(y, m) {
  const ym = `${y}-${pad(m)}`;
  const ov = state.settings[`pay_day_${ym}`];
  const pd = Number((ov && ov !== "") ? ov : (state.settings.pay_day || 22));
  if (!pd || pd < 1 || pd > 31) return null;
  const dim = new Date(y, m, 0).getDate();
  const orig = Math.min(pd, dim);
  const date = new Date(y, m - 1, orig);
  if (date.getDay() === 0) date.setDate(orig - 2);
  return fmtDate(date.getFullYear(), date.getMonth() + 1, date.getDate());
}

function payInfo() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  const ov = state.settings[`pay_day_${ym}`];
  const pd = Number((ov && ov !== "") ? ov : (state.settings.pay_day || 22));
  if (!pd || pd < 1 || pd > 31) return null;
  const dim = daysInMonth();
  const orig = Math.min(pd, dim);
  const eff = payDayForMonth(state.view.year, state.view.month);
  const shifted = eff !== fmtDate(state.view.year, state.view.month, orig);
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, orig: pd, shifted, custom: !!(ov && ov !== ""), label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
}

function payTarget() {
  const pay = payInfo();
  if (!pay) return null;
  const t = todayStr();
  if (pay.eff >= t) return { eff: pay.eff, rolled: false, label: pay.label };
  const ny = state.view.month === 12 ? state.view.year + 1 : state.view.year;
  const nm = state.view.month === 12 ? 1 : state.view.month + 1;
  const eff = payDayForMonth(ny, nm);
  if (!eff) return { eff: pay.eff, rolled: false, label: pay.label };
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, rolled: true, label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
}

function meetingDayForMonth(y, m) {
  const ym = `${y}-${pad(m)}`;
  const ov = state.settings[`meeting_day_${ym}`];
  const md = Number((ov && ov !== "") ? ov : (state.settings.meeting_day || 0));
  let date;
  if (md >= 1 && md <= 31) {
    date = new Date(y, m - 1, Math.min(md, new Date(y, m, 0).getDate()));
  } else {
    const dim = new Date(y, m, 0).getDate();
    date = new Date(y, m - 1, dim);
    while (date.getDay() !== 5) date.setDate(date.getDate() - 1);
  }
  return fmtDate(date.getFullYear(), date.getMonth() + 1, date.getDate());
}

function meetingInfo() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  const ov = state.settings[`meeting_day_${ym}`];
  const md = Number((ov && ov !== "") ? ov : (state.settings.meeting_day || 0));
  const auto = !(md >= 1 && md <= 31);
  const eff = meetingDayForMonth(state.view.year, state.view.month);
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, auto, custom: !!(ov && ov !== ""), label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
}

function meetTarget() {
  const meet = meetingInfo();
  const t = todayStr();
  if (meet.eff >= t) return { eff: meet.eff, rolled: false, label: meet.label };
  const ny = state.view.month === 12 ? state.view.year + 1 : state.view.year;
  const nm = state.view.month === 12 ? 1 : state.view.month + 1;
  const eff = meetingDayForMonth(ny, nm);
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, rolled: true, label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
}

function fullDateLabel(date) {
  const [y, m, d] = date.split("-").map(Number);
  return `${d} de ${MONTHS[m - 1].toLowerCase()} del ${y}`;
}

function shortDateLabel(date) {
  const [y, m, d] = date.split("-").map(Number);
  if (y === state.view.year && m === state.view.month) return String(d);
  return `${d} de ${MONTHS[m - 1].toLowerCase()}`;
}

function taskGroupOf(code) {
  const t = TASKS.find((x) => x.code === code);
  return t ? t.group : null;
}

// Las tablas de «Todos» piden lo mismo muchas veces (cada letra, por persona y por periodo).
// Se guarda lo ya calculado y se tira cuando cambian los datos, el mes o el intervalo.
const _memo = { stamp: null, bpd: null, eff: null, task: new Map(), turno: new Map() };

function memo() {
  const iv = state.statsInterval ? state.statsInterval.join("|") : "";
  const stamp = [state.assignments, state.swaps, state.stats, state.view.year, state.view.month, iv];
  if (!_memo.stamp || _memo.stamp.some((v, i) => v !== stamp[i])) {
    _memo.stamp = stamp;
    _memo.bpd = null;
    _memo.eff = null;
    _memo.task = new Map();
    _memo.turno = new Map();
  }
  return _memo;
}

function byPersonDate() {
  const m = memo();
  if (m.bpd) return m.bpd;
  const map = new Map();
  for (const a of state.assignments) {
    if (!map.has(a.person_id)) map.set(a.person_id, new Map());
    const dm = map.get(a.person_id);
    if (!dm.has(a.date)) dm.set(a.date, []);
    dm.get(a.date).push(a);
  }
  m.bpd = map;
  return map;
}

function effectiveByPersonDate() {
  const m = memo();
  if (m.eff) return m.eff;
  const map = byPersonDate();
  const eff = new Map();
  for (const [pid, dm] of map) {
    eff.set(pid, new Map([...dm].map(([d, arr]) => [d, [...arr]])));
  }
  const remove = (pid, date, shiftId) => {
    const dm = eff.get(pid) || new Map();
    const arr = dm.get(date) || [];
    const idx = arr.findIndex((a) => a.shift_id === shiftId);
    if (idx >= 0) {
      const cp = [...arr];
      cp.splice(idx, 1);
      dm.set(date, cp);
    }
  };
  const add = (pid, date, shiftId) => {
    const dm = eff.get(pid) || new Map();
    eff.set(pid, dm);
    const arr = dm.get(date) ? [...dm.get(date)] : [];
    arr.push({ shift_id: shiftId, task: "", person_id: pid, date });
    dm.set(date, arr);
  };
  for (const sw of state.swaps) {
    if (sw.status !== "pendiente") continue;
    for (const d of sw.details.a) {
      remove(sw.person_a, d.date, d.shift_id);
      add(sw.person_b, d.date, d.shift_id);
    }
    for (const d of sw.details.b) {
      remove(sw.person_b, d.date, d.shift_id);
      add(sw.person_a, d.date, d.shift_id);
    }
  }
  m.eff = eff;
  return eff;
}

function monthRange() {
  const start = fmtDate(state.view.year, state.view.month, 1);
  const end = state.view.month === 12
    ? fmtDate(state.view.year + 1, 1, 1)
    : fmtDate(state.view.year, state.view.month + 1, 1);
  return [start, end];
}

function personMonthAssignments(pid) {
  const [start, end] = monthRange();
  const all = state.assignments.filter((a) => a.person_id === pid && a.date >= start && a.date < end);
  const markers = all.filter(isMarkerAssignment);
  const base = all.filter((a) => !isMarkerAssignment(a));
  const dim = daysInMonth();
  if (base.length === dim) return base;
  const incaps = markers.filter(isIncapAssignment);
  const asuetos = markers.filter(isAsuetoAssignment);
  const withIncap = [...base, ...incaps].slice(0, dim);
  const withAsueto = [...withIncap, ...asuetos];
  return withAsueto.length > dim ? withIncap : withAsueto;
}

function personMonthTotalRows(pid) {
  const [start, end] = monthRange();
  const dates = new Set();
  for (const a of state.assignments) {
    if (a.person_id === pid && a.date >= start && a.date < end) dates.add(a.date);
  }
  return dates.size;
}

function isAsuetoAssignment(a) {
  const s = shiftById(a.shift_id);
  return !!s && (s.shift_group || "") === "asueto";
}

function isIncapAssignment(a) {
  const s = shiftById(a.shift_id);
  return !!s && (s.shift_group || "") === "incapacidad";
}

function isNtAssignment(a) {
  const s = shiftById(a.shift_id);
  return !!s && (s.shift_group || "") === "notrabajado";
}

function isPermisoAssignment(a) {
  const s = shiftById(a.shift_id);
  return !!s && (s.shift_group || "") === "permiso";
}

// --- saldo de horas: + se le deben horas a la persona, − la persona debe horas ---
function fmtSaldo(min) {
  const h = Math.abs(min) / 60;
  return `${min > 0 ? "+" : min < 0 ? "−" : ""}${Number.isInteger(h) ? h : h.toFixed(1)} h`;
}
function saldoPhrase(min) {
  const h = fmtSaldo(Math.abs(min)).replace("+", "");
  if (min > 0) return `le deben ${h}`;
  if (min < 0) return `debe ${h}`;
  return "al día";
}
/** Saldo acumulado de la persona hasta antes de endDate (null = todo) y las anotaciones que siguen abiertas. */
function balanceUpTo(pid, endDate) {
  const rows = state.balance
    .filter((b) => b.person_id === pid && (!endDate || b.date < endDate))
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : a.id - b.id));
  let total = 0;
  let open = [];
  for (const r of rows) {
    total += r.minutes;
    open.push(r);
    if (total === 0) open = [];
  }
  return { total, open };
}
function balanceOnDate(pid, date) {
  return state.balance.filter((b) => b.person_id === pid && b.date === date).reduce((s, b) => s + b.minutes, 0);
}
function balanceEntryLine(b) {
  const [, m, d] = b.date.split("-").map(Number);
  return `${d} ${esc(MONTHS[m - 1].slice(0, 3).toLowerCase())} <strong class="${b.minutes > 0 ? "saldo-pos" : "saldo-neg"}">${fmtSaldo(b.minutes)}</strong> ${esc(b.reason || (b.swap_id ? "Ajuste propio" : ""))}`;
}

/** Franja del plan (calendario) con el saldo de la persona activa al cierre del mes que se ve. */
function renderSaldoStrip() {
  let el = $("#saldoStrip");
  if (!el) {
    el = document.createElement("div");
    el.id = "saldoStrip";
    el.className = "saldo-strip hidden";
    $("#viewCalendar").prepend(el);
  }
  const p = personById(state.activePersonId);
  const [, end] = monthRange();
  const info = p ? balanceUpTo(p.id, end) : { total: 0, open: [] };
  if (!p || (!info.total && !info.open.length)) {
    el.classList.add("hidden");
    return;
  }
  el.classList.remove("hidden");
  el.classList.toggle("pos", info.total > 0);
  el.classList.toggle("neg", info.total < 0);
  el.innerHTML = `
    <span class="saldo-title">Saldo de horas · ${esc(displayName(p))}: <strong>${esc(saldoPhrase(info.total))}</strong></span>
    <span class="saldo-items">${info.open.map((b) => `<span class="saldo-item">${balanceEntryLine(b)}</span>`).join("")}</span>
    <button class="btn small" id="saldoGo" title="Ver y anotar en Cambios">Ver</button>`;
  $("#saldoGo").addEventListener("click", () => setSection("swaps"));
}

async function api(method, url, body) {
  const opts = { method, headers: {} };
  if (body !== undefined) {
    opts.headers["Content-Type"] = "application/json";
    opts.body = JSON.stringify(body);
  }
  const r = await fetch(url, opts);
  const data = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(data.error || `Error ${r.status}`);
  return data;
}

function showMessage(msg) {
  $("#errMsg").textContent = msg;
  $("#errBack").classList.remove("hidden");
  $("#errOk").focus();
}

function confirmDialog(msg) {
  return new Promise((resolve) => {
    confirmResolver = resolve;
    $("#confirmMsg").textContent = msg;
    $("#confirmBack").classList.remove("hidden");
    $("#confirmOk").focus();
  });
}

let asuetoResolver = null;

/** Pregunta si el asueto es nacional (se repite cada año) o institucional (solo este año). */
function askAsuetoKind() {
  return new Promise((resolve) => {
    asuetoResolver = resolve;
    $("#asuetoBack").classList.remove("hidden");
    $("#asuetoNac").focus();
  });
}

function resolveAsueto(kind) {
  $("#asuetoBack").classList.add("hidden");
  if (asuetoResolver) {
    const r = asuetoResolver;
    asuetoResolver = null;
    r(kind);
  }
}

function resolveConfirm(v) {
  $("#confirmBack").classList.add("hidden");
  if (confirmResolver) {
    const r = confirmResolver;
    confirmResolver = null;
    r(v);
  }
}

/** ¿Ese día ya es asueto? (tocarlo otra vez lo quita y no hay que preguntar el tipo) */
function dateHasAsueto(date) {
  return state.assignments.some((a) => a.date === date && isAsuetoAssignment(a));
}

let lastStateTag = null;

async function fetchState() {
  const r = await fetch(`/api/state?year=${state.view.year}&month=${state.view.month}`, { cache: "no-store" });
  if (!r.ok) throw new Error("No se pudo cargar el estado");
  lastStateTag = r.headers.get("ETag");
  applyState(await r.json());
}

// Sincroniza con cambios hechos desde la app Android u otra pestaña, sin interrumpir una edición en curso.
async function pollState() {
  if (document.hidden || !["calendar", "swaps"].includes(state.section)) return;
  const open = (sel) => { const el = $(sel); return el && !el.classList.contains("hidden"); };
  const tag = (document.activeElement && document.activeElement.tagName) || "";
  if (open("#modalBack") || open("#dayPop") || open("#errBack") || open("#confirmBack") || state.swap
      || ["INPUT", "TEXTAREA", "SELECT"].includes(tag)) return;
  const view = `${state.view.year}-${state.view.month}`;
  try {
    const r = await fetch(`/api/state?year=${state.view.year}&month=${state.view.month}`, {
      cache: "no-store",
      headers: lastStateTag ? { "If-None-Match": lastStateTag } : {},
    });
    if (r.status === 304) revalidateAdjacentMonths();
    if (r.status !== 200 || view !== `${state.view.year}-${state.view.month}`) return;
    lastStateTag = r.headers.get("ETag");
    applyState(await r.json());
  } catch (e) {}
}

function applyState(d) {
  state.settings = d.settings;
  state.shifts = d.shifts;
  state.people = d.people;
  state.assignments = d.assignments;
  state.swaps = d.swaps || [];
  state.manualChanges = d.manual_changes || [];
  state.balance = d.balance || [];
  state.recentBadges = topUsedPeople(4);
  if (!state.activePersonId || !d.people.some((p) => p.id === state.activePersonId)) {
    const p = primaryPerson();
    state.activePersonId = p ? p.id : null;
    try {
      if (state.activePersonId != null) localStorage.setItem("shifter_activePerson", String(state.activePersonId));
    } catch (e) {}
  }
  if (!state.seqStart) state.seqStart = fmtDate(state.view.year, state.view.month, 1);
  if (!state.taskSeqStart) state.taskSeqStart = fmtDate(state.view.year, state.view.month, 1);
  applyTheme();
  render();
  revalidateAdjacentMonths();
}

async function fetchStats() {
  const r = await fetch("/api/stats");
  if (!r.ok) throw new Error("No se pudo cargar las estadísticas");
  state.stats = await r.json();
}

function applyTheme() {
  document.body.classList.toggle("light", state.settings.theme === "light");
  document.documentElement.style.setProperty("--weekend-border", state.settings.weekend_border_color || "#f1c40f");
  document.documentElement.style.setProperty("--weekend-letter", state.settings.weekend_letter_color || "#e74c3c");
}

function renderUtcClock() {
  const el = $("#utcClock");
  if (!el) return;
  // Opciones → Reloj: "0" ninguno, "1" UTC normal (rojo en las horas marcadas), "2" el mío = UTC−6 h + N minutos
  const mode = state.settings.utc_clock || "0";
  el.classList.toggle("hidden", mode !== "1" && mode !== "2");
  if (mode !== "1" && mode !== "2") return;
  const now = new Date();
  const fmt = (d) => `${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:${pad(d.getUTCSeconds())}`;
  const ahead = Number(state.settings.utc_offset ?? 5) || 0;
  const t = now.getUTCHours() * 60 + now.getUTCMinutes();
  const red = mode === "1" && ((t >= 60 && t < 240) || (t >= 360 && t < 600));
  if (mode === "1") {
    el.textContent = `UTC ${fmt(now)}`;
    el.title = "UTC+0 (rojo entre 01:00–04:00 y 06:00–10:00)";
  } else {
    el.textContent = `Mío ${fmt(new Date(now.getTime() + (ahead - 360) * 60000))}`;
    el.title = `UTC−6 con ${ahead} min de adelanto`;
  }
  el.classList.toggle("utc-red", red);
}

function render() {
  renderMonthTitle();
  renderTabs();
  renderSidebar();
  renderSearchBar();
  $("#btnPendingAssign").classList.toggle("on", state.pendingMode === "assign");
  $("#btnPendingTurnos").classList.toggle("on", state.pendingMode === "turnos");
  if (state.section === "calendar") {
    renderSaldoStrip();
    renderCalendar();
    renderPopover();
  } else if (state.section === "stats") {
    renderStats();
    $("#dayPop").classList.add("hidden");
  } else if (state.section === "finance") {
    window.renderFinance();
    $("#dayPop").classList.add("hidden");
  } else if (state.section === "interinatos") {
    window.renderInterinatos();
    $("#dayPop").classList.add("hidden");
  } else {
    renderSwaps();
    $("#dayPop").classList.add("hidden");
  }
  renderQuickbar();
  renderSwapPanel();
}

function renderTabs() {
  const fin = window.financeEnabled && window.financeEnabled();
  // sin la opción vuelve al calendario (solo cuando ya llegaron las opciones de la PC)
  if (state.section === "finance" && !fin && state.settings && "pay_day" in state.settings) state.section = "calendar";
  const inter = window.interinatosEnabled && window.interinatosEnabled();
  if (state.section === "interinatos" && !inter && state.settings && "pay_day" in state.settings) state.section = "calendar";
  $("#tabInter").classList.toggle("hidden", !inter);
  $("#tabInter").classList.toggle("on", state.section === "interinatos");
  $("#viewInterinatos").classList.toggle("hidden", state.section !== "interinatos");
  $("#tabFinance").classList.toggle("hidden", !fin);
  $("#tabFinance").classList.toggle("on", state.section === "finance");
  $("#viewFinance").classList.toggle("hidden", state.section !== "finance");
  $("#tabCalendar").classList.toggle("on", state.section === "calendar");
  $("#tabStats").classList.toggle("on", state.section === "stats");
  $("#tabSwaps").classList.toggle("on", state.section === "swaps");
  $("#viewCalendar").classList.toggle("hidden", state.section !== "calendar");
  $("#viewStats").classList.toggle("hidden", state.section !== "stats");
  $("#viewSwaps").classList.toggle("hidden", state.section !== "swaps");
}

function renderMonthTitle() {
  $("#monthTitle").textContent = `${MONTHS[state.view.month - 1]} ${state.view.year}`;
}

function monthDates() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  const out = [];
  for (let d = 1; d <= daysInMonth(); d++) out.push(`${ym}-${pad(d)}`);
  return out;
}

function personMissingTurnos(p, map, dates) {
  return dates.some((date) => !(map.get(p.id)?.get(date) || []).length);
}

function personMissingAssign(p, map, dates) {
  return dates.some((date) => {
    const assigns = map.get(p.id)?.get(date) || [];
    return !assigns.some((a) => isTaskable(a) && taskKeyOf(a) !== "Sin tarea");
  });
}

function renderSidebar() {
  $("#secPeople").classList.toggle("collapsed", !state.sideOpen.people);
  $("#secShifts").classList.toggle("collapsed", !state.sideOpen.shifts);
  const q = state.peopleQuery.trim().toLowerCase();
  const peopleEl = $("#peopleList");
  peopleEl.innerHTML = "";
  let pendingFilter = null;
  if (state.pendingMode === "turnos" || state.pendingMode === "assign") {
    const map = byPersonDate();
    const dates = monthDates();
    pendingFilter = state.pendingMode === "turnos"
      ? (p) => personMissingTurnos(p, map, dates)
      : (p) => personMissingAssign(p, map, dates);
  }
  const sorted = [...state.people].sort(
    (a, b) => (b.is_primary - a.is_primary) ||
      ((b.pinned ? 1 : 0) - (a.pinned ? 1 : 0)) ||
      (a.pinned && b.pinned ? (a.pin_order || 0) - (b.pin_order || 0) : 0) ||
      displayName(a).localeCompare(displayName(b))
  );
  for (const p of sorted) {
    if (pendingFilter && !pendingFilter(p)) continue;
    if (!p.is_primary && q) {
      const hit = p.name.toLowerCase().startsWith(q) || (p.nick || "").toLowerCase().startsWith(q);
      if (!hit) continue;
    }
    const item = document.createElement("div");
    item.className = "person-item" + (p.id === state.activePersonId ? " active" : "");
    item.title = [p.nick && p.nick !== p.name ? `${p.name} (${p.nick})` : p.name,
      p.employee_no && `Nº ${p.employee_no}`, p.phone, p.telegram].filter(Boolean).join(" · ");
    item.innerHTML = `
      <span class="dot" style="background:${esc(p.color)}"></span>
      <span class="name">${esc(displayName(p))}</span>
      <span class="emoji">${esc(p.emoji || "")}</span>
      ${p.is_primary ? '<span class="primary-tag">principal</span>' : ""}
      ${p.pinned ? `<button class="pin-tag" title="Desanclar" onclick="event.stopPropagation(); togglePin(${p.id})">&#128204;</button>` : ""}
      <span class="count">${personMonthTotalRows(p.id)}</span>
      <span class="row-actions">
        ${p.pinned ? "" : `<button class="pin-btn" title="Anclar" onclick="togglePin(${p.id})">&#128204;</button>`}
        <button title="Editar" onclick="editPerson(${p.id})">&#9998;</button>
        <button class="del" title="Borrar" onclick="deletePerson(${p.id})">&#10005;</button>
      </span>`;
    item.addEventListener("click", () => selectPerson(p.id));
    if (p.pinned) {
      item.draggable = true;
      item.addEventListener("dragstart", (e) => {
        e.dataTransfer.setData("text/plain", String(p.id));
        state.dragPerson = p.id;
        item.classList.add("dragging");
      });
      item.addEventListener("dragend", () => {
        item.classList.remove("dragging");
        state.dragPerson = null;
      });
      item.addEventListener("dragover", (e) => {
        if (state.dragPerson == null || state.dragPerson === p.id) return;
        e.preventDefault();
        item.classList.add("drop-hover");
      });
      item.addEventListener("dragleave", () => item.classList.remove("drop-hover"));
      item.addEventListener("drop", async (e) => {
        e.preventDefault();
        item.classList.remove("drop-hover");
        const fromId = state.dragPerson;
        if (fromId == null || fromId === p.id) return;
        await reorderPin(fromId, p.id);
      });
    }
    peopleEl.appendChild(item);
  }
  const shiftsEl = $("#shiftList");
  shiftsEl.innerHTML = "";
  const missingGroups = new Set();
  if (state.pendingMode === "assign" && state.activePersonId != null) {
    const [mstart, mend] = monthRange();
    const groups = new Set(
      state.assignments
        .filter((a) => a.person_id === state.activePersonId && a.date >= mstart && a.date < mend)
        .map((a) => (shiftById(a.shift_id) || {}).shift_group)
    );
    for (const g of ["mañana", "tarde", "noche"]) {
      if (!groups.has(g)) missingGroups.add(g);
    }
  }
  for (const s of state.shifts) {
    const item = document.createElement("div");
    item.className = "shift-item" + (missingGroups.has(s.shift_group || "") ? " missing" : "");
    const hours = s.start_time && s.end_time ? `${s.start_time}–${s.end_time}` : (s.is_off ? "libre" : "");
    item.innerHTML = `
      <span class="swatch" style="background:${esc(s.color)}"></span>
      <span class="abbr">${esc(s.abbr)}</span>
      <span class="sname">${esc(s.name)}</span>
      <span class="hours">${esc(hours)}</span>
      <span class="row-actions">
        <button title="Cambiar nombre" onclick="editShift(${s.id})">&#9998;</button>
      </span>`;
    shiftsEl.appendChild(item);
  }
  const pay = payInfo();
  $("#payBox").innerHTML = pay
    ? `<span class="pay-ico">$</span><span>${pay.shifted ? `${pay.orig} → ` : ""}${pay.label}${pay.shifted ? " (domingo)" : ""}${pay.custom ? " (excepción)" : ""}</span>`
    : `<span class="empty-note">Sin día de pago configurado</span>`;
  const meet = meetingInfo();
  $("#meetBox").innerHTML = `<span class="meet-ico">&#9873;</span><span>${meet.label}${meet.auto ? " (último viernes)" : ""}${meet.custom ? " (excepción)" : ""}</span>`;
}

function usageCounts() {
  try { return JSON.parse(localStorage.getItem("shifter_search_usage") || "{}"); } catch (e) { return {}; }
}

function bumpUsage(pid) {
  const u = usageCounts();
  u[pid] = (u[pid] || 0) + 1;
  try { localStorage.setItem("shifter_search_usage", JSON.stringify(u)); } catch (e) {}
}

function topUsedPeople(n) {
  const u = usageCounts();
  const others = state.people.filter((p) => p.id !== state.activePersonId);
  return others
    .map((p) => ({ p, score: u[p.id] || 0, month: personMonthAssignments(p.id).length }))
    .sort((a, b) => (b.score - a.score) || (b.month - a.month) || displayName(a.p).localeCompare(displayName(b.p)))
    .slice(0, n)
    .map((x) => x.p);
}

function personChip(p, onClick, selected) {
  const chip = document.createElement("div");
  chip.className = "chip" + (selected ? " selected" : "");
  chip.innerHTML = `<span class="dot" style="background:${esc(p.color)}"></span>${esc(displayName(p))}${p.emoji ? `<span class="emoji">${esc(p.emoji)}</span>` : ""}${selected ? ' <span class="x">×</span>' : ""}`;
  chip.addEventListener("click", onClick);
  if (selected) {
    chip.querySelector(".x").addEventListener("click", (e) => {
      e.stopPropagation();
      state.selectedSearch.delete(p.id);
      state.searchPeople.delete(p.id);
      if (!state.selectedSearch.size) state.searchPeople.clear();
      state.swapPending = false;
      render();
    });
  }
  return chip;
}

function renderSearchBar() {
  state.recentBadges = topUsedPeople(4);
  $("#matchModeBtn").textContent = state.matchMode === "libres" ? "Libres" : "Turnos";
  $("#matchModeBtn").classList.toggle("on", state.matchMode === "libres");
  $("#searchLegend").innerHTML = state.matchMode === "libres"
    ? `<span><span class="dot green"></span> mismo tipo de libre</span>
       <span><span class="dot yellow"></span> ambos libres, distinto tipo</span>
       <span><span class="dot red"></span> sin coincidencia de libres</span>`
    : `<span><span class="dot green"></span> mismo turno y horario</span>
       <span><span class="dot yellow"></span> solape parcial / cambio de turno</span>
       <span><span class="dot red"></span> sin coincidencia</span>`;
  $("#searchLegend").classList.toggle("hidden", !(state.searchOpen || state.selectedSearch.size));
  const input = $("#searchInput");
  const q = input.value.trim().toLowerCase();
  const open = state.searchOpen || q !== "";
  $("#searchPanel").classList.toggle("hidden", !open);
  const sel = $("#searchSelected");
  sel.innerHTML = "";
  for (const id of state.selectedSearch) {
    const p = personById(id);
    if (!p) { state.selectedSearch.delete(id); continue; }
    sel.appendChild(personChip(p, () => {
      state.selectedSearch.delete(p.id);
      state.searchPeople.delete(p.id);
      if (!state.selectedSearch.size) state.searchPeople.clear();
      state.swapPending = false;
      render();
    }, true));
  }
  const recent = $("#searchRecent");
  recent.innerHTML = "";
  if (!q) {
    for (const p of state.recentBadges) {
      if (state.selectedSearch.has(p.id)) continue;
      recent.appendChild(personChip(p, () => {
        state.selectedSearch.add(p.id);
        state.searchPeople.add(p.id);
        if (state.activePersonId != null) state.searchPeople.add(state.activePersonId);
        bumpUsage(p.id);
        render();
      }));
    }
  }
  if (!open) return;
  const sug = $("#searchSuggest");
  sug.innerHTML = "";
  let any = false;
  let list;
  if (q) {
    list = state.people.filter((p) => {
      if (state.selectedSearch.has(p.id) || p.id === state.activePersonId) return false;
      return p.name.toLowerCase().startsWith(q) || (p.nick || "").toLowerCase().startsWith(q);
    });
  } else {
    list = [];
  }
  for (const p of list) {
    any = true;
    sug.appendChild(personChip(p, () => {
      state.selectedSearch.add(p.id);
      state.searchPeople.add(p.id);
      if (state.activePersonId != null) state.searchPeople.add(state.activePersonId);
      bumpUsage(p.id);
      $("#searchInput").value = "";
      render();
    }));
  }
  if (q && !any) sug.innerHTML = `<span class="empty-note">Sin resultados</span>`;
}

function isAssignPending(date) {
  const map = byPersonDate();
  const tasks = new Set();
  for (const p of state.people) {
    for (const a of map.get(p.id)?.get(date) || []) {
      if (!isTaskable(a)) continue;
      for (const c of taskCodesOf(a)) tasks.add(mergedCode(c));
    }
  }
  const required = ["I", "J", "K", "A", "B", "E", "F", "G", "H"];
  for (const r of required) {
    if (tasks.has(r)) continue;
    if ((r === "F" || r === "G") && tasks.has("FG")) continue;
    if (r === "E" && tasks.has("CE")) continue;
    return true;
  }
  return false;
}

function weekHoursForActive(rowIndex, offset) {
  const pid = state.activePersonId;
  if (!pid) return 0;
  const map = byPersonDate().get(pid);
  if (!map) return 0;
  let total = 0;
  for (let col = 0; col < 7; col++) {
    const dayNum = rowIndex * 7 - offset + col + 1;
    if (dayNum < 1 || dayNum > daysInMonth()) continue;
    const date = fmtDate(state.view.year, state.view.month, dayNum);
    total += dayMinutes(map.get(date));
  }
  return total;
}

function matchCompareIds() {
  const pid = state.activePersonId;
  const others = new Set([...state.selectedSearch, ...state.searchPeople]);
  others.delete(pid);
  return [...others].filter((id) => state.people.some((p) => p.id === id));
}

function freeMatchScore(date, map) {
  if (state.selectedSearch.size === 0) return null;
  const pid = state.activePersonId;
  if (!pid) return null;
  const aps = map.get(pid)?.get(date) || [];
  const ids = matchCompareIds();
  if (!ids.length) return null;
  const FREE = new Set(["libre", "asueto", "vacacion", "notrabajado", "promocion", "incapacidad", "descanso"]);
  // quien no trabaja ese día está tan libre como quien tiene Libre: para coincidir cuenta igual
  const freeGroup = (a) => {
    const g = (shiftById(a.shift_id) || {}).shift_group;
    return g === "notrabajado" ? "libre" : g;
  };
  const freeOf = (list) => list.filter((a) => {
    const s = shiftById(a.shift_id);
    return s && FREE.has(s.shift_group || "");
  });
  const hasWork = (list) => list.some((a) => {
    const s = shiftById(a.shift_id);
    return s && !s.is_off && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
  });
  let cell = 3;
  for (const id of ids) {
    const bps = map.get(id)?.get(date) || [];
    if (!aps.length || !bps.length) { cell = Math.min(cell, 1); continue; }
    let best = 1;
    if (!hasWork(aps) && !hasWork(bps)) {
      const aFree = freeOf(aps);
      const bFree = freeOf(bps);
      if (aFree.length && bFree.length) {
        const ga = new Set(aFree.map(freeGroup));
        const gb = new Set(bFree.map(freeGroup));
        best = [...ga].some((g) => gb.has(g)) ? 3 : 2;
      }
    }
    cell = Math.min(cell, best);
  }
  return cell;
}

function prevDateStr(date) {
  const [y, m, d] = date.split("-").map(Number);
  const x = new Date(y, m - 1, d - 1);
  return fmtDate(x.getFullYear(), x.getMonth() + 1, x.getDate());
}

// Horas de la persona ese día, en minutos desde la medianoche: la noche de ayer entra con
// números negativos (empieza a las −540 = ayer 15:00 y sale hoy a las 420 = 07:00).
function matchIntervals(map, pid, date) {
  const out = [];
  for (const a of (map.get(pid)?.get(date) || [])) {
    if (isNtAssignment(a)) continue;
    const iv = intervalOf(a);
    if (iv) out.push(iv);
  }
  for (const a of (map.get(pid)?.get(prevDateStr(date)) || [])) {
    if (isNtAssignment(a)) continue;
    const iv = intervalOf(a);
    if (iv && iv[1] > 1440) out.push([iv[0] - 1440, iv[1] - 1440]);
  }
  return out;
}

// Verde: entran a la misma hora. Amarillo: se cruzan, aunque sea solo el relevo
// (uno sale cuando el otro entra, contando la noche que termina esta mañana). Rojo: ni se ven.
function matchScore(date, map) {
  if (state.selectedSearch.size === 0) return null;
  const pid = state.activePersonId;
  if (!pid) return null;
  const aps = (map.get(pid)?.get(date) || []).filter((a) => !isNtAssignment(a));
  const ids = matchCompareIds();
  if (!ids.length) return null;
  const mine = matchIntervals(map, pid, date);
  let cell = 3;
  for (const other of ids) {
    const bps = (map.get(other)?.get(date) || []).filter((a) => !isNtAssignment(a));
    if (!aps.length || !bps.length) { cell = Math.min(cell, 1); continue; }
    let best = 1;
    for (const ia of mine) {
      for (const ib of matchIntervals(map, other, date)) {
        if (ia[0] === ib[0]) best = 3;
        else if (Math.min(ia[1], ib[1]) >= Math.max(ia[0], ib[0])) best = Math.max(best, 2);
      }
    }
    cell = Math.min(cell, best);
  }
  return cell;
}

function tentativeSwapShifts(realAssigns, swapOv) {
  const leavingIds = new Set((swapOv.leaving || []).map((d) => d.id));
  const keep = realAssigns
    .filter((a) => !leavingIds.has(a.id))
    .map((a) => shiftById(a.shift_id))
    .filter(Boolean);
  const proposed = (swapOv.proposed || [])
    .map((d) => shiftById(d.shift_id))
    .filter(Boolean);
  const post = [...keep, ...proposed];
  const realIds = new Set(realAssigns.map((a) => a.shift_id));
  const delta = post.filter((s) => !realIds.has(s.id));
  const workPost = post.filter((s) => !s.is_off && !isMarkerAssignment({ shift_id: s.id }));
  if (delta.length) return delta.slice(0, 2);
  if (!workPost.length) {
    const markers = post.filter((s) => isMarkerAssignment({ shift_id: s.id }) && !s.is_off);
    if (markers.length) return markers.slice(0, 1);
    const libre = state.shifts.find((s) => (s.shift_group || "") === "libre");
    return libre ? [libre] : [];
  }
  return [];
}

function activeSwapOverlay() {
  const ov = new Map();
  const get = (date) => {
    if (!ov.has(date)) ov.set(date, { leaving: [], proposed: [], preAdd: [], preRemove: [], pending: false, applied: false, noRec: false });
    return ov.get(date);
  };
  const nextDay = (ds) => {
    const [y, m, d] = ds.split("-").map(Number);
    const dt = new Date(y, m - 1, d + 1);
    return `${dt.getFullYear()}-${pad(dt.getMonth() + 1)}-${pad(dt.getDate())}`;
  };
  const shiftOfGroup = (g) => state.shifts.find((s) => (s.shift_group || "") === g);
  const map = byPersonDate();
  for (const sw of state.swaps) {
    if (sw.person_a === sw.person_b) {
      if (sw.person_a !== state.activePersonId) continue;
      for (const t of sw.prev || []) {
        const o = get(t.date);
        o.preAdd.push({ date: t.date, shift_id: t.shift_id });
        o.applied = true;
        o.noRec = true;
      }
      continue;
    }
    const isA = sw.person_a === state.activePersonId;
    const isB = sw.person_b === state.activePersonId;
    if (!isA && !isB) continue;
    const mine = isA ? sw.details.a : sw.details.b;
    const theirs = isA ? sw.details.b : sw.details.a;
    if (sw.status === "pendiente") {
      const mineIds = new Set(mine.map((d) => d.id));
      for (const d of mine) { get(d.date).leaving.push(d); get(d.date).pending = true; }
      for (const d of theirs) { get(d.date).proposed.push(d); get(d.date).pending = true; }
      for (const d of theirs) {
        if ((d.shift_group || "") !== "noche") continue;
        const ds = nextDay(d.date);
        const cur = (map.get(state.activePersonId) || new Map()).get(ds) || [];
        const hasWork = cur.some((a) => {
          if (mineIds.has(a.id)) return false;
          const s = shiftById(a.shift_id);
          return s && !s.is_off && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
        });
        if (!hasWork) {
          const s = shiftOfGroup("descanso");
          if (s) { get(ds).proposed.push({ date: ds, shift_id: s.id }); get(ds).pending = true; }
        }
      }
    } else if (sw.status === "aprobado") {
      for (const d of mine) { get(d.date).preAdd.push(d); get(d.date).applied = true; }
      for (const d of theirs) { get(d.date).preRemove.push(d); get(d.date).applied = true; }
      const activeMap = map.get(state.activePersonId) || new Map();
      const removeIds = new Set(theirs.map((d) => d.id));
      const preCur = (ds) => (activeMap.get(ds) || []).filter((a) => !removeIds.has(a.id));
      const workOn = (list) => list.some((a) => {
        const s = shiftById(a.shift_id);
        return s && !s.is_off && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
      });
      for (const d of mine) {
        if ((d.shift_group || "") !== "noche") continue;
        const ds = nextDay(d.date);
        const cur = activeMap.get(ds) || [];
        const curHasD = cur.some((a) => (shiftById(a.shift_id) || {}).shift_group === "descanso");
        if (!curHasD && !workOn(preCur(ds))) {
          const s = shiftOfGroup("descanso");
          if (s) { get(ds).preAdd.push({ date: ds, shift_id: s.id }); get(ds).applied = true; }
        }
      }
      for (const d of theirs) {
        if ((d.shift_group || "") !== "noche") continue;
        const ds = nextDay(d.date);
        const cur = activeMap.get(ds) || [];
        const curHasD = cur.some((a) => (shiftById(a.shift_id) || {}).shift_group === "descanso");
        const pre = preCur(ds);
        const preHasD = pre.some((a) => (shiftById(a.shift_id) || {}).shift_group === "descanso");
        if (curHasD && !workOn(pre) && !preHasD) {
          const preHasL = pre.some((a) => (shiftById(a.shift_id) || {}).shift_group === "libre");
          if (preHasL) {
            const s = shiftOfGroup("libre");
            if (s) { get(ds).preAdd.push({ date: ds, shift_id: s.id }); get(ds).applied = true; }
          } else {
            get(ds).applied = true;
          }
        }
      }
      for (const d of theirs) {
        const s = shiftById(d.shift_id);
        if (!s || s.is_off) continue;
        const ds = d.date;
        const pre = preCur(ds);
        if (workOn(pre)) continue;
        if ((get(ds).preAdd || []).length) continue;
        const ls = shiftOfGroup("libre");
        if (ls) get(ds).preAdd.push({ date: ds, shift_id: ls.id });
      }
    }
  }
  return ov;
}

function appliedSwapDelta(realAssigns, swapOv) {
  const prev = previousSwapShifts(realAssigns, swapOv);
  const prevIds = new Set(prev.map((s) => s.id));
  return realAssigns
    .map((a) => shiftById(a.shift_id))
    .filter((s) => s && !prevIds.has(s.id) && !isMarkerAssignment({ shift_id: s.id }));
}

function swapTooLate(entry) {
  if (state.pastMode) return false;
  const s = shiftById(entry.shift_id);
  if (!s || !s.start_time) return false;
  const [h, m] = s.start_time.split(":").map(Number);
  const start = new Date(`${entry.date}T00:00:00`);
  start.setHours(h, m, 0, 0);
  const now = new Date();
  if (now.getTime() < start.getTime() - 3600000) return false;
  let end = null;
  if (s.end_time) {
    const [eh, em] = s.end_time.split(":").map(Number);
    end = new Date(start.getTime());
    end.setHours(eh, em, 0, 0);
    if (eh <= h && (eh !== h || em <= m)) end.setDate(end.getDate() + 1);
  }
  if (end && now.getTime() >= end.getTime()) return false;
  return true;
}

function isSwapDay(date) {
  return state.swaps.some((sw) => {
    const isA = sw.person_a === state.activePersonId;
    const isB = sw.person_b === state.activePersonId;
    if (!isA && !isB) return false;
    const dates = [
      ...(sw.details.a || []).map((d) => d.date),
      ...(sw.details.b || []).map((d) => d.date),
      ...(sw.targets || []).map((t) => t.date),
    ];
    return dates.includes(date);
  });
}

function swapOtherName(date) {
  for (const sw of state.swaps) {
    if (sw.person_a === sw.person_b) continue;
    const isA = sw.person_a === state.activePersonId;
    const isB = sw.person_b === state.activePersonId;
    if (!isA && !isB) continue;
    const dates = new Set([
      ...(sw.details.a || []).map((d) => d.date),
      ...(sw.details.b || []).map((d) => d.date),
    ]);
    if (dates.has(date)) {
      const other = personById(isA ? sw.person_b : sw.person_a);
      if (other) return other.name;
    }
  }
  return null;
}

function previousSwapShifts(realAssigns, swapOv) {
  const removeIds = new Set((swapOv.preRemove || []).map((d) => d.id));
  const pre = [];
  for (const a of realAssigns) {
    if (removeIds.has(a.id)) continue;
    pre.push(a.shift_id);
  }
  for (const d of swapOv.preAdd || []) pre.push(d.shift_id);
  const curIds = new Set(realAssigns.map((a) => a.shift_id));
  const seen = new Set();
  return pre
    .filter((sid) => !curIds.has(sid))
    .map((sid) => shiftById(sid))
    .filter(Boolean)
    .filter((s) => {
      if (seen.has(s.id)) return false;
      seen.add(s.id);
      return true;
    })
    .slice(0, 2);
}

function shiftRank(s) {
  const g = s ? (s.shift_group || "") : "";
  if (g === "mañana") return 0;
  if (g === "tarde" || g === "noche") return 1;
  if (g === "descanso") return 2;
  if (g === "libre") return 3;
  if (g === "asueto") return 4;
  if (g === "incapacidad") return 5;
  if (g === "vacacion") return 6;
  if (g === "notrabajado") return 7;
  if (g === "promocion") return 8;
  return 9;
}

function isMarkerAssignment(a) {
  const s = shiftById(a.shift_id);
  if (!s) return false;
  return (s.shift_group || "") === "asueto" || (s.shift_group || "") === "incapacidad" || (s.shift_group || "") === "permiso";
}

// Un día con Mañana y Tarde se dibuja como un solo bloque morado «M/T» (los dos turnos siguen guardados aparte)
const MT_SHIFT = { abbr: "M/T", color: "#7E57C2", name: "Mañana y Tarde" };

// Mañana + Noche el mismo día son 24 horas seguidas (la Noche entra a las 15:00): un solo bloque, como en la app
const H24_SHIFT = { abbr: "24", color: "#BE185D", name: "Mañana y Noche (24 h)" };

function shiftOfBlock(a) {
  return a._shift || shiftById(a.shift_id);
}

function mergeMT(list) {
  const idx = (g) => list.findIndex((a) => (shiftById(a.shift_id)?.shift_group || "") === g);
  const i = idx("mañana");
  const j = idx("tarde");
  const n = idx("noche");
  const other = j >= 0 ? j : n;
  if (i < 0 || other < 0) return list;
  // las asignaciones de los dos turnos se juntan con barra, como el bloque: «MT/REL»
  const tasks = [list[i].task, list[other].task].filter((t) => (t || "").trim());
  const merged = { ...list[i], _shift: j >= 0 ? MT_SHIFT : H24_SHIFT, task: tasks.join("/") };
  return list.map((a, k) => (k === i ? merged : a)).filter((a, k) => k !== other);
}

function cellContent(date, assigns, isPay, franjaFrom) {
  const titleParts = [];
  for (const a of assigns) {
    const s = shiftById(a.shift_id);
    if (s) titleParts.push(`${s.name} (${hoursText(a)})${a.task ? " — " + a.task : ""}`);
  }
  const result = { title: titleParts.join(" · "), style: "", html: "" };
  const dayNum = date.split("-")[2];
  const payBadge = isPay ? `<div class="pay-badge">$</div>` : "";
  const valid = assigns.filter((a) => shiftById(a.shift_id));
  if (franjaFrom == null) {
    valid.sort((a, b) => shiftRank(shiftById(a.shift_id)) - shiftRank(shiftById(b.shift_id)));
  }
  if (!valid.length) {
    result.html = `<div class="daynum">${dayNum}</div>${payBadge}`;
    return result;
  }
  const work = franjaFrom == null ? valid.filter((a) => !isMarkerAssignment(a)) : valid;
  const markers = franjaFrom == null ? valid.filter(isMarkerAssignment) : [];
  let blocks = [...work, ...markers];
  if (franjaFrom == null) {
    const offs = work.filter((a) => shiftById(a.shift_id)?.is_off);
    const busy = work.filter((a) => !shiftById(a.shift_id)?.is_off);
    if (offs.length && busy.length) blocks = [...offs, ...busy, ...markers];
  }
  if (franjaFrom == null) {
    blocks = mergeMT(blocks);
  } else {
    const top = mergeMT(blocks.slice(0, franjaFrom));
    const bottom = mergeMT(blocks.slice(franjaFrom));
    blocks = [...top, ...bottom];
    franjaFrom = top.length;
  }
  const blockInner = (a, fontPx) => {
    const s = shiftOfBlock(a);
    return `<span class="half-abbr" style="font-size:${fontPx}px">${esc(s.abbr)}</span>${shownTask(a) ? `<span class="half-task">${esc(shownTask(a))}</span>` : ""}`;
  };
  if (blocks.length === 1 && franjaFrom == null) {
    const a = blocks[0];
    const s = shiftOfBlock(a);
    const c = contrastColor(s.color);
    result.style = `background:${esc(s.color)};`;
    result.html = `
      <div class="daynum" style="color:${c}">${dayNum}</div>
      <div class="abbr-big" style="color:${c}">${esc(s.abbr)}</div>
      ${shownTask(a) ? `<div class="task-tag" style="color:${c}">${esc(shownTask(a))}</div>` : ""}
      ${payBadge}`;
    return result;
  }
  const last = shiftOfBlock(blocks[blocks.length - 1]);
  const lastC = contrastColor(last.color);
  let pct = 100 / blocks.length;
  if (franjaFrom != null && blocks.length === 1) pct = 50;
  const fontPx = blocks.length <= 2 ? 15 : 12;
  const rows = blocks
    .map((a, i) => {
      const s = shiftOfBlock(a);
      const c = contrastColor(s.color);
      const franja = franjaFrom != null && i >= franjaFrom;
      const top = franjaFrom != null && blocks.length === 1 ? 50 : (i * pct);
      const height = franjaFrom != null && blocks.length === 1 ? 50 : pct + 0.5;
      return `<div class="stack-block${franja ? " franja-block" : ""}" style="top:${top.toFixed(3)}%;height:${height.toFixed(3)}%;background:${esc(s.color)};color:${c}">${blockInner(a, fontPx)}</div>`;
    })
    .join("");
  result.html = `<div class="daynum" style="color:${lastC}">${dayNum}</div>${rows}${payBadge}`;
  return result;
}

function adjMonthInfo() {
  const prevY = state.view.month === 1 ? state.view.year - 1 : state.view.year;
  const prevM = state.view.month === 1 ? 12 : state.view.month - 1;
  const nextY = state.view.month === 12 ? state.view.year + 1 : state.view.year;
  const nextM = state.view.month === 12 ? 1 : state.view.month + 1;
  return { prevY, prevM, nextY, nextM };
}

function adjKey(y, m) { return `${y}-${pad(m)}`; }

function loadAdjacentMonths() {
  const info = adjMonthInfo();
  for (const [y, m] of [[info.prevY, info.prevM], [info.nextY, info.nextM]]) {
    const key = adjKey(y, m);
    if (!state.adjAssigns[key] && !state.adjLoading.has(key)) fetchAdjacentMonth(y, m);
  }
}

// Vuelve a pedir los meses vecinos (ETag: 304 si no cambiaron); lo ya pintado se conserva mientras llega.
function revalidateAdjacentMonths() {
  const info = adjMonthInfo();
  fetchAdjacentMonth(info.prevY, info.prevM);
  fetchAdjacentMonth(info.nextY, info.nextM);
}

async function fetchAdjacentMonth(y, m) {
  const key = adjKey(y, m);
  const request = (state.adjRequest[key] = (state.adjRequest[key] || 0) + 1);
  state.adjLoading.add(key);
  let changed = false;
  try {
    const r = await fetch(`/api/state?year=${y}&month=${m}`, {
      cache: "no-store",
      headers: state.adjTags[key] ? { "If-None-Match": state.adjTags[key] } : {},
    });
    const d = r.status === 200 ? await r.json() : null;
    // solo vale la última petición: una respuesta anterior a la edición no debe pisarla
    if (d && request === state.adjRequest[key]) {
      state.adjTags[key] = r.headers.get("ETag");
      state.adjAssigns[key] = d.assignments || [];
      changed = true;
    }
  } catch (e) {}
  if (request === state.adjRequest[key]) state.adjLoading.delete(key);
  const cur = adjMonthInfo();
  if (changed && state.section === "calendar" &&
    (key === adjKey(cur.prevY, cur.prevM) || key === adjKey(cur.nextY, cur.nextM))) {
    renderCalendar();
    renderSidebar();
  }
}

function renderCalendar() {
  const off = firstWeekdayOffset();
  const dim = daysInMonth();
  const rows = Math.ceil((off + dim) / 7);
  const map = byPersonDate();
  const effMap = state.selectedSearch.size ? effectiveByPersonDate() : map;
  const today = todayStr();
  const activeAssign = state.activePersonId ? (map.get(state.activePersonId) || new Map()) : new Map();
  const showWeeks = state.settings.show_week_of_month !== "0";
  const showHours = state.settings.show_week_hours !== "0";
  const highlightWknd = state.settings.highlight_weekends !== "0";
  const wdWeekend = state.settings.first_day === "monday" ? new Set([5, 6]) : new Set([0, 6]);
  const letterColor = state.settings.weekend_letter_color || "#e74c3c";
  const pay = payInfo();
  const meet = meetingInfo();
  const ov = activeSwapOverlay();
  const manualSet = manualChangeDates();

  const cellH = window.innerWidth <= 860 ? 58 : 92;
  const rowTemplate = `28px repeat(${rows}, ${cellH}px)`;
  const weekCol = $("#weekCol");
  const grid = $("#grid");
  weekCol.style.gridTemplateRows = rowTemplate;
  grid.style.gridTemplateRows = rowTemplate;
  grid.style.gridTemplateColumns = "repeat(7, 1fr)";
  weekCol.innerHTML = "";
  grid.innerHTML = "";

  weekCol.innerHTML += `<div class="wk"></div>`;
  dayNames().forEach((name, i) => {
    const style = wdWeekend.has(i) ? ` style="color:${esc(letterColor)}"` : "";
    grid.innerHTML += `<div class="cell-head"${style}>${esc(name)}</div>`;
  });

  for (let r = 0; r < rows; r++) {
    const hours = weekHoursForActive(r, off);
    weekCol.innerHTML += `
      <div class="wk">
        ${showWeeks ? `<span>S${r + 1}</span>` : ""}
        ${showHours ? `<span class="hours">${fmtHours(hours)}</span>` : ""}
      </div>`;
  }

  const showAdj = state.settings.show_adjacent_days !== "0";
  const info = adjMonthInfo();
  const prevKey = adjKey(info.prevY, info.prevM);
  const nextKey = adjKey(info.nextY, info.nextM);
  const adjMap = (key) => {
    const m = new Map();
    for (const a of state.adjAssigns[key] || []) {
      if (a.person_id !== state.activePersonId) continue;
      if (!m.has(a.date)) m.set(a.date, []);
      m.get(a.date).push(a);
    }
    return m;
  };
  const prevMap = adjMap(prevKey);
  const nextMap = adjMap(nextKey);
  const adjacentCell = (date, assigns) => {
    const c = cellContent(date, assigns, false);
    const [yy, mm, dd] = date.split("-").map(Number);
    const label = `${dd} de ${MONTHS[mm - 1].toLowerCase()} de ${yy}`;
    const title = c.title ? `${label} — ${c.title}` : label;
    return `<div class="cell adjacent"${c.style ? ` style="${c.style}"` : ""} title="${esc(title)}">${c.html}</div>`;
  };
  const prevDim = new Date(info.prevY, info.prevM, 0).getDate();
  for (let i = 0; i < off; i++) {
    if (!showAdj) { grid.insertAdjacentHTML("beforeend", `<div class="cell blank"></div>`); continue; }
    const d = prevDim - off + 1 + i;
    const date = fmtDate(info.prevY, info.prevM, d);
    grid.insertAdjacentHTML("beforeend", adjacentCell(date, prevMap.get(date) || []));
  }

  for (let dayNum = 1; dayNum <= dim; dayNum++) {
    const date = fmtDate(state.view.year, state.view.month, dayNum);
    const cell = document.createElement("div");
    cell.className = "cell";
    if (highlightWknd && isWeekend(dayNum)) cell.classList.add("weekend");
    if (date === today) cell.classList.add("today");
    if (state.paintShiftId !== null || state.swap || state.manualChangeMode) cell.classList.add("editing");
    if (state.swap) cell.classList.add("swapping");
    const isPay = pay && pay.eff === date;
    const isMeet = meet.eff === date;
    const payActive = state.payHighlight && isPay;
    const meetActive = state.meetHighlight && isMeet;
    if (!payActive && !meetActive) {
      const score = state.matchMode === "libres" ? freeMatchScore(date, effMap) : matchScore(date, effMap);
      if (score === 3) cell.classList.add("match-green");
      else if (score === 2) cell.classList.add("match-yellow");
      else if (score === 1) cell.classList.add("match-red");
      if (score !== null) {
        const effActive = effMap.get(state.activePersonId)?.get(date) || [];
        const dayCount = effActive.filter((a) => shiftById(a.shift_id)).length;
        if (dayCount >= 2) cell.classList.add("match-thick");
      }
    }
    if (payActive) cell.classList.add("pay-active");
    if (meetActive) cell.classList.add("meet-active");
    const swapOv = ov.get(date);
    const showSwapLetters = state.settings.swap_overlay_letters !== "0";
    const showSwapHighlight = state.settings.swap_highlight_cells !== "0";
    let displayAssigns = activeAssign.get(date) || [];
    let isSwapCell = false;
    let isSwapApplied = false;
    let swapTentShifts = null;
    if (swapOv && (swapOv.pending || swapOv.applied)) {
      isSwapCell = true;
      isSwapApplied = swapOv.applied && !swapOv.pending;
      if (showSwapLetters) {
        swapTentShifts = isSwapApplied
          ? previousSwapShifts(activeAssign.get(date) || [], swapOv)
          : tentativeSwapShifts(activeAssign.get(date) || [], swapOv);
      }
    }
    if (state.swap && (state.swap.mine.some((x) => x.date === date) || state.swap.theirs.some((x) => x.date === date))) {
      cell.classList.add("swap-picked");
    }
    cell.dataset.date = date;
    if (state.pendingMode === "turnos" && !(activeAssign.get(date) || []).length) cell.classList.add("pending");
    if (state.pendingMode === "assign" && isAssignPending(date)) cell.classList.add("pending");
    if (state.clearDayMode) cell.classList.add("clearing");

    const dayAssigns = activeAssign.get(date) || [];
    const isLead = dayAssigns.some((a) => a.is_lead);
    let franjaFrom = null;
    if (isSwapCell && isSwapApplied && showSwapLetters) {
      const real = activeAssign.get(date) || [];
      const prev = previousSwapShifts(real, swapOv);
      const delta = appliedSwapDelta(real, swapOv);
      const taskOf = (sid) => {
        const a = real.find((x) => x.shift_id === sid);
        return a ? a.task || "" : "";
      };
      const byRank = (a, b) => shiftRank(shiftById(a.shift_id)) - shiftRank(shiftById(b.shift_id));
      // cambio aplicado (con otra persona o «Solo yo»): turno nuevo arriba, el que había antes abajo
      const top = [
        ...delta.map((s) => ({ shift_id: s.id, task: taskOf(s.id) })),
        ...real.filter(isMarkerAssignment),
      ].sort(byRank);
      const bottom = prev.map((s) => ({ shift_id: s.id, task: "" })).sort(byRank);
      // en un día de un cambio la asignación solo dice de qué iba el turno que se dio: se escribe en
      // ese turno (el de abajo), no en el Libre que quedó arriba (y no cuenta en las estadísticas)
      const nota = top.every((a) => (shiftById(a.shift_id) || {}).is_off) && top.find((a) => (a.task || "").trim());
      const abajo = bottom.find((a) => {
        const s = shiftById(a.shift_id);
        return s && !s.is_off;
      });
      if (nota && abajo) {
        abajo.task = nota.task;
        nota.task = "";
      }
      displayAssigns = [...top, ...bottom];
      franjaFrom = top.length;
    }
    const content = cellContent(date, displayAssigns, isPay, franjaFrom);
    const otherName = isSwapCell ? swapOtherName(date) : null;
    const noRecOv = isSwapCell && swapOv.noRec;
    let extra = "";
    if (isSwapCell) {
      const iconTitle = noRecOv
        ? "Cambio de turno (excepción)"
        : otherName ? `Cambio de turno con ${esc(otherName)}` : "Cambio de turno";
      if (showSwapHighlight) {
        extra += `<div class="swap-icon${isSwapApplied ? " applied" : ""}" title="${iconTitle}">&#8646;</div>`;
        if (!isSwapApplied) extra += `<span class="swap-badge">${noRecOv ? "excepción" : "pendiente"}</span>`;
      } else if (showSwapLetters && !isSwapApplied) extra += `<span class="swap-badge">${noRecOv ? "excepción" : "pendiente"}</span>`;
      if (showSwapLetters && !isSwapApplied && swapTentShifts && swapTentShifts.length) {
        let ovHtml = "";
        const side = [];
        const strip = [];
        for (const s of swapTentShifts) {
          if ((s.shift_group || "") === "asueto" || (s.shift_group || "") === "incapacidad") side.push(s);
          else strip.push(s);
        }
        for (const s of side) {
          ovHtml += `<span class="ov-side" style="background:${esc(s.color)};color:${contrastColor(s.color)}" title="Quedaría ${esc(s.name)}">${esc(s.abbr)}</span>`;
        }
        if (strip.length) {
          ovHtml += `<div class="ov-strip" title="Quedaría tras el cambio">${strip
            .map((s) => `<span style="background:${esc(s.color)};color:${contrastColor(s.color)}">${esc(s.abbr)}</span>`)
            .join("")}</div>`;
        }
        extra += ovHtml;
      }
      cell.classList.add("swap-cell");
    }
    if (isLead) extra += `<div class="lead-badge" title="Jefe de turno">&#9650;</div>`;
    if (isMeet) extra += `<div class="meet-badge" title="Día de reunión">&#9873;</div>`;
    const hasManualChange = manualSet.has(date);
    if (hasManualChange) {
      extra += `<div class="manual-change-icon" title="Día marcado como cambiado a mano">&#9888;</div>`;
      cell.classList.add("manual-change-cell");
    }
    const saldoDay = state.activePersonId ? balanceOnDate(state.activePersonId, date) : 0;
    if (saldoDay) {
      extra += `<div class="saldo-badge ${saldoDay > 0 ? "pos" : "neg"}" title="Saldo de horas: ${esc(saldoPhrase(saldoDay))}">${esc(fmtSaldo(saldoDay))}</div>`;
    }
    cell.innerHTML = content.html + extra;
    if (content.style) cell.setAttribute("style", content.style);
    let tip = content.title;
    if (isSwapCell) {
      tip = noRecOv
        ? "cambio de turno (excepción)"
        : `${isSwapApplied ? "cambio de turno aplicado" : "cambio de turno pendiente"}${otherName ? ` con ${otherName}` : ""}`;
    }
    if (isPay && !isSwapCell) tip += (tip ? " · " : "") + "Día de pago";
    if (isMeet && !isSwapCell) tip += (tip ? " · " : "") + "Día de reunión";
    if (isLead && !isSwapCell) tip += (tip ? " · " : "") + "Jefe de turno";
    if (hasManualChange && !isSwapCell) tip += (tip ? " · " : "") + "Marcado como cambiado a mano";
    if (saldoDay) tip += (tip ? " · " : "") + `Saldo: ${saldoPhrase(saldoDay)}`;
    cell.title = tip;
    cell.addEventListener("click", () => {
      if (state.clearDayMode) { clearDay(date); return; }
      if (state.manualChangeMode) { toggleManualChange(date); return; }
      if (state.swap) { handleSwapCellClick(date); return; }
      if (state.leadMode && state.section === "calendar") { handleTaskCellClick(date); return; }
      if (state.quickMode === "tasks" && state.paintTask) { handleTaskCellClick(date); return; }
      if (state.paintShiftId !== null) paint(date);
      else if (state.openDay === date) closePopover();
      else openPopover(date);
    });
    grid.appendChild(cell);
  }
  const totalCells = off + dim;
  const trail = (7 - (totalCells % 7)) % 7;
  for (let i = 1; i <= trail; i++) {
    if (!showAdj) { grid.insertAdjacentHTML("beforeend", `<div class="cell blank"></div>`); continue; }
    const date = fmtDate(info.nextY, info.nextM, i);
    grid.insertAdjacentHTML("beforeend", adjacentCell(date, nextMap.get(date) || []));
  }
  if (showAdj) loadAdjacentMonths();
}

async function clearDay(date) {
  const map = byPersonDate();
  const list = map.get(state.activePersonId)?.get(date) || [];
  for (const a of list) {
    if (isAsuetoAssignment(a)) continue;
    try { await api("DELETE", `/api/assignments/${a.id}`); } catch (e) { showMessage(e.message); return; }
  }
  await refresh();
}

async function toggleManualChange(date) {
  try {
    await api("POST", "/api/manual-changes/toggle", { person_id: state.activePersonId, date });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  await refresh();
}

function manualChangeDates() {
  return new Set(
    (state.manualChanges || [])
      .filter((m) => m.person_id === state.activePersonId)
      .map((m) => m.date)
  );
}

function renderQuickbar() {
  const bar = $("#quickBar");
  bar.classList.toggle("collapsed", state.qbCollapsed);
  bar.classList.toggle("tasks-mode", state.quickMode === "tasks");
  $("#qbVersion").textContent = state.quickMode === "tasks" ? "v3" : "v2";
  const ioMenu = bar.querySelector(".io-menu");
  ioMenu.classList.toggle("no-import", state.section === "stats");
  ioMenu.classList.toggle("stats-only", state.section === "stats");
  bar.querySelector(".io-btn").textContent = state.section === "stats" ? "Exportar imagen" : "Importar / Exportar";
  bar.querySelector(".qb-action-btns").classList.toggle("hidden", state.section !== "calendar");
  $("#qbToggle").textContent = state.qbCollapsed ? "▲" : "▼";
  const cal = state.section === "calendar";
  $("#qbEditWrap").classList.toggle("hidden", !cal);
  $("#qbSeqRow").classList.toggle("hidden", !cal || state.quickMode !== "shifts");
  $("#qbTaskSeqRow").classList.toggle("hidden", !cal || state.quickMode !== "tasks");
  $("#qbSwap").classList.toggle("on", !!state.swap);
  $("#qbManualChange").classList.toggle("on", state.manualChangeMode);
  $("#qbModeShifts").classList.toggle("on", state.quickMode === "shifts");
  $("#qbModeTasks").classList.toggle("on", state.quickMode === "tasks");
  $("#qbShifts").classList.toggle("hidden", state.quickMode !== "shifts");
  $("#qbTasks").classList.toggle("hidden", state.quickMode !== "tasks");
  $("#qbLead").classList.toggle("on", state.leadMode);
  $("#qbClearDay").classList.toggle("on", state.clearDayMode);
  const sel = $("#qbPerson");
  sel.innerHTML = "";
  for (const p of state.people) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = labelOf(p);
    if (p.id === state.activePersonId) opt.selected = true;
    sel.appendChild(opt);
  }
  const shiftsEl = $("#qbShifts");
  shiftsEl.innerHTML = "";
  const qbOrder = { mañana: 0, noche: 1, tarde: 2, asueto: 3, libre: 4, descanso: 5, incapacidad: 6, vacacion: 7, notrabajado: 8, promocion: 9 };
  const qbShifts = [...state.shifts].sort(
    (a, b) => ((qbOrder[a.shift_group || ""] ?? 9) - (qbOrder[b.shift_group || ""] ?? 9)) || (a.sort_order - b.sort_order)
  );
  for (const s of qbShifts) {
    const btn = document.createElement("button");
    btn.className = "qb-btn" + (state.paintShiftId === s.id ? " on" : "");
    btn.style.background = s.color;
    btn.style.color = contrastColor(s.color);
    btn.textContent = s.abbr;
    btn.title = `${s.name}${s.start_time ? ` (${s.start_time}–${s.end_time})` : ""}`;
    btn.addEventListener("click", () => {
      state.swap = null;
      state.leadMode = false;
      state.clearDayMode = false;
      state.manualChangeMode = false;
      state.paintShiftId = state.paintShiftId === s.id ? null : s.id;
      render();
    });
    shiftsEl.appendChild(btn);
  }
  const tasksEl = $("#qbTasks");
  tasksEl.innerHTML = "";
  const groupColor = (g) => {
    const s = state.shifts.find((x) => (x.shift_group || "") === g);
    return s ? s.color : "#888";
  };
  const searchInput = document.createElement("input");
  searchInput.type = "text";
  searchInput.className = "qb-task-search";
  searchInput.placeholder = "Buscar asignación… (Ctrl+F)";
  searchInput.value = state.taskQuery || "";
  tasksEl.appendChild(searchInput);
  const filterTasks = () => {
    const q = searchInput.value.trim().toUpperCase();
    tasksEl.querySelectorAll(".qb-task-group").forEach((span) => {
      let any = false;
      span.querySelectorAll("button").forEach((btn) => {
        const show = !q || btn.dataset.code.startsWith(q);
        btn.classList.toggle("hidden", !show);
        if (show) any = true;
      });
      span.classList.toggle("hidden", !any);
    });
  };
  searchInput.addEventListener("input", () => {
    state.taskQuery = searchInput.value;
    filterTasks();
  });
  searchInput.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      const q = searchInput.value.trim().toUpperCase();
      const match = allTaskCodes().find((c) => c.startsWith(q));
      if (match) {
        state.paintShiftId = null;
        state.paintTask = state.paintTask === match ? null : match;
      }
      state.taskQuery = "";
      render();
      e.stopPropagation();
    } else if (e.key === "Escape") {
      state.taskQuery = "";
      searchInput.value = "";
      filterTasks();
      searchInput.blur();
      e.stopPropagation();
    }
  });
  for (const grp of TASK_GROUPS_UI) {
    const color = groupColor(grp.group);
    const span = document.createElement("span");
    span.className = "qb-task-group";
    span.innerHTML = `<span class="qb-task-label">${grp.label}:</span>`;
    const shown = grp.codes.flatMap((c) => {
      const extra = TASK_EXPAND[c] || [];
      return state.paintTask === c || extra.includes(state.paintTask) ? [c, ...extra] : [c];
    });
    for (const code of shown) {
      const btn = document.createElement("button");
      btn.className = "qb-btn" + (state.paintTask === code ? " on" : "");
      btn.dataset.code = code;
      btn.style.background = color;
      btn.style.color = contrastColor(color);
      btn.textContent = code;
      btn.title = `Asignación ${code} (${grp.label})`;
      btn.addEventListener("click", () => {
        state.swap = null;
        state.suggestions = [];
        state.paintShiftId = null;
        state.clearDayMode = false;
        state.manualChangeMode = false;
        state.paintTask = state.paintTask === code ? null : code;
        render();
      });
      span.appendChild(btn);
      // al desplegar, la barra se mueve hasta la asignación elegida para verla con sus variantes
      if (state.paintTask === code) requestAnimationFrame(() => btn.scrollIntoView({ block: "nearest", inline: "center" }));
    }
    tasksEl.appendChild(span);
  }
  filterTasks();
  $("#seqStart").value = state.seqStart;
  $("#taskSeqStart").value = state.taskSeqStart;
  syncQuickbarWidth();
}

// En modo Asignaciones la isla usa el ancho que tendría en modo Turnos (sus filas ya pasan de línea).
// Por debajo de 1201px la barra ya ocupa todo el ancho, así que no hace falta.
function syncQuickbarWidth() {
  const bar = $("#quickBar");
  bar.style.width = "";
  if (state.quickMode !== "tasks" || state.qbCollapsed || !window.matchMedia("(min-width: 1201px)").matches) return;
  const swap = [
    [$("#qbShifts"), false], [$("#qbTasks"), true],
    [$("#qbSeqRow"), state.section !== "calendar"], [$("#qbTaskSeqRow"), true],
  ];
  const saved = swap.map(([el]) => el.classList.contains("hidden"));
  const segs = [$("#qbModeShifts"), $("#qbModeTasks")];
  const measure = (shiftsLook) => {
    bar.classList.toggle("tasks-mode", !shiftsLook);
    swap.forEach(([el, hide], i) => el.classList.toggle("hidden", shiftsLook ? hide : saved[i]));
    segs[0].classList.toggle("on", shiftsLook);
    segs[1].classList.toggle("on", !shiftsLook);
  };
  measure(true);
  const width = bar.getBoundingClientRect().width;
  measure(false);
  bar.style.width = `${width}px`;
}

async function handleTaskCellClick(date) {
  if (state.leadMode) {
    try {
      await api("POST", "/api/assignments/togglelead", {
        person_id: state.activePersonId,
        date,
        group: state.paintTask ? taskGroupOf(state.paintTask) : null,
        year: state.view.year,
        month: state.view.month,
      });
    } catch (e) {
      showMessage(e.message);
    }
  } else if (state.paintTask) {
    const code = state.paintTask.toUpperCase();
    const mineNow = (byPersonDate().get(state.activePersonId)?.get(date) || []).some((a) => String(a.task || "").toUpperCase() === code);
    if (!mineNow && !REPEATABLE_TASKS.has(code)) {
      const others = taskHolders(date, code, state.activePersonId);
      if (others.length) {
        const ok = await confirmDialog(`${code} ya la tiene ${others.join(", ")} ese día.\n\n¿Ponerla también a esta persona?`);
        if (!ok) return;
      }
    }
    try {
      await api("POST", "/api/assignments/settask", {
        person_id: state.activePersonId,
        date,
        task: state.paintTask,
        year: state.view.year,
        month: state.view.month,
      });
    } catch (e) {
      showMessage(e.message);
    }
  }
  await refresh();
}

async function paint(date) {
  const shiftId = state.paintShiftId === "clear" ? null : state.paintShiftId;
  const body = { person_id: state.activePersonId, date, shift_id: shiftId };
  const shift = shiftId == null ? null : shiftById(shiftId);
  if (shift && (shift.shift_group || "") === "asueto" && !dateHasAsueto(date)) {
    const kind = await askAsuetoKind(); // quitarlo no pregunta; ponerlo sí
    if (!kind) return;
    body.kind = kind;
  }
  try {
    await api("POST", "/api/assignments/set", body);
  } catch (e) {
    showMessage(e.message);
  }
  await refresh();
}

async function refresh() {
  try { await fetchState(); } catch (e) { showMessage(e.message); }
  if (state.section === "stats") {
    try { await fetchStats(); } catch (e) { showMessage(e.message); }
    render();
  }
}

function classifySequence(text) {
  const tokens = text.split(/[\s,]+/).filter(Boolean).map((t) => t.toUpperCase());
  if (!tokens.length) return "shifts";
  const abbrs = new Set(state.shifts.map((s) => (s.abbr || "").toUpperCase()));
  const codes = new Set(allTaskCodes().map((c) => c.toUpperCase()));
  let taskHits = 0;
  for (const t of tokens) {
    if (codes.has(t) && !abbrs.has(t)) taskHits++;
  }
  return taskHits * 2 > tokens.length ? "tasks" : "shifts";
}

async function applySequence() {
  state.swap = null;
  state.suggestions = [];
  const text = $("#seqText").value.trim();
  if (!text) return;
  if (classifySequence(text) === "tasks") {
    $("#seqText").value = "";
    $("#taskSeqText").value = text;
    state.quickMode = "tasks";
    await applyTaskSequence();
    return;
  }
  const tokens = text.split(/[\s,]+/).filter((t) => t !== "");
  if (!tokens.length) return;
  try {
    await api("POST", "/api/assignments/sequence", {
      person_id: state.activePersonId,
      start_date: $("#seqStart").value,
      tokens,
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  $("#seqText").value = "";
  state.paintShiftId = null;
  await refresh();
}

async function flushSeq() {
  const v = $("#seqText").value.trim();
  if (v) await applySequence();
  const t = $("#taskSeqText").value.trim();
  if (t) await applyTaskSequence();
}

async function applyTaskSequence() {
  state.swap = null;
  state.suggestions = [];
  const text = $("#taskSeqText").value.trim();
  if (!text) return;
  const tokens = text.split(/[\s,]+/).filter((t) => t !== "");
  if (!tokens.length) return;
  try {
    await api("POST", "/api/assignments/task_sequence", {
      person_id: state.activePersonId,
      start_date: $("#taskSeqStart").value,
      tokens,
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  $("#taskSeqText").value = "";
  await refresh();
}

async function goToMonth(y, m) {
  await flushSeq();
  state.view.year = y;
  state.view.month = m;
  state.statsLimit = 10;
  state.seqStart = fmtDate(y, m, 1);
  state.taskSeqStart = fmtDate(y, m, 1);
  try { localStorage.setItem("shifter_view", `${y}-${pad(m)}`); } catch (e) {}
  await refresh();
}

function popoverRows(date, map) {
  const rows = [];
  // quien ese mes solo tiene asuetos pintados no es del equipo ese mes: no sale en la lista
  const ym = date.slice(0, 7);
  const enElMes = new Set(
    state.assignments
      .filter((a) => a.date.startsWith(ym) && !["asueto", "notrabajado"].includes((shiftById(a.shift_id) || {}).shift_group || ""))
      .map((a) => a.person_id),
  );
  for (const p of state.people) {
    if (!enElMes.has(p.id)) continue;
    for (const a of map.get(p.id)?.get(date) || []) {
      const s = shiftById(a.shift_id);
      rows.push({ person: p, assignment: a, shift: s });
    }
  }
  rows.sort((x, y) => {
    const sm = (r) => {
      const s = r.shift;
      const st = r.assignment.custom_start || (s ? s.start_time : null);
      return st ? toMin(st) : 9999;
    };
    const diff = sm(x) - sm(y);
    if (diff !== 0) return diff;
    const so = (r) => (r.shift ? r.shift.sort_order : 999);
    if (so(x) !== so(y)) return so(x) - so(y);
    return displayName(x.person).localeCompare(displayName(y.person));
  });
  return rows;
}

function openPopover(date) {
  state.openDay = date;
  render();
  const pop = $("#dayPop");
  if (pop) {
    if (!pop.dataset.kb) {
      pop.dataset.kb = "1";
      pop.addEventListener("keydown", (e) => {
        const lines = [...pop.querySelectorAll(".person-line[data-aid]")];
        if (!lines.length) return;
        if (e.key === "ArrowDown" || e.key === "ArrowUp") {
          const tag = (document.activeElement && document.activeElement.tagName) || "";
          if (tag === "INPUT" || tag === "SELECT") return;
          e.preventDefault();
          e.stopPropagation();
          const cur = lines.findIndex((l) => l.classList.contains("pop-hl"));
          let next;
          if (cur === -1) next = e.key === "ArrowDown" ? 0 : lines.length - 1;
          else next = e.key === "ArrowDown" ? (cur + 1) % lines.length : (cur - 1 + lines.length) % lines.length;
          lines.forEach((l) => l.classList.remove("pop-hl"));
          lines[next].classList.add("pop-hl");
          lines[next].scrollIntoView({ block: "nearest" });
        } else if (e.key === "Enter") {
          const hl = pop.querySelector(".person-line.pop-hl");
          if (hl) {
            e.preventDefault();
            e.stopPropagation();
            editAssignment(Number(hl.dataset.aid));
          }
        }
      });
    }
    pop.focus({ preventScroll: true });
  }
}

function closePopover() {
  state.openDay = null;
  render();
}

function renderPopover() {
  const pop = $("#dayPop");
  if (!state.openDay || state.section !== "calendar") { pop.classList.add("hidden"); return; }
  pop.classList.remove("hidden");
  const date = state.openDay;
  const map = byPersonDate();
  const rows = popoverRows(date, map);
  const [y, m, d] = date.split("-").map(Number);
  const off = firstWeekdayOffset();
  const wom = weekOfMonth(d, off);
  $("#popTitle").textContent = `${d} de ${MONTHS[m - 1].toLowerCase()} de ${y}`;
  $("#popSub").textContent = `Semana ${wom} del mes`;
  let html = "";
  if (!rows.length) html += `<div class="empty-note">Sin asignaciones este día.</div>`;
  let maxName = 4;
  for (const row of rows) maxName = Math.max(maxName, displayName(row.person).length);
  const popBody = $("#popBody");
  popBody.style.setProperty("--name-col", `${maxName + 2}ch`);
  const groups = [];
  const groupMap = new Map();
  for (const row of rows) {
    const key = row.shift ? row.shift.id : "none";
    if (!groupMap.has(key)) {
      const g = { shift: row.shift, rows: [] };
      groupMap.set(key, g);
      groups.push(g);
    }
    groupMap.get(key).rows.push(row);
  }
  const incapShift = state.shifts.find((s) => (s.shift_group || "") === "incapacidad");
  const incapColor = incapShift ? incapShift.color : "#94a3b8";
  const hasIncap = (row) => (map.get(row.person.id)?.get(date) || []).some(isIncapAssignment);
  const permisoShift = state.shifts.find((s) => (s.shift_group || "") === "permiso");
  const permisoColor = permisoShift ? permisoShift.color : "#f59e0b";
  const hasPermiso = (row) => (map.get(row.person.id)?.get(date) || []).some((a) => {
    const s = shiftById(a.shift_id);
    return s && (s.shift_group || "") === "permiso";
  });
  const visibleGroups = groups.filter((g) => !g.shift || !["libre", "asueto", "vacacion", "notrabajado", "promocion", "permiso"].includes(g.shift.shift_group || ""));
  const descansoGroup = visibleGroups.find((g) => g.shift && (g.shift.shift_group || "") === "descanso");
  if (!visibleGroups.length) html = `<div class="empty-note">Sin asignaciones este día.</div>`;
  const rowHtml = (row, color, workable) => {
    const nameCell = `<span class="pname">${esc(displayName(row.person))}${row.person.is_primary ? " ★" : ""}${row.assignment.is_lead ? ' <span class="lead-mark" title="Jefe de turno">&#9650;</span>' : ""}</span>`;
    const dot = workable && hasIncap(row)
      ? `<span class="incap-dot" style="background:${esc(incapColor)}" title="Incapacidad"></span>`
      : "";
    const pdot = hasPermiso(row)
      ? `<span class="permiso-dot" style="background:${esc(permisoColor)}" title="Estaba de permiso">P</span>`
      : "";
    const dots = dot || pdot;
    return `
        <div class="person-line" data-aid="${row.assignment.id}" onclick="editAssignment(${row.assignment.id})">
          <span class="emoji">${esc(row.person.emoji || "")}</span>
          ${nameCell}
          <span class="task-text" style="color:${esc(color)}">${dots}${dots ? `<span class="task-label">${esc(row.assignment.task || "—")}</span>` : esc(row.assignment.task || "—")}</span>
          <span class="card-btns">
            <button title="Editar" onclick="event.stopPropagation(); editAssignment(${row.assignment.id})">&#9998;</button>
            <button class="del" title="Borrar" onclick="event.stopPropagation(); deleteAssignment(${row.assignment.id})">&#10005;</button>
          </span>
        </div>`;
  };
  if (descansoGroup) {
    const s = descansoGroup.shift;
    html += `
      <details class="descanso-details">
        <summary>${esc(`${s.abbr} - ${s.name}`)} (${descansoGroup.rows.length})</summary>
        <div class="shift-group">
          <div class="shift-group-line" style="background:${esc(s.color)}"></div>
          ${descansoGroup.rows.map((row) => rowHtml(row, s.color, false)).join("")}
        </div>
      </details>`;
  }
  for (const g of visibleGroups) {
    if (g === descansoGroup) continue;
    const s = g.shift;
    const color = s ? s.color : "#888";
    const isIncapGroup = s && (s.shift_group || "") === "incapacidad";
    const workable = s && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
    html += `
      <div class="shift-group">
        <div class="shift-group-head">${isIncapGroup ? esc(s.name) : esc(s ? `${s.abbr} - ${s.name}` : "Sin turno")}</div>
        <div class="shift-group-line" style="background:${esc(color)}"></div>`;
    for (const row of g.rows) {
      if (isIncapGroup) {
        const nameCell = `<span class="pname">${esc(displayName(row.person))}${row.person.is_primary ? " ★" : ""}${row.assignment.is_lead ? ' <span class="lead-mark" title="Jefe de turno">&#9650;</span>' : ""}</span>`;
        html += `
          <div class="person-line incap-line">
            <span class="emoji">${esc(row.person.emoji || "")}</span>
            ${nameCell}
            <span class="card-btns">
              <button class="del" title="Quitar incapacidad" onclick="event.stopPropagation(); deleteAssignment(${row.assignment.id})">&#10005;</button>
            </span>
          </div>`;
        continue;
      }
      html += rowHtml(row, color, workable);
    }
    html += `</div>`;
  }
  const peopleOptions = state.people
    .map((p) => `<option value="${p.id}" ${p.id === state.activePersonId ? "selected" : ""}>${esc(labelOf(p))}</option>`)
    .join("");
  const shiftOptions = state.shifts.map((s) => `<option value="${s.id}">${esc(s.name)}</option>`).join("");
  html += `
    <div class="add-row">
      <select id="popAddPerson">${peopleOptions}</select>
      <select id="popAddShift">${shiftOptions}</select>
      <span class="task-wrap-rel">
        <input type="text" id="popAddTask" placeholder="Asignación (qué hace)">
        <div id="popTaskSug" class="task-sug hidden"></div>
      </span>
      <button class="btn primary" onclick="addAssignment('${date}')">Añadir</button>
    </div>`;
  popBody.innerHTML = html;
  const personSel = $("#popAddPerson");
  const shiftSel = $("#popAddShift");
  const taskInput = $("#popAddTask");
  if (personSel) personSel.addEventListener("change", () => taskInput.focus());
  if (shiftSel) shiftSel.addEventListener("change", () => taskInput.focus());
  if (taskInput) {
    const sugBox = $("#popTaskSug");
    const codes = allTaskCodes();
    const renderSug = () => {
      const q = taskInput.value.trim().toUpperCase();
      const matches = q ? codes.filter((c) => c.startsWith(q)).slice(0, 8) : [];
      sugBox.innerHTML = "";
      if (!matches.length) { sugBox.classList.add("hidden"); return; }
      matches.forEach((code, i) => {
        const b = document.createElement("button");
        b.type = "button";
        b.textContent = code;
        if (i === 0) b.classList.add("hl");
        b.addEventListener("mousedown", (e) => {
          e.preventDefault();
          taskInput.value = code;
          sugBox.classList.add("hidden");
          taskInput.focus();
        });
        sugBox.appendChild(b);
      });
      sugBox.classList.remove("hidden");
    };
    taskInput.addEventListener("input", renderSug);
    taskInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        const first = sugBox.querySelector("button");
        if (first) taskInput.value = first.textContent;
        sugBox.classList.add("hidden");
        addAssignment(date);
      } else if (e.key === "Escape") {
        sugBox.classList.add("hidden");
        e.stopPropagation();
      } else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        const btns = [...sugBox.querySelectorAll("button")];
        if (btns.length) {
          e.preventDefault();
          const cur = btns.findIndex((b) => b.classList.contains("hl"));
          const next = e.key === "ArrowDown" ? (cur + 1) % btns.length : (cur - 1 + btns.length) % btns.length;
          btns.forEach((b) => b.classList.remove("hl"));
          btns[next].classList.add("hl");
        }
      }
    });
  }
  positionPopover();
}

function positionPopover() {
  const pop = $("#dayPop");
  const cell = document.querySelector(`.cell[data-date="${state.openDay}"]`);
  if (!cell) return;
  const rect = cell.getBoundingClientRect();
  const pw = pop.offsetWidth;
  const ph = pop.offsetHeight;
  let left = rect.left;
  if (left + pw > window.innerWidth - 10) left = Math.max(10, window.innerWidth - pw - 10);
  let top = rect.bottom + 10;
  if (top + ph > window.innerHeight - 10) top = Math.max(10, rect.top - ph - 10);
  pop.style.left = `${left}px`;
  pop.style.top = `${top}px`;
}

function extraTaskMenu(btn, assignmentId) {
  document.querySelectorAll(".extra-menu").forEach((m) => m.remove());
  const a = state.assignments.find((x) => x.id === assignmentId);
  if (!a) return;
  const codes = allTaskCodes();
  const current = (a.task || "").split("/").map((t) => t.trim()).filter(Boolean);
  const menu = document.createElement("div");
  menu.className = "extra-menu menu-dropdown";
  codes.forEach((code) => {
    const b = document.createElement("button");
    b.className = "menu-item";
    const on = current.includes(code);
    b.textContent = `${code}${on ? " ✓" : ""}`;
    b.addEventListener("click", () => {
      const next = on ? current.filter((c) => c !== code) : [...current, code];
      api("PUT", `/api/assignments/${assignmentId}`, { task: next.join("/") })
        .then(refresh)
        .catch((e) => showMessage(e.message));
      menu.remove();
    });
    menu.appendChild(b);
  });
  btn.parentElement.appendChild(menu);
}

async function addAssignment(date) {  const personId = Number($("#popAddPerson").value);
  const shiftId = Number($("#popAddShift").value);
  const task = normalizeTask($("#popAddTask").value.trim());
  try {
    await api("POST", "/api/assignments", { person_id: personId, date, shift_id: shiftId, task });
  } catch (e) {
    showMessage(e.message);
  }
  await refresh();
  if (state.openDay === date) {
    const t = $("#popAddTask");
    if (t) t.focus();
  }
}

async function editAssignment(id) {
  const a = state.assignments.find((x) => x.id === id);
  if (!a) return;
  const s = shiftById(a.shift_id);
  const shiftOptions = state.shifts
    .map((x) => `<option value="${x.id}" ${x.id === a.shift_id ? "selected" : ""}>${esc(x.name)}</option>`)
    .join("");
  const person = personById(a.person_id);
  openModal("Editar asignación", `
    <div class="form">
      <label>Persona
        <input type="text" value="${esc(person ? `${person.name}${person.nick && person.nick !== person.name ? ` (${person.nick})` : ""}` : "")}" disabled>
      </label>
      <label>Fecha
        <input type="text" value="${esc(a.date)}" disabled>
      </label>
      <label>Turno
        <select id="fShift">${shiftOptions}</select>
      </label>
      <label>Asignación (qué hace)
        <span class="task-wrap-rel">
          <input type="text" id="fTask" value="${esc(a.task)}" autocomplete="off">
          <div id="fTaskSug" class="task-sug hidden"></div>
        </span>
      </label>
      <label class="check"><input type="checkbox" id="fLead" ${a.is_lead ? "checked" : ""}> Jefe de turno &#9650;</label>
      <div class="row">
        <label>Inicio personalizado (opcional)
          <input type="time" id="fStart" value="${esc(a.custom_start || (s ? s.start_time || "" : ""))}">
        </label>
        <label>Fin personalizado (opcional)
          <input type="time" id="fEnd" value="${esc(a.custom_end || (s ? s.end_time || "" : ""))}">
        </label>
      </div>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="saveAssignment(${id})">Guardar</button>
      </div>
    </div>`);
  const taskInput = $("#fTask");
  if (!taskInput) return;
  taskInput.focus();
  const sugBox = $("#fTaskSug");
  const group = s ? (s.shift_group || "") : "";
  const used = new Set();
  for (const x of (byPersonDate().get(a.person_id) || new Map()).get(a.date) || []) {
    for (const c of (x.task || "").split("/")) {
      const t = mergedCode(c.trim().toUpperCase());
      if (t) used.add(t);
    }
  }
  const uiGroup = TASK_GROUPS_UI.filter((g) => g.group === group);
  const mainCodes = uiGroup.length ? uiGroup[0].codes.flatMap((c) => [c, ...(TASK_EXPAND[c] || [])]) : [];
  const base = mainCodes.filter((c) => !used.has(c));
  const renderSug = () => {
    const q = taskInput.value.trim().toUpperCase();
    const matches = base.filter((c) => !q || c.startsWith(q)).slice(0, 8);
    sugBox.innerHTML = "";
    if (!matches.length) { sugBox.classList.add("hidden"); return; }
    matches.forEach((code, i) => {
      const b = document.createElement("button");
      b.type = "button";
      b.textContent = code;
      if (i === 0) b.classList.add("hl");
      b.addEventListener("mousedown", (e) => {
        e.preventDefault();
        taskInput.value = code;
        sugBox.classList.add("hidden");
        taskInput.focus();
      });
      sugBox.appendChild(b);
    });
    sugBox.classList.remove("hidden");
  };
  taskInput.addEventListener("focus", renderSug);
  taskInput.addEventListener("input", renderSug);
  taskInput.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      const hl = sugBox.querySelector("button.hl");
      if (hl) taskInput.value = hl.textContent;
      sugBox.classList.add("hidden");
      saveAssignment(id);
    } else if (e.key === "Escape") {
      sugBox.classList.add("hidden");
      e.stopPropagation();
    } else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      const btns = [...sugBox.querySelectorAll("button")];
      if (btns.length) {
        e.preventDefault();
        const cur = btns.findIndex((b) => b.classList.contains("hl"));
        const next = e.key === "ArrowDown" ? (cur + 1) % btns.length : (cur - 1 + btns.length) % btns.length;
        btns.forEach((b) => b.classList.remove("hl"));
        btns[next].classList.add("hl");
      }
    }
  });
  renderSug();
}

async function saveAssignment(id) {
  try {
    await api("PUT", `/api/assignments/${id}`, {
      shift_id: Number($("#fShift").value),
      task: normalizeTask($("#fTask").value.trim()),
      custom_start: $("#fStart").value || null,
      custom_end: $("#fEnd").value || null,
      is_lead: $("#fLead").checked,
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function deleteAssignment(id) {
  const ok = await confirmDialog("¿Borrar esta asignación?");
  if (!ok) return;
  try { await api("DELETE", `/api/assignments/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
}

function hslToHex(h, s, l) {
  s /= 100;
  l /= 100;
  const k = (n) => (n + h / 30) % 12;
  const a = s * Math.min(l, 1 - l);
  const f = (n) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  const toHex = (x) => Math.round(255 * x).toString(16).padStart(2, "0");
  return `#${toHex(f(0))}${toHex(f(8))}${toHex(f(4))}`;
}

function randomColor() {
  const h = Math.floor(Math.random() * 360);
  const s = 45 + Math.floor(Math.random() * 40);
  const l = 42 + Math.floor(Math.random() * 22);
  return hslToHex(h, s, l);
}

/** Color para alguien nuevo: uno de la paleta que no tenga nadie, al azar; si están todos, otro al azar. */
function freePersonColor() {
  const usados = new Set((state.people || []).map((p) => String(p.color || "").toLowerCase()));
  const libres = PERSON_PALETTE.filter((c) => !usados.has(c.toLowerCase()));
  if (libres.length) return libres[Math.floor(Math.random() * libres.length)];
  for (let i = 0; i < 20; i++) {
    const c = randomColor();
    if (!usados.has(c.toLowerCase())) return c;
  }
  return randomColor();
}

window.setRandomPersonColor = () => {
  const el = $("#fColor");
  if (el) el.value = freePersonColor();
};

window.setDefaultPersonColor = () => {
  const el = $("#fColor");
  if (el) el.value = "#4da3ff";
};

function editPerson(id) {
  const p = personById(id);
  if (!p) return;
  openModal("Editar persona", `
    <div class="form">
      <div class="row">
        <label>Nombre real
          <input type="text" id="fName" value="${esc(p.name)}">
        </label>
        <label>Apodo
          <input type="text" id="fNick" value="${esc(p.nick || "")}" maxlength="24" placeholder="Ej: Bruja">
        </label>
      </div>
      <div class="row">
        <label style="max-width:90px">Emoji
          <input type="text" id="fEmoji" value="${esc(p.emoji || "")}" maxlength="8" placeholder="😀">
        </label>
        <label>Color
          <div class="color-picker">
            <input type="color" id="fColor" value="${esc(p.color)}">
            <button class="btn small" title="Color aleatorio" onclick="event.preventDefault(); setRandomPersonColor()">&#127922;</button>
            <button class="btn small" title="Color por defecto" onclick="event.preventDefault(); setDefaultPersonColor()">Por defecto</button>
          </div>
        </label>
      </div>
      ${userFieldsHtml(p)}
      <label class="check"><input type="checkbox" id="fPrimary" ${p.is_primary ? "checked" : ""}> Cuenta principal</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="savePerson(${id})">Guardar</button>
      </div>
    </div>`);
}

// Ficha de usuario (tabla users, 1:1 con people).
function userFieldsHtml(p) {
  return `
      <details class="user-card" ${p.phone || p.email || p.telegram || p.employee_no || p.hired_on || p.notes ? "open" : ""}>
        <summary>Ficha de usuario</summary>
        <div class="row">
          <label>Teléfono <input type="tel" id="uPhone" maxlength="40" value="${esc(p.phone || "")}"></label>
          <label>Email <input type="email" id="uEmail" maxlength="120" value="${esc(p.email || "")}"></label>
        </div>
        <div class="row">
          <label>Telegram <input type="text" id="uTelegram" maxlength="60" placeholder="@usuario" value="${esc(p.telegram || "")}"></label>
          <label>Nº empleado <input type="text" id="uEmployee" maxlength="40" value="${esc(p.employee_no || "")}"></label>
        </div>
        <div class="row">
          <label>Fecha de alta <input type="date" id="uHired" value="${esc(p.hired_on || "")}"></label>
        </div>
        <label>Notas <textarea id="uNotes" rows="3" maxlength="1000">${esc(p.notes || "")}</textarea></label>
      </details>`;
}

function userFieldsPayload() {
  return {
    phone: $("#uPhone").value.trim(),
    email: $("#uEmail").value.trim(),
    telegram: $("#uTelegram").value.trim(),
    employee_no: $("#uEmployee").value.trim(),
    hired_on: $("#uHired").value,
    notes: $("#uNotes").value.trim(),
  };
}

async function savePerson(id) {
  try {
    await api("PUT", `/api/people/${id}`, {
      name: $("#fName").value.trim(),
      color: $("#fColor").value,
      is_primary: $("#fPrimary").checked,
      emoji: $("#fEmoji").value.trim(),
      nick: $("#fNick").value.trim(),
      ...userFieldsPayload(),
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function deletePerson(id) {
  const p = personById(id);
  const ok = await confirmDialog(`¿Borrar a ${p ? p.name : ""}?\n\nSe borran sus días y su saldo. Sus cambios de turno se conservan con su nombre (también son de la otra persona).`);
  if (!ok) return;
  try { await api("DELETE", `/api/people/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
}

async function togglePin(id) {
  try { await api("POST", `/api/people/${id}/pin`); } catch (e) { showMessage(e.message); }
  await refresh();
}

async function reorderPin(fromId, toId) {
  const pinnedIds = [...state.people]
    .filter((p) => p.pinned && !p.is_primary)
    .sort((a, b) => (a.pin_order || 0) - (b.pin_order || 0))
    .map((p) => p.id);
  const fromIdx = pinnedIds.indexOf(fromId);
  const toIdx = pinnedIds.indexOf(toId);
  if (fromIdx < 0 || toIdx < 0 || fromIdx === toIdx) return;
  pinnedIds.splice(fromIdx, 1);
  pinnedIds.splice(toIdx, 0, fromId);
  try { await api("POST", "/api/people/reorder", { ids: pinnedIds }); } catch (e) { showMessage(e.message); }
  await refresh();
}

function addPersonModal() {
  const c = freePersonColor();
  openModal("Añadir persona", `
    <div class="form">
      <div class="row">
        <label>Nombre real
          <input type="text" id="fName">
        </label>
        <label>Apodo
          <input type="text" id="fNick" maxlength="24" placeholder="Ej: Bruja">
        </label>
      </div>
      <div class="row">
        <label style="max-width:90px">Emoji
          <input type="text" id="fEmoji" maxlength="8" placeholder="😀">
        </label>
        <label>Color (aleatorio)
          <div class="color-picker">
            <input type="color" id="fColor" value="${c}">
            <button class="btn small" title="Otro color aleatorio" onclick="event.preventDefault(); setRandomPersonColor()">&#127922;</button>
            <button class="btn small" onclick="event.preventDefault(); setDefaultPersonColor()">Por defecto</button>
          </div>
        </label>
      </div>
      ${userFieldsHtml({})}
      <label class="check"><input type="checkbox" id="fPrimary"> Cuenta principal</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="createPerson()">Añadir</button>
      </div>
    </div>`);
  requestAnimationFrame(() => {
    const el = $("#fName");
    if (el) el.focus();
  });
}

async function createPerson() {
  try {
    await api("POST", "/api/people", {
      name: $("#fName").value.trim(),
      color: $("#fColor").value,
      is_primary: $("#fPrimary").checked,
      emoji: $("#fEmoji").value.trim(),
      nick: $("#fNick").value.trim(),
      ...userFieldsPayload(),
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

function editShift(id) {
  const s = shiftById(id);
  if (!s) return;
  // Solo se cambia el nombre: el turno sigue siendo el mismo para todas sus asignaciones (no se puede borrar).
  openModal("Cambiar nombre del turno", `
    <div class="form">
      <div class="row">
        <label>Nombre
          <input type="text" id="fName" value="${esc(s.name)}">
        </label>
        <label style="max-width:80px">Abrev.
          <input type="text" value="${esc(s.abbr)}" disabled>
        </label>
      </div>
      <p class="muted">${esc(s.start_time && s.end_time ? `${s.start_time}–${s.end_time}` : "Sin horario")} · los turnos no se pueden borrar ni cambiar de letra, color u horario; sus días siguen igual.</p>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="saveShift(${id})">Guardar</button>
      </div>
    </div>`);
}

async function saveShift(id) {
  try {
    await api("PUT", `/api/shifts/${id}`, { name: $("#fName").value.trim() });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

/** Opciones → Copias de seguridad: lista de copias diarias, crear una ahora y volver a una. */
async function openBackups() {
  let d;
  try { d = await api("GET", "/api/backups"); } catch (e) { showMessage(e.message); return; }
  const fmt = (t) => new Date(t * 1000).toLocaleString("es-ES", { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
  const rows = d.backups.map((b) => `
    <div class="backup-row">
      <span><strong>${esc(fmt(b.mtime))}</strong> <span class="muted">· ${esc(b.kind)} · ${Math.round(b.size / 1024)} KB</span></span>
      <button class="btn small" onclick="restoreBackup(${jsArg(b.name)}, ${jsArg(fmt(b.mtime))})">Restaurar</button>
    </div>`).join("");
  openModal("Copias de seguridad", `
    <div class="form">
      <p class="muted">Una copia automática cada ${d.every_hours} h (se guardan las últimas ${d.keep}) en web\\data\\backups. Restaurar guarda antes una copia del estado actual, así que se puede deshacer.</p>
      <div class="btn-row"><button class="btn primary" onclick="createBackup()">Hacer una copia ahora</button></div>
      <div class="backup-list">${rows || '<div class="empty-note">Aún no hay copias.</div>'}</div>
    </div>`);
}

async function createBackup() {
  try { await api("POST", "/api/backups"); } catch (e) { showMessage(e.message); return; }
  await openBackups();
}

async function restoreBackup(name, label) {
  const ok = await confirmDialog(`¿Volver a la copia del ${label}?\n\nTodo (personas, turnos, días, cambios y saldo) quedará como estaba entonces. Antes se guarda una copia de cómo está ahora.`);
  if (!ok) return;
  try { await api("POST", `/api/backups/${encodeURIComponent(name)}/restore`); } catch (e) { showMessage(e.message); return; }
  closeModal();
  await refresh();
  showMessage(`Restaurada la copia del ${label}.`);
}
window.openBackups = openBackups;
window.createBackup = createBackup;
window.restoreBackup = restoreBackup;

function deleteShift() {
  showMessage("Los turnos no se pueden borrar: solo se puede cambiar su nombre.");
}

function addShiftModal() {
  openModal("Añadir turno", `
    <div class="form">
      <div class="row">
        <label>Nombre
          <input type="text" id="fName">
        </label>
        <label style="max-width:80px">Abrev.
          <input type="text" id="fAbbr" maxlength="2">
        </label>
      </div>
      <label>Color
        <div class="color-picker"><input type="color" id="fColor" value="#4da3ff"></div>
      </label>
      <div class="row">
        <label>Inicio
          <input type="time" id="fStart">
        </label>
        <label>Fin
          <input type="time" id="fEnd">
        </label>
      </div>
      <label class="check"><input type="checkbox" id="fOff"> Día libre (sin horario)</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="createShift()">Añadir</button>
      </div>
    </div>`);
}

async function createShift() {
  try {
    await api("POST", "/api/shifts", {
      name: $("#fName").value.trim(),
      abbr: $("#fAbbr").value.trim(),
      color: $("#fColor").value,
      start_time: $("#fStart").value || null,
      end_time: $("#fEnd").value || null,
      is_off: $("#fOff").checked,
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

function openSettings() {
  const s = state.settings;
  openModal("Opciones", `
    <div class="form">
      <div class="set-grid">
        <section class="set-section">
          <h4 class="set-title">Apariencia</h4>
          <label>Tema
            <select id="fTheme">
              <option value="dark" ${s.theme === "dark" ? "selected" : ""}>Oscuro</option>
              <option value="light" ${s.theme === "light" ? "selected" : ""}>Claro</option>
            </select>
          </label>
          <div class="row">
            <label>Contorno fin de semana
              <div class="color-picker"><input type="color" id="fWeekendBorder" value="${esc(s.weekend_border_color || "#f1c40f")}"></div>
            </label>
            <label>Letras Sáb/Dom
              <div class="color-picker"><input type="color" id="fWeekendLetter" value="${esc(s.weekend_letter_color || "#e74c3c")}"></div>
            </label>
          </div>
        </section>
        <section class="set-section">
          <h4 class="set-title">Calendario</h4>
          <label>Primer día de la semana
            <select id="fFirstDay">
              <option value="monday" ${s.first_day === "monday" ? "selected" : ""}>Lunes</option>
              <option value="sunday" ${s.first_day === "sunday" ? "selected" : ""}>Domingo</option>
            </select>
          </label>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fWeek" ${s.show_week_of_month !== "0" ? "checked" : ""}> Semana del mes</label>
            <label class="check"><input type="checkbox" id="fWeekHours" ${s.show_week_hours !== "0" ? "checked" : ""}> Horas de la semana</label>
            <label class="check"><input type="checkbox" id="fWeekend" ${s.highlight_weekends !== "0" ? "checked" : ""}> Resaltar fines de semana</label>
            <label class="check"><input type="checkbox" id="fAdjacent" ${s.show_adjacent_days !== "0" ? "checked" : ""}> Días del mes anterior/siguiente</label>
          </div>
        </section>
        <section class="set-section">
          <h4 class="set-title">Fechas especiales</h4>
          <div class="row">
            <label>Día de pago por defecto (todos los meses)
              <input type="number" id="fPayDay" value="${esc(s.pay_day || "22")}" min="0" max="31">
            </label>
            <label>Día de reunión (0 = auto)
              <input type="number" id="fMeetDay" value="${esc(s.meeting_day || "0")}" min="0" max="31">
            </label>
          </div>
          <label>Objetivo de horas semanales
            <input type="number" id="fTarget" value="${esc(s.weekly_hours_target || "40")}" min="0">
          </label>
          <label>Asuetos nacionales (se ponen solos todos los años)</label>
          <div class="chips" id="fNatDays"></div>
          <div class="row">
            <input type="date" id="fNatNew">
            <button class="btn" type="button" onclick="addNationalDay()">Añadir</button>
          </div>
          <p class="muted">Se guarda el día y el mes: cada año que abras, esos días salen ya como asueto para todo el equipo. Quitar uno de la lista no borra los asuetos que ya están puestos.</p>
        </section>
        <section class="set-section">
          <h4 class="set-title">Cambios de turno</h4>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fMtAsk" ${s.mt_ask === "1" ? "checked" : ""}> Preguntar siempre al interpretar un MT</label>
            <label class="check"><input type="checkbox" id="fSwapLetters" ${s.swap_overlay_letters !== "0" ? "checked" : ""}> Mostrar letra tentativa en cambios pendientes</label>
            <label class="check"><input type="checkbox" id="fSwapHighlight" ${s.swap_highlight_cells !== "0" ? "checked" : ""}> Resaltar celdas con cambio pendiente</label>
          </div>
        </section>
        <section class="set-section">
          <h4 class="set-title">Copias de seguridad</h4>
          <p class="muted">Se guarda una copia de todo cada 24 h (las últimas 30). Puedes volver a cualquiera.</p>
          <button class="btn" type="button" onclick="openBackups()">Ver copias y restaurar…</button>
        </section>
        <section class="set-section">
          <h4 class="set-title">Avanzado</h4>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fStatsV2" ${s.stats_v2 === "1" ? "checked" : ""}> Nuevas estadísticas (experimental)</label>
          </div>
          <p class="muted">Cambia la vista Estadísticas por un resumen nuevo: comparación con el equipo, mapa de días, equidad y cobertura.</p>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fFinance" ${s.finance_enabled === "1" ? "checked" : ""}> Finanzas (salario aproximado)</label>
          </div>
          <p class="muted">Añade la pestaña Finanzas y, en el botón Pago, el neto aproximado del día de pago con su desglose. Calculado con el calendario, las tarifas y los aumentos de cada persona.</p>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fInter" ${s.interinatos_beta === "1" ? "checked" : ""}> Interinatos (beta)</label>
          </div>
          <p class="muted">Añade la pestaña Interinatos: de cuándo a cuándo estuvo cada quien contratado, a quién cubre y qué días faltan por pintar. No cambia el calendario ni las cuentas de Finanzas.</p>
        </section>
        <section class="set-section">
          <h4 class="set-title">Reloj</h4>
          <label>Mostrar
            <select id="fUtcClock">
              <option value="0" ${!["1", "2"].includes(s.utc_clock) ? "selected" : ""}>Ninguno</option>
              <option value="1" ${s.utc_clock === "1" ? "selected" : ""}>UTC (rojo en horas marcadas)</option>
              <option value="2" ${s.utc_clock === "2" ? "selected" : ""}>El mío (UTC−6 + minutos)</option>
            </select>
          </label>
          <label>Minutos que va adelantado el mío
            <input type="number" id="fUtcOffset" value="${esc(s.utc_offset ?? "5")}" min="-120" max="120">
          </label>
        </section>
        <section class="set-section">
          <h4 class="set-title">Exportación</h4>
          <div class="set-checks">
            <label class="check"><input type="checkbox" id="fExportTasks" ${s.export_tasks === "1" ? "checked" : ""}> Mostrar asignaciones en la imagen exportada</label>
          </div>
        </section>
        <section class="set-section">
          <details class="set-advanced">
            <summary class="set-title">Avanzado</summary>
            <label>Bot de Telegram (opcional)
              <input type="password" id="fToken" value="" autocomplete="off" placeholder="${s.telegram_bot_set === "1" ? "Guardado · escribe otro para cambiarlo o «-» para quitarlo" : "123456:ABC-DEF... (vacío = sin bot)"}">
            </label>
            <p class="set-note">
              El token se guarda en <code>data/bot_token.txt</code>, fuera de la base: no viaja en copias, exportaciones ni planes.
              Hay que reiniciar la aplicación para conectar o desconectar el bot. El bot solo consulta: calendario, comparaciones y estadísticas.
            </p>
          </details>
        </section>
      </div>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="saveSettings()">Guardar</button>
      </div>
    </div>`);
  $("#modalBack .modal").classList.add("modal-wide");
  natDays = nationalDaysList();
  renderNationalDays();
}

// --- asuetos nacionales (días «MM-DD» que se repiten cada año) ---

const MESES_CORTOS = ["ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"];

function nationalDaysList() {
  let days = [];
  try {
    days = JSON.parse(state.settings.asuetos_nacionales || "[]");
  } catch (e) {
    days = [];
  }
  return [...new Set(days.filter((d) => /^\d{2}-\d{2}$/.test(d)))].sort();
}

let natDays = [];

function renderNationalDays() {
  const box = $("#fNatDays");
  if (!box) return;
  box.innerHTML = natDays.length
    ? natDays.map((d) => `<span class="chip selected" onclick="removeNationalDay('${d}')">${Number(d.slice(3))} ${MESES_CORTOS[Number(d.slice(0, 2)) - 1]}<span class="x">×</span></span>`).join("")
    : `<span class="muted">Ninguno todavía.</span>`;
}

function addNationalDay() {
  const v = $("#fNatNew").value;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(v)) {
    showMessage("Elige una fecha.");
    return;
  }
  const key = v.slice(5);
  if (!natDays.includes(key)) natDays = [...natDays, key].sort();
  $("#fNatNew").value = "";
  renderNationalDays();
}

function removeNationalDay(d) {
  natDays = natDays.filter((x) => x !== d);
  renderNationalDays();
}

async function saveSettings() {
  try {
    await api("POST", "/api/settings", {
      theme: $("#fTheme").value,
      first_day: $("#fFirstDay").value,
      show_week_of_month: $("#fWeek").checked ? "1" : "0",
      show_week_hours: $("#fWeekHours").checked ? "1" : "0",
      export_tasks: $("#fExportTasks").checked ? "1" : "0",
      highlight_weekends: $("#fWeekend").checked ? "1" : "0",
      weekend_border_color: $("#fWeekendBorder").value,
      weekend_letter_color: $("#fWeekendLetter").value,
      pay_day: $("#fPayDay").value,
      meeting_day: $("#fMeetDay").value,
      weekly_hours_target: $("#fTarget").value,
      show_adjacent_days: $("#fAdjacent").checked ? "1" : "0",
      mt_ask: $("#fMtAsk").checked ? "1" : "0",
      utc_clock: $("#fUtcClock").value,
      stats_v2: $("#fStatsV2").checked ? "1" : "0",
      finance_enabled: $("#fFinance").checked ? "1" : "0",
      interinatos_beta: $("#fInter").checked ? "1" : "0",
      utc_offset: String(Math.max(-120, Math.min(120, Math.round(Number($("#fUtcOffset").value) || 0)))),
      swap_overlay_letters: $("#fSwapLetters").checked ? "1" : "0",
      swap_highlight_cells: $("#fSwapHighlight").checked ? "1" : "0",
      telegram_bot_token: $("#fToken").value.trim(),
      asuetos_nacionales: JSON.stringify(natDays),
    });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeModal();
  await refresh();
}

function toggleSwap() {
  if (state.swap) {
    state.swap = null;
    state.suggestions = [];
    render();
    return;
  }
  state.swap = { personB: null, mine: [], theirs: [], noReceiver: false };
  state.suggestions = [];
  state.paintShiftId = null;
  state.manualChangeMode = false;
  state.paintTask = null;
  state.leadMode = false;
  state.clearDayMode = false;
  render();
}

async function handleSwapCellClick(date) {
  if (isSwapDay(date)) {
    if (state.swap && state.swap.noReceiver) {
      pushTray("Día con cambio previo: al registrar el ajuste se anulará ese cambio", "warn");
    } else {
      showMessage("Este día ya pertenece a un cambio de turno");
      return;
    }
  }
  const sw = state.swap;
  const map = byPersonDate();
  const tstr = todayStr();
  const anchorDate = (sw.mine[0] || sw.theirs[0] || {}).date || null;
  const noRec = !!sw.noReceiver;
  if (noRec) {
    const marked = sw.mine.find((x) => x.date === date);
    if (marked) {
      sw.mine = sw.mine.filter((x) => x.date !== date);
      renderSwapPanel();
      renderCalendar();
      return;
    }
    const targets = state.shifts.filter((s) => {
      const g = s.shift_group || "";
      return WORK_GROUPS.includes(g) || g === "descanso" || g === "libre";
    });
    if (!targets.length) {
      showMessage("No hay turnos disponibles para marcar");
      return;
    }
    sw.pending = {
      date,
      list: "mine",
      entries: targets.map((s) => ({
        id: `${date}|${s.id}`,
        date,
        shift_id: s.id,
        abbr: s.abbr,
        color: s.color,
        shift_name: s.name,
        shift_group: s.shift_group || "",
        hours: 0,
      })),
    };
    renderSwapPanel();
    return;
  }
  const AWAY = ["incapacidad", "permiso", "notrabajado", "vacacion", "promocion"];
  const pickWork = (pid, date) => {
    const assigns = (map.get(pid) || new Map()).get(date) || [];
    // el día entero queda fuera si no está (permiso, incapacidad, vacación), aunque debajo tenga turno
    if (assigns.some((a) => AWAY.includes((shiftById(a.shift_id) || {}).shift_group || ""))) return [];
    return assigns.filter((a) => {
      const s = shiftById(a.shift_id);
      if (!s || isMarkerAssignment(a)) return false;
      const g = s.shift_group || "";
      if (g === "asueto") return false;
      if (noRec) return true;
      return !s.is_off && WORK_GROUPS.includes(g);
    });
  };
  const pushPick = async (pid, list, entry) => {
    const idx = list.findIndex((x) => String(x.id) === String(entry.id));
    if (idx >= 0) {
      list.splice(idx, 1);
      return;
    }
    if (!noRec && list.length >= 2) {
      const ok = await confirmDialog("Este lado ya tiene 2 turnos. ¿Agregar uno más de todos modos?");
      if (!ok) return;
    }
    if (swapTooLate(entry)) {
      showMessage("Este turno de hoy inicia en menos de 1h: ya no se puede cambiar");
      return;
    }
    if (entry.date < tstr && !state.pastMode) {
      showMessage("Solo se pueden cambiar días futuros (activa «Modo pasado» para registros)");
      return;
    }
    if (anchorDate) {
      const diff = Math.abs((new Date(entry.date) - new Date(anchorDate)) / 86400000);
      if (diff > SWAP_SPAN_DAYS) {
        showMessage(`Los turnos del cambio deben estar dentro de ${SWAP_SPAN_DAYS} días`);
        return;
      }
    }
    if (!noRec && list.reduce((s, x) => s + x.hours, 0) + entry.hours > 16 * 60) {
      const ok = await confirmDialog("Este lado sumaría más de 16h de turnos. ¿Estás seguro de continuar?");
      if (!ok) return;
    }
    list.push(entry);
  };
  const snapshot = (a) => {
    const s = shiftById(a.shift_id);
    return {
      id: a.id,
      date,
      shift_id: a.shift_id,
      abbr: s.abbr,
      color: s.color,
      shift_name: s.name,
      shift_group: s.shift_group || "",
      hours: durOf(a),
    };
  };
  const openChooser = (pid, listName, work) => {
    const entries = work.map(snapshot);
    const groups = work.map((a) => (shiftById(a.shift_id) || {}).shift_group);
    if (groups.includes("mañana") && groups.includes("tarde") && work.length === 2) {
      entries.unshift({
        id: 0,
        date,
        kind: "mt",
        abbr: "MT",
        color: "#8b5cf6",
        shift_name: "Mañana-Tarde (ambos)",
        shift_group: "completo",
        hours: entries.reduce((s, e) => s + e.hours, 0),
        parts: work.map(snapshot),
      });
    }
    sw.pending = { pid, date, list: listName, entries };
    renderSwapPanel();
  };
  const myWork = pickWork(state.activePersonId, date);
  if (myWork.length) {
    if (myWork.length > 1) {
      openChooser(state.activePersonId, "mine", myWork);
      return;
    }
    const before = sw.mine.length;
    await pushPick(state.activePersonId, sw.mine, snapshot(myWork[0]));
    if (!noRec && sw.mine.length === 2 && before !== 2) {
      renderSwapPanel();
      renderCalendar();
      await loadSuggestions();
      return;
    }
    renderSwapPanel();
    renderCalendar();
    return;
  }
  if (!sw.mine.length) {
    showMessage(noRec ? "No tienes nada que marcar este día (solo turnos de trabajo, libre o descanso)" : "No tienes turno de trabajo este día");
    return;
  }
  if (sw.noReceiver) {
    showMessage("Modo sin receptor: solo puedes marcar tus propios turnos");
    return;
  }
  const anchor = sw.mine[0].date;
  if (date < tstr && !state.pastMode) {
    showMessage("Solo se pueden cambiar días futuros (activa «Modo pasado» para registros)");
    return;
  }
  const diff = Math.abs((new Date(date) - new Date(anchor)) / 86400000);
  if (diff > SWAP_SPAN_DAYS) {
    showMessage(`Los turnos del cambio deben estar dentro de ${SWAP_SPAN_DAYS} días`);
    return;
  }
  await loadSuggestions({ target_date: date });
}

async function loadSuggestions(opts = {}) {
  const sw = state.swap;
  if (!sw || !sw.mine.length) {
    pushTray("Selecciona primero tu turno para buscar cambios", "info");
    state.suggestions = [];
    renderSuggestList();
    return;
  }
  state.suggestions = [];
  renderSuggestList();
  pushTray(opts.target_date ? `Buscando quién te cambia el ${shortDateLabel(opts.target_date)}…` : "Buscando cambios posibles…", "info");
  try {
    const payload = {
      person_a: state.activePersonId,
      ids_a: sw.mine.map((x) => x.id),
      year: state.view.year,
      month: state.view.month,
    };
    if (sw.personB) payload.person_b = sw.personB;
    if (opts.target_date) payload.target_date = opts.target_date;
    if (state.pastMode) payload.allow_past = true;
    state.suggestions = await api("POST", "/api/swaps/suggestions", payload);
    const total = state.suggestions.reduce((s, x) => s + x.combos.length, 0);
    if (total > 0) {
      pushTray(`${total} opción${total !== 1 ? "es" : ""} de cambio encontrada${total !== 1 ? "s" : ""} (${state.suggestions.length} persona${state.suggestions.length !== 1 ? "s" : ""})`, "ok");
    } else {
      pushTray("Sin cambios viables según las reglas (ventana 15 días, rachas, 16h)", "warn");
    }
  } catch (e) {
    pushTray(`Error al buscar cambios: ${e.message}`, "warn");
    showMessage(e.message);
    state.suggestions = [];
  }
  renderSuggestList();
  renderTray();
}

function pushTray(text, kind) {
  const entry = {
    id: Date.now() + Math.random(),
    text,
    kind: kind || "info",
    time: new Date().toLocaleTimeString("es-ES", { hour: "2-digit", minute: "2-digit" }),
  };
  state.trayLog.unshift(entry);
  if (state.trayLog.length > 50) state.trayLog.pop();
  if (!state.trayOpen) state.trayUnread++;
  renderTray();
}

function renderTray() {
  const badge = $("#trayBadge");
  badge.textContent = state.trayUnread > 9 ? "9+" : String(state.trayUnread);
  badge.classList.toggle("hidden", state.trayUnread === 0);
  $("#trayPanel").classList.toggle("hidden", !state.trayOpen);
  if (!state.trayOpen) return;
  const log = $("#trayLog");
  log.innerHTML = "";
  if (!state.trayLog.length) {
    log.innerHTML = `<div class="empty-note">Sin actividad aún.</div>`;
    return;
  }
  for (const e of state.trayLog) {
    const item = document.createElement("div");
    item.className = `tray-item ${esc(e.kind)}`;
    item.innerHTML = `<span>${esc(e.text)}</span><span class="t-time">${esc(e.time)}</span>`;
    log.appendChild(item);
  }
}

function renderSuggestList() {
  const el = $("#swapSuggestList");
  if (!el) return;
  el.innerHTML = "";
  if (!state.suggestions.length) {
    if (state.swap && state.swap.mine.length && !state.swap.noReceiver) {
      el.innerHTML = `<div class="empty-note">Pulsa «Buscar cambios» para ver opciones según las reglas.</div>`;
    }
    return;
  }
  for (const s of state.suggestions) {
    const p = personById(s.person_b) || { name: s.name, nick: s.nick, emoji: s.emoji, color: s.color };
    el.innerHTML += `<div class="sug-section-label">${esc(labelOf(p))}</div>`;
    for (const combo of s.combos) {
      const parts = combo.entries.map((e) => `${shortDateLabel(e.date)}·${esc(e.abbr)}`);
      const idsJson = JSON.stringify(combo.ids).replace(/"/g, "&quot;");
      el.innerHTML += `
        <div class="sug-item" onclick="applySuggestion(${s.person_b}, '${idsJson}')">
          <span>${parts.join(" + ")} = ${fmtHours(combo.hours)}</span>
          ${combo.warn_24 ? '<span class="sug-warn">bajo excepción (24h)</span>' : combo.note ? `<span class="sug-warn">${esc(combo.note)}</span>` : combo.direct === 0 ? '<span class="sug-ok">✓ directo</span>' : '<span class="sug-ok">✓ compensa</span>'}
        </div>`;
    }
  }
}

function renderSwapPanel() {
  const sw = state.swap;
  const open = !!sw && state.section === "calendar";
  $("#swapPanel").classList.toggle("hidden", !open);
  document.querySelector(".calendar-wrap")?.classList.toggle("swap-open", open);
  if (!open) return;
  $("#swapPastToggle").checked = state.pastMode;
  $("#swapPastToggle").closest(".swap-past-label").classList.toggle("on", state.pastMode);
  $("#swapNoRecToggle").checked = !!sw.noReceiver;
  $("#swapNoRecToggle").closest(".swap-past-label").classList.toggle("on", !!sw.noReceiver);
  $("#swapPersonBRow").classList.toggle("hidden", !!sw.noReceiver);
  const sug = $("#swapSuggest");
  sug.innerHTML = "";
  const input = $("#swapPersonBInput");
  if (sw.personB) {
    input.classList.add("hidden");
    const p = personById(sw.personB);
    if (p) {
      const chip = document.createElement("div");
      chip.className = "chip selected";
      chip.innerHTML = `<span class="emoji">${esc(p.emoji || "")}</span><span class="dot" style="background:${esc(p.color)}"></span>${esc(displayName(p))} <span class="x">×</span>`;
      chip.addEventListener("click", () => {
        sw.personB = null;
        state.suggestions = [];
        input.value = "";
        renderSwapPanel();
      });
      sug.appendChild(chip);
    }
  } else {
    input.classList.remove("hidden");
    const q = input.value.trim().toLowerCase();
    let list = state.people.filter((p) => p.id !== state.activePersonId);
    if (q) {
      list = list.filter((p) => p.name.toLowerCase().startsWith(q) || (p.nick || "").toLowerCase().startsWith(q));
    } else {
      const recent = topUsedPeople(4);
      const recentIds = new Set(recent.map((p) => p.id));
      list = [...recent, ...list.filter((p) => !recentIds.has(p.id))];
    }
    for (const p of list.slice(0, 3)) {
      sug.appendChild(personChip(p, () => {
        sw.personB = p.id;
        bumpUsage(p.id);
        input.value = "";
        state.suggestions = [];
        renderSwapPanel();
      }));
    }
  }
  $("#swapHint").textContent = sw.mine.length
    ? (sw.noReceiver ? "Click en tus días para marcarlos o desmarcarlos" : "Haz click en un día que no sea tuyo para buscar quién te lo cambia")
    : (sw.noReceiver ? "Haz click en un día tuyo (turno, libre o descanso)" : "Haz click en un día tuyo con turno para cambiarlo (máx 16h, dentro de 15 días)");
  const rangeHint = state.pastMode ? "máx 16h, dentro de 15 días, incluye pasados" : "máx 16h, futuros, dentro de 15 días";
  $("#swapMineList").innerHTML = sw.mine.map((x) => `<span class="swap-tag" style="background:${esc(x.color)};color:${contrastColor(x.color)}" onclick="removeSwapPick('mine', ${jsArg(String(x.id))})">${shortDateLabel(x.date)} ${esc(x.abbr)} ×</span>`).join("");
  $("#swapTheirsList").innerHTML = sw.theirs.map((x) => `<span class="swap-tag" style="background:${esc(x.color)};color:${contrastColor(x.color)}" onclick="removeSwapPick('theirs', ${jsArg(String(x.id))})">${shortDateLabel(x.date)} ${esc(x.abbr)} ×</span>`).join("");
  const hMine = sw.mine.reduce((s, x) => s + x.hours, 0);
  const hTheirs = sw.theirs.reduce((s, x) => s + x.hours, 0);
  if (sw.noReceiver) {
    const delta = ownAdjustDelta(sw);
    $("#swapHours").innerHTML = sw.mine.length
      ? `Saldo: <strong class="${delta > 0 ? "saldo-pos" : delta < 0 ? "saldo-neg" : ""}">${fmtSaldo(delta)}</strong> <span class="muted">(${delta ? esc(saldoPhrase(delta)) : "mismas horas"})</span>`
      : "";
  } else {
    $("#swapHours").innerHTML = `Horas: <strong>${fmtHours(hMine)}</strong> &#8596; <strong>${fmtHours(hTheirs)}</strong> ${hMine && hTheirs && hMine !== hTheirs ? `<span class="warn-text">(deben coincidir)</span>` : ""}`;
  }
  $("#swapPropose").textContent = sw.noReceiver ? "Registrar" : "Proponer";
  $("#swapHint").textContent = sw.noReceiver
    ? `Haz click en un día tuyo (turno, libre o descanso; ${rangeHint})`
    : sw.side === "mine"
      ? `Haz click en un día tuyo con turno (${rangeHint})`
      : `Haz click en un día de la otra persona con turno (${rangeHint})`;
  const chooser = $("#swapPickChooser");
  chooser.innerHTML = "";
  if (sw.pending) {
    chooser.classList.remove("hidden");
    chooser.innerHTML = `<div class="swap-pick-row">
      <span>${sw.pending.date.slice(8)} (${sw.pending.list === "mine" ? "tuyo" : "de la otra persona"}) — elige el turno:</span>
      ${sw.pending.entries.map((e) => `<span class="sp-chip" style="background:${esc(e.color)};color:${contrastColor(e.color)}" onclick="chooseSwapPick(${jsArg(String(e.id))})">${esc(e.abbr)} ${esc(e.shift_name)}</span>`).join("")}
      <button class="btn small" onclick="cancelSwapPick()">×</button>
    </div>`;
  } else {
    chooser.classList.add("hidden");
  }
  renderSuggestList();
}

/** Vista previa del saldo de un ajuste propio (lo mismo que calcula el servidor): horas nuevas − horas que había. */
function ownAdjustDelta(sw) {
  const days = byPersonDate().get(state.activePersonId) || new Map();
  const minsOf = (sid) => {
    const s = shiftById(sid);
    if (!s || s.is_off || ["asueto", "incapacidad", "permiso", "notrabajado", "promocion"].includes(s.shift_group || "")) return 0;
    return durOf({ shift_id: sid });
  };
  const workOn = (date) => (days.get(date) || []).filter((a) => !isMarkerAssignment(a)).reduce((s, a) => s + minsOf(a.shift_id), 0);
  const marked = new Map(sw.mine.map((x) => [x.date, x.shift_id]));
  let delta = 0;
  for (const [date, sid] of marked) {
    delta += minsOf(sid) - workOn(date);
    if ((shiftById(sid) || {}).shift_group === "noche") {
      const d = new Date(`${date}T12:00:00`);
      d.setDate(d.getDate() + 1);
      const nxt = fmtDate(d.getFullYear(), d.getMonth() + 1, d.getDate());
      if (!marked.has(nxt)) delta -= workOn(nxt); // el día siguiente queda en Descanso
    }
  }
  return delta;
}

async function proposeSwap() {
  const sw = state.swap;
  if (!sw) return;
  const noRec = !!sw.noReceiver;
  if (!noRec && !sw.personB) { showMessage("Selecciona la otra persona"); return; }
  if (!sw.mine.length || (!noRec && !sw.theirs.length)) {
    showMessage(noRec ? "Selecciona al menos uno de tus turnos" : "Selecciona tu turno y el de la otra persona");
    return;
  }
  const tstr = todayStr();
  const isPast = [...sw.mine, ...sw.theirs].some((x) => x.date < tstr);
  if (isPast && !state.pastMode) {
    showMessage("Este cambio incluye días pasados. Activa «Modo pasado» en el panel para registrarlo como cambio ocurrido.");
    return;
  }
  if (isPast) {
    const ok = await confirmDialog("⚠ Este cambio incluye días pasados.\nSe registrará solo como historial: se aplicará al calendario y quedará como registro del cambio ocurrido.\n\n¿Registrar este cambio pasado?");
    if (!ok) return;
  }
  const payload = {
    person_a: state.activePersonId,
    ids_a: sw.mine.filter((x) => typeof x.id === "number").map((x) => x.id),
    year: state.view.year,
    month: state.view.month,
  };
  payload.reason = ($("#swapReason").value || "").trim();
  if (noRec) {
    payload.no_receiver = true;
    payload.entries = sw.mine.map((x) => ({ date: x.date, shift_id: x.shift_id }));
    if (ownAdjustDelta(sw) && !payload.reason) {
      const ok = await confirmDialog("Este ajuste cambia el saldo de horas y no tiene justificación.\n\n¿Registrarlo así? (puedes escribirla en el campo «Justificación»)");
      if (!ok) return;
    }
  } else {
    payload.person_b = sw.personB;
    payload.ids_b = sw.theirs.map((x) => x.id);
  }
  if (isPast) payload.allow_past = true;
  if (!noRec) {
    const hMine = sw.mine.reduce((s, x) => s + x.hours, 0);
    const hTheirs = sw.theirs.reduce((s, x) => s + x.hours, 0);
    if (hMine > 16 * 60 || hTheirs > 16 * 60 || sw.mine.length > 2 || sw.theirs.length > 2) {
      const ok = await confirmDialog("⚠ Este cambio supera el límite de 16h o de 2 turnos por lado.\n\n¿Registrarlo de todos modos? Necesitará excepción para aprobarse.");
      if (!ok) return;
      payload.force = true;
    }
  }
  if (noRec) {
    const myDates = new Set(sw.mine.map((x) => x.date));
    const me = state.activePersonId;
    const overlapped = state.swaps.filter((s) => {
      if (s.person_a !== me && s.person_b !== me) return false;
      const dates = [...(s.details.a || []), ...(s.details.b || [])].map((d) => d.date);
      return dates.some((d) => myDates.has(d));
    });
    if (overlapped.length) {
      const ok = await confirmDialog(`⚠ Este ajuste anulará ${overlapped.length} cambio${overlapped.length !== 1 ? "s" : ""} de turno previo${overlapped.length !== 1 ? "s" : ""} que toca${overlapped.length !== 1 ? "n" : ""} estos días.\n\n¿Anularlo${overlapped.length !== 1 ? "s" : ""} y registrar el ajuste?`);
      if (!ok) return;
    }
  }
  try {
    if (!noRec && state.settings.mt_ask === "1") {
      const prev = await api("POST", "/api/exchange/preview", payload);
      if (prev.ok === false) { showMessage(prev.error); return; }
      if (prev.ambiguous && prev.candidates.length > 1) {
        const option = await chooseMtOption(prev.candidates);
        if (option == null) return;
        payload.option = option;
      }
    }
    const d = await api("POST", "/api/swaps", payload);
    $("#swapReason").value = "";
    if (noRec) {
      const delta = ownAdjustDelta(sw);
      showMessage(delta ? `Ajuste registrado. Saldo: ${fmtSaldo(delta)} (${saldoPhrase(delta)}).` : "Ajuste registrado (mismas horas, no cambia el saldo).");
    } else if (isPast) {
      showMessage("Cambio pasado registrado en el historial como cambio ocurrido.");
    } else {
      const newest = (d.swaps || []).find((s) => s.status === "pendiente" && s.exception);
      if (newest) {
        showMessage("Cambio propuesto. Supera el límite de 2 cambios del mes: necesitará excepción para aprobarse.");
      }
    }
  } catch (e) {
    showMessage(e.message);
    return;
  }
  state.swap = null;
  state.suggestions = [];
  await refresh();
}

function chooseMtOption(candidates) {
  return new Promise((resolve) => {
    openModal("Interpretar el MT", `
      <div class="mt-options">
        <p class="mt-hint">Ambas interpretaciones son válidas. Elige cuál se cambia:</p>
        ${candidates.map((c, i) => `
          <div class="mt-opt" onclick="pickMtOption(${i})">
            <strong>${esc(c.note || `Opción ${i + 1}`)}</strong>
            <span>${c.hours_a / 60}h ↔ ${c.hours_b / 60}h</span>
          </div>`).join("")}
      </div>`);
    state.mtCandidates = candidates;
    state.mtResolve = resolve;
    const cleanup = () => {
      if (state.mtResolve) { state.mtResolve(null); state.mtResolve = null; }
    };
    $("#modalClose").addEventListener("click", cleanup, { once: true });
    $("#modalBack").addEventListener("click", (e) => { if (e.target === $("#modalBack")) cleanup(); }, { once: true });
    document.addEventListener("keydown", (e) => { if (e.key === "Escape") cleanup(); }, { once: true });
  });
}
window.pickMtOption = (i) => {
  const c = state.mtCandidates && state.mtCandidates[i];
  closeModal();
  if (state.mtResolve && c) { state.mtResolve(c.option); state.mtResolve = null; }
  else if (state.mtResolve) { state.mtResolve(null); state.mtResolve = null; }
};

function swapCard(sw, done) {
  // si la persona se borró, el cambio se conserva con su nombre
  const gone = (name) => ({ name: name ? `${name} (borrada)` : "(borrada)", nick: "", emoji: "", is_primary: 0 });
  const pa = personById(sw.person_a) || gone(sw.name_a);
  const noRec = sw.person_a === sw.person_b;
  const pb = noRec ? null : (personById(sw.person_b) || gone(sw.name_b));
  const chipsA = noRec
    ? ((sw.targets || []).length
        ? sw.targets.map((t) => `<span class="sc-chip" style="background:${esc(t.color)};color:${contrastColor(t.color)}">${fullDateLabel(t.date)} · ${esc(t.abbr)} ${esc(t.shift_name)}</span>`).join(" ")
        : "—")
    : (sw.details.a.length
        ? sw.details.a.map((d) => `<span class="sc-chip" style="background:${esc(d.color)};color:${contrastColor(d.color)}">${fullDateLabel(d.date)} · ${esc(d.abbr)} ${esc(d.shift_name)}</span>`).join(" ")
        : "—");
  const chipsB = sw.details.b.length
    ? sw.details.b.map((d) => `<span class="sc-chip" style="background:${esc(d.color)};color:${contrastColor(d.color)}">${fullDateLabel(d.date)} · ${esc(d.abbr)} ${esc(d.shift_name)}</span>`).join(" ")
    : "—";
  const badge = done ? `<span class="sc-status st-${esc(sw.status)}">${esc(sw.status)}</span>` : "";
  const excTag = !done && sw.exception ? `<span class="sc-status st-excepcion">límite mensual</span>` : "";
  const noteLine = (sw.note ? `<div class="sc-note">&#9432; ${esc(sw.note)}</div>` : "")
    + (sw.reason ? `<div class="sc-reason"><strong>Justificación:</strong> ${esc(sw.reason)}</div>` : "")
    + (sw.minutes ? `<div class="sc-reason">Saldo: <strong class="${sw.minutes > 0 ? "saldo-pos" : "saldo-neg"}">${fmtSaldo(sw.minutes)}</strong> (${esc(displayName(pa))} ${esc(saldoPhrase(sw.minutes))})</div>` : "");
  const prevChips = noRec && (sw.prev || []).length
    ? `<div class="sc-line"><strong>Antes:</strong> ${sw.prev.map((t) => `<span class="sc-chip" style="background:${esc(t.color)};color:${contrastColor(t.color)}">${fullDateLabel(t.date)} · ${esc(t.abbr)}</span>`).join(" ")}</div>`
    : "";
  const approveBtn = sw.exception
    ? `<button class="btn primary sw-approve-exc" data-id="${sw.id}">Aprobar (excepción)</button>`
    : `<button class="btn primary sw-approve" data-id="${sw.id}">Aprobar</button>`;
  const delLabel = noRec ? "Borrar y deshacer" : done ? "Borrar del historial" : "Borrar";
  const title = noRec
    ? `${esc(labelOf(pa))} · Ajuste propio`
    : `${esc(labelOf(pa))} &#8646; ${esc(labelOf(pb))}`;
  const bLine = noRec
    ? ""
    : `<div class="sc-line"><strong>${esc(displayName(pb))}</strong> da: ${chipsB}</div>`;
  const aVerb = noRec ? "quedó con" : "da";
  return `
    <div class="swap-card ${done ? "done" : ""}">
      <div class="sc-title">${title} ${badge} ${excTag}</div>
      ${prevChips}
      <div class="sc-line"><strong>${esc(displayName(pa))}</strong> ${aVerb}: ${chipsA}</div>
      ${bLine}
      ${noteLine}
      <div class="sc-btns">
        <button class="btn danger sw-delete" data-id="${sw.id}">${delLabel}</button>
        ${!done ? `<button class="btn danger sw-reject" data-id="${sw.id}">Rechazar</button>${approveBtn}` : ""}
      </div>
    </div>`;
}

function renderSwaps() {
  const el = $("#swapsContent");
  const pend = state.swaps.filter((s) => s.status === "pendiente");
  const hist = state.swaps.filter((s) => s.status !== "pendiente");
  let html = renderSaldoSection();
  html += `<h3 class="stats-title">Cambios de turno</h3>`;
  if (!pend.length) html += `<div class="empty-note">No hay cambios pendientes. Crea uno con el botón "Crear cambio" de la barra de edición.</div>`;
  for (const sw of pend) html += swapCard(sw, false);
  if (hist.length) {
    html += `<h4 class="stats-sub">Historial</h4>`;
    for (const sw of hist) html += swapCard(sw, true);
  }
  el.innerHTML = html;
  el.querySelectorAll(".sw-approve").forEach((b) => b.addEventListener("click", () => approveSwap(Number(b.dataset.id), false)));
  el.querySelectorAll(".sw-approve-exc").forEach((b) => b.addEventListener("click", () => approveSwap(Number(b.dataset.id), true)));
  el.querySelectorAll(".sw-reject").forEach((b) => b.addEventListener("click", () => rejectSwap(Number(b.dataset.id))));
  el.querySelectorAll(".sw-delete").forEach((b) => b.addEventListener("click", () => deleteSwap(Number(b.dataset.id))));
  el.querySelectorAll(".saldo-del").forEach((b) => b.addEventListener("click", () => deleteBalance(Number(b.dataset.id))));
  el.querySelectorAll(".saldo-add").forEach((b) => b.addEventListener("click", () => openBalanceModal(b.dataset.pid ? Number(b.dataset.pid) : null, b.dataset.settle ? Number(b.dataset.settle) : 0)));
}

/** Cambios → Saldo de horas: quién debe o a quién se le deben horas, con sus anotaciones abiertas. */
function renderSaldoSection() {
  const rows = state.people
    .map((p) => ({ p, info: balanceUpTo(p.id, null) }))
    .filter((r) => r.info.total || r.info.open.length);
  let html = `<div class="saldo-head"><h3 class="stats-title">Saldo de horas</h3>
    <button class="btn small saldo-add" title="Anotar horas que se deben o saldar">+ Anotar</button></div>`;
  if (!rows.length) {
    html += `<div class="empty-note">Nadie debe horas ni se le deben. Se anotan solas al registrar un cambio «Solo yo» que añade o quita turnos (p. ej. cubrir una Noche = 2 Mañanas), o a mano con «+ Anotar».</div>`;
    return html;
  }
  for (const { p, info } of rows) {
    html += `
      <div class="swap-card saldo-card ${info.total > 0 ? "pos" : info.total < 0 ? "neg" : ""}">
        <div class="sc-title">${esc(labelOf(p))}: <strong>${esc(saldoPhrase(info.total))}</strong></div>
        ${info.open.map((b) => `
          <div class="sc-line saldo-line">
            <span>${balanceEntryLine(b)}${b.swap_id ? ` <span class="muted">· cambio</span>` : ""}</span>
            ${b.swap_id ? "" : `<button class="btn small danger saldo-del" data-id="${b.id}" title="Borrar anotación">×</button>`}
          </div>`).join("")}
        <div class="sc-btns">
          <button class="btn small saldo-add" data-pid="${p.id}">+ Anotar</button>
          ${info.total ? `<button class="btn small primary saldo-add" data-pid="${p.id}" data-settle="${-info.total}">Saldar ${fmtSaldo(Math.abs(info.total)).replace("+", "")}</button>` : ""}
        </div>
      </div>`;
  }
  return html;
}

function openBalanceModal(pid, settle) {
  const people = state.people.map((p) => `<option value="${p.id}" ${p.id === (pid || state.activePersonId) ? "selected" : ""}>${esc(labelOf(p))}</option>`).join("");
  const hours = settle ? Math.abs(settle) / 60 : 8;
  openModal(settle ? "Saldar horas" : "Anotar en el saldo", `
    <div class="form saldo-form">
      <label>Persona<select id="balPerson">${people}</select></label>
      <label>Fecha<input type="date" id="balDate" value="${todayStr()}"></label>
      <label>Tipo<select id="balSign">
        <option value="1" ${settle > 0 ? "selected" : ""}>Se le deben horas (trabajó de más)</option>
        <option value="-1" ${settle < 0 ? "selected" : ""}>Debe horas / se le quitaron o pagaron</option>
      </select></label>
      <label>Horas<input type="number" id="balHours" min="0.5" step="0.5" value="${hours}"></label>
      <label>Justificación (opcional)<input type="text" id="balReason" maxlength="300" placeholder="${settle ? "Ej.: se le quitó la mañana del 15 / se pagaron" : "Ej.: Mañana extra del 25 de noviembre, aún no reclamada"}"></label>
      <p class="muted">Para cambiar turnos en el calendario usa «Crear cambio → Solo yo»: el saldo se anota solo. Esto es para horas sin cambio en el calendario (pagadas, no reclamadas…).</p>
      <div class="confirm-btns"><button class="btn primary" id="balSave">Guardar</button></div>
    </div>`);
  $("#balSave").addEventListener("click", async () => {
    const minutes = Math.round(Number($("#balHours").value || 0) * 60) * Number($("#balSign").value);
    try {
      await api("POST", "/api/balance", {
        person_id: Number($("#balPerson").value),
        date: $("#balDate").value,
        minutes,
        reason: $("#balReason").value.trim(),
      });
    } catch (e) {
      showMessage(e.message);
      return;
    }
    closeModal();
    await refresh();
  });
}

async function deleteBalance(id) {
  const ok = await confirmDialog("¿Borrar esta anotación del saldo de horas?");
  if (!ok) return;
  try { await api("DELETE", `/api/balance/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
}

async function deleteSwap(id) {
  const sw = state.swaps.find((s) => s.id === id);
  const own = sw && sw.person_a === sw.person_b;
  const ok = await confirmDialog(own
    ? "¿Borrar este ajuste? Los días vuelven a lo que tenían antes y se quita su anotación del saldo."
    : "¿Borrar este cambio de turno? No se aplicará.");
  if (!ok) return;
  try { await api("DELETE", `/api/swaps/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
}

async function approveSwap(id, exc) {
  const ok = exc
    ? await confirmDialog("¿Autorizar la excepción del límite mensual y aprobar este cambio de turno?")
    : await confirmDialog("¿Aprobar este cambio de turno? Se intercambiarán las asignaciones.");
  if (!ok) return;
  try { await api("POST", `/api/swaps/${id}/approve`, { exception: exc ? 1 : 0 }); } catch (e) { showMessage(e.message); }
  await refresh();
}

async function rejectSwap(id) {
  const ok = await confirmDialog("¿Rechazar este cambio de turno?");
  if (!ok) return;
  try { await api("POST", `/api/swaps/${id}/reject`); } catch (e) { showMessage(e.message); }
  await refresh();
}

function classifyDay(assigns) {
  const groups = new Set();
  let hasWork = false;
  let hasOff = false;
  let hasMarker = false;
  let hasIncap = false;
  let hasNt = false;
  let hasOther = false;
  for (const a of assigns) {
    const s = shiftById(a.shift_id);
    if (!s) continue;
    if ((s.shift_group || "") === "incapacidad") { hasIncap = true; continue; }
    if ((s.shift_group || "") === "notrabajado") { hasNt = true; continue; }
    if (s.is_off) { hasOff = true; continue; }
    if (isMarkerAssignment(a)) { hasMarker = true; continue; }
    hasWork = true;
    const g = s.shift_group || "";
    if (WORK_GROUPS.includes(g)) groups.add(g);
    else hasOther = true;
  }
  if (hasNt) return "nt";
  if (hasIncap) return "libre";
  if (!hasWork) return hasOff || hasMarker ? "libre" : "vacío";
  if (groups.size === 1 && !hasOther) return [...groups][0];
  const g = [...groups].sort().join("+");
  if (g === "mañana+noche" && !hasOther) return "24h";
  if (g === "mañana+tarde" && !hasOther) return "completo";
  return "otros";
}

function monthCounts(pid) {
  const map = byPersonDate().get(pid) || new Map();
  const counts = { mañana: 0, tarde: 0, noche: 0, completo: 0, "24h": 0, otros: 0, libre: 0, vacío: 0 };
  let worked = 0, hours = 0, total = 0;
  const dim = daysInMonth();
  for (let d = 1; d <= dim; d++) {
    const date = fmtDate(state.view.year, state.view.month, d);
    const assigns = map.get(date) || [];
    if (assigns.some(isNtAssignment) || assigns.some(isPermisoAssignment)) continue;
    if (assigns.some(isIncapAssignment)) {
      counts.libre++;
      continue;
    }
    total += assigns.filter((a) => {
      const s = shiftById(a.shift_id);
      return s && !s.is_off && !isMarkerAssignment(a);
    }).length;
    for (const a of assigns) hours += durOf(a);
    counts[classifyDay(assigns)]++;
    const dayUnits = assigns.reduce((sum, a) => {
      const s = shiftById(a.shift_id);
      if (!s || s.is_off || isMarkerAssignment(a)) return sum;
      return sum + ((s.shift_group || "") === "noche" ? 2 : 1);
    }, 0);
    if (dayUnits > 0) worked += dayUnits;
  }
  return { ...counts, worked, hours, total };
}

function taskKeyOf(a) {
  return a.task && a.task.trim() ? a.task.trim() : "Sin tarea";
}

function normalizeTask(t) {
  return taskParts(t).join("/");
}

// El asueto guarda en «task» si es nacional o institucional: eso es solo del backend, nunca se muestra.
function shownTask(a) {
  return isAsuetoAssignment(a) ? "" : normalizeTask(a.task);
}

// «CD/PR», «CD PR» o «CD, PR»: las asignaciones de un mismo día, una por una
function taskParts(t) {
  return String(t || "").toUpperCase().split(/[\s\/,+]+/).map((x) => x.trim()).filter(Boolean);
}

function mergedCode(c) {
  return c === "F" || c === "G" ? "FG" : c;
}

const LETTER_DECOMPOSE = { CD: ["C", "D"], CE: ["C", "E"], HD: ["H", "D"] };

function taskCodesOf(a) {
  const k = taskKeyOf(a);
  if (k === "Sin tarea") return [];
  return taskParts(k).flatMap((c) => LETTER_DECOMPOSE[c] || [c]);
}

function mergedTaskKeyOf(a) {
  const k = taskKeyOf(a);
  return k === "F" || k === "G" ? "FG" : k;
}

const COMBOS = {
  "FG+I": ["FG", "I"],
  "K+H+E": ["K", "H", "E"],
  "C+I": ["C", "I"],
  "B+J": ["B", "J"],
  "A+K": ["A", "K"],
};

function comboCountsFor(pid, members, period) {
  return members.reduce((s, m) => s + taskCountsFor(pid, m, period), 0);
}

function isTaskable(a) {
  const s = shiftById(a.shift_id);
  return s && !s.is_off && !isMarkerAssignment(a);
}

function taskKeysAll() {
  const keys = new Set();
  const all = state.stats ? state.stats.assignments : state.assignments;
  for (const a of all) {
    if (!isTaskable(a)) continue;
    for (const c of taskCodesOf(a)) keys.add(mergedCode(c));
  }
  return [...keys];
}

function statsIntervalRange() {
  if (state.statsInterval && state.statsInterval.length === 2) {
    return [state.statsInterval[0], state.statsInterval[1]];
  }
  const now = new Date();
  const q = Math.floor(now.getMonth() / 3);
  const sm = q * 3;
  const start = fmtDate(now.getFullYear(), sm + 1, 1);
  const em = sm + 3;
  const end = em > 11
    ? fmtDate(now.getFullYear() + 1, 1, 1)
    : fmtDate(now.getFullYear(), em + 1, 1);
  return [start, end];
}

function taskCountsFor(pid, taskKey, period) {
  const mm = memo();
  const ck = `${pid}|${taskKey}|${period}`;
  if (mm.task.has(ck)) return mm.task.get(ck);
  const n = taskCountsCalc(pid, taskKey, period);
  mm.task.set(ck, n);
  return n;
}

function taskCountsCalc(pid, taskKey, period) {
  let list;
  if (period === "mes") {
    list = personMonthAssignments(pid);
    const [ms, me] = monthRange();
    const monthAll = (state.stats ? state.stats.assignments : state.assignments)
      .filter((a) => a.person_id === pid && a.date >= ms && a.date < me);
    const incap = new Set(monthAll.filter(isIncapAssignment).map((a) => a.date));
    const nt = new Set(monthAll.filter(isNtAssignment).concat(monthAll.filter(isPermisoAssignment)).map((a) => a.date));
    return list.filter((a) => isTaskable(a) && !incap.has(a.date) && !nt.has(a.date) && taskCodesOf(a).some((c) => mergedCode(c) === taskKey)).length;
  }
  const all = (state.stats ? state.stats.assignments : []).filter((a) => a.person_id === pid);
  if (period === "año") {
    const y = state.view.year;
    list = all.filter((a) => a.date >= `${y}-01-01` && a.date < `${y + 1}-01-01`);
  } else if (period === "intervalo") {
    const [s, e] = statsIntervalRange();
    list = all.filter((a) => a.date >= s && a.date < e);
  } else {
    list = all;
  }
  const incap = new Set(all.filter(isIncapAssignment).map((a) => a.date));
  const nt = new Set(all.filter(isNtAssignment).concat(all.filter(isPermisoAssignment)).map((a) => a.date));
  return list.filter((a) => isTaskable(a) && !incap.has(a.date) && !nt.has(a.date) && taskCodesOf(a).some((c) => mergedCode(c) === taskKey)).length;
}

function renderTaskTable(pid) {
  const keys = taskKeysAll();
  const rows = keys
    .map((k) => ({
      name: k,
      mes: taskCountsFor(pid, k, "mes"),
      año: taskCountsFor(pid, k, "año"),
      total: taskCountsFor(pid, k, "total"),
    }))
    .filter((r) => r.total > 0 || r.mes > 0 || r.año > 0);
  const { key, dir } = state.taskSort;
  rows.sort((a, b) => {
    if (key === "name") return dir * a.name.localeCompare(b.name, "es");
    return dir * (a[key] - b[key]);
  });
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  return `
    <div class="stats-table-wrap task-wrap">
      <table class="stats-table task-table">
        <thead><tr>
          <th><button class="th-btn" data-k="name">Asignación${arrow("name")}</button></th>
          <th><button class="th-btn" data-k="mes">Mes${arrow("mes")}</button></th>
          <th><button class="th-btn" data-k="año">Año${arrow("año")}</button></th>
          <th><button class="th-btn" data-k="total">Total${arrow("total")}</button></th>
        </tr></thead>
        <tbody>${rows.map((r) => `<tr><td>${esc(r.name)}</td><td>${r.mes}</td><td>${r.año}</td><td>${r.total}</td></tr>`).join("")}</tbody>
      </table>
    </div>
    <div class="stats-export-row"><button class="btn small" onclick="exportTaskTable(${pid})">Exportar tabla PNG</button></div>`;
}

function topCell(taskKey, period) {
  const counts = state.people
    .map((p) => ({ p, c: taskCountsFor(p.id, taskKey, period) }))
    .filter((x) => x.c > 0);
  if (!counts.length) return "—";
  const max = Math.max(...counts.map((x) => x.c));
  const ties = counts.filter((x) => x.c === max);
  if (ties.length > 1) return `Varios [${ties.length}] (${max})`;
  return `${esc(displayName(ties[0].p))} (${ties[0].c})`;
}

function renderTopTable() {
  const keys = taskKeysAll();
  if (!keys.length) return `<div class="empty-note">Sin asignaciones registradas.</div>`;
  const maxCount = (k, period) => Math.max(0, ...state.people.map((p) => taskCountsFor(p.id, k, period)));
  const rows = keys.map((k) => ({ k, mes: maxCount(k, "mes"), intervalo: maxCount(k, "intervalo"), año: maxCount(k, "año"), total: maxCount(k, "total") }));
  const { key, dir } = state.topSort;
  rows.sort((a, b) => (key === "name" ? dir * a.k.localeCompare(b.k, "es") : dir * (a[key] - b[key])));
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  return `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th><button class="th-btn" data-table="top" data-k="name">Asignación${arrow("name")}</button></th>
          <th><button class="th-btn" data-table="top" data-k="mes">Mes${arrow("mes")}</button></th>
          <th><button class="th-btn" data-table="top" data-k="intervalo">Intervalo${arrow("intervalo")}</button></th>
          <th><button class="th-btn" data-table="top" data-k="año">Año${arrow("año")}</button></th>
          <th><button class="th-btn" data-table="top" data-k="total">Total${arrow("total")}</button></th>
        </tr></thead>
        <tbody>${rows.map((r) => `
          <tr class="top-row" onclick="showTaskPanel(${jsArg(r.k)})" title="Ver personas con esta asignación">
            <td>${esc(r.k)}</td>
            <td>${topCell(r.k, "mes")}</td>
            <td>${topCell(r.k, "intervalo")}</td>
            <td>${topCell(r.k, "año")}</td>
            <td>${topCell(r.k, "total")}</td>
          </tr>`).join("")}</tbody>
      </table>
    </div>
    <div class="stats-export-row">
      <button class="btn small" onclick="exportTopTable()">Exportar tabla PNG</button>
    </div>`;
}

function comboPanelRows(comboKey, scope) {
  const members = COMBOS[comboKey] || [];
  if (scope !== "all") {
    const pid = state.activePersonId;
    return members.map((m) => ({
      p: "",
      m,
      mes: taskCountsFor(pid, m, "mes"),
      año: taskCountsFor(pid, m, "año"),
      total: taskCountsFor(pid, m, "total"),
    }));
  }
  return members.map((m) => {
    const counts = state.people
      .map((p) => ({
        p,
        mes: taskCountsFor(p.id, m, "mes"),
        año: taskCountsFor(p.id, m, "año"),
        total: taskCountsFor(p.id, m, "total"),
      }))
      .filter((x) => x.total > 0);
    if (!counts.length) return { p: "—", m, mes: 0, año: 0, total: 0 };
    const maxMes = Math.max(...counts.map((x) => x.mes));
    const ties = counts.filter((x) => x.mes === maxMes);
    return {
      p: ties.length > 1 ? `Varios [${ties.length}]` : displayName(ties[0].p),
      m,
      mes: ties.reduce((s, x) => s + x.mes, 0),
      año: ties.reduce((s, x) => s + x.año, 0),
      total: ties.reduce((s, x) => s + x.total, 0),
    };
  });
}

function comboTopPerson(comboKey) {
  const members = COMBOS[comboKey] || [];
  let best = null;
  let ties = [];
  for (const p of state.people) {
    const sum = members.reduce((s, m) => s + taskCountsFor(p.id, m, "total"), 0);
    if (sum <= 0) continue;
    if (!best || sum > best.sum) { best = { p, sum }; ties = [{ p, sum }]; }
    else if (sum === best.sum) ties.push({ p, sum });
  }
  if (!best) return null;
  return ties.length > 1
    ? { label: `Varios [${ties.length}]`, sum: best.sum }
    : { label: displayName(best.p), sum: best.sum };
}

function renderComboTable(pid) {
  const { key, dir } = state.comboSort;
  const entries = Object.keys(COMBOS);
  const rows = entries.map((name) => {
    const members = COMBOS[name];
    const cellOf = (period) => {
      const counts = state.people
        .map((p) => ({ p, c: comboCountsFor(p.id, members, period) }))
        .filter((x) => x.c > 0);
      if (!counts.length) return "—";
      const max = Math.max(...counts.map((x) => x.c));
      const ties = counts.filter((x) => x.c === max);
      if (ties.length > 1) return `Varios [${ties.length}] (${max})`;
      return `${esc(displayName(ties[0].p))} (${ties[0].c})`;
    };
    const sortVal = (period) => {
      const counts = state.people
        .map((p) => ({ p, c: comboCountsFor(p.id, members, period) }))
        .filter((x) => x.c > 0);
      return counts.reduce((s, x) => s + x.c, 0);
    };
    if (pid != null) {
      return {
        name,
        mes: comboCountsFor(pid, members, "mes"),
        año: comboCountsFor(pid, members, "año"),
        total: comboCountsFor(pid, members, "total"),
      };
    }
    return { name, mes: cellOf("mes"), intervalo: cellOf("intervalo"), año: cellOf("año"), total: cellOf("total"), _mes: sortVal("mes"), _intervalo: sortVal("intervalo"), _año: sortVal("año"), _total: sortVal("total") };
  });
  rows.sort((a, b) => {
    if (key === "name") return dir * a.name.localeCompare(b.name, "es");
    const ka = key === "mes" || key === "intervalo" || key === "año" || key === "total" ? `_${key}` : key;
    return dir * ((a[ka] ?? 0) - (b[ka] ?? 0));
  });
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  return `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th><button class="th-btn" data-table="combo" data-k="name">Combinación${arrow("name")}</button></th>
          <th><button class="th-btn" data-table="combo" data-k="mes">Mes${arrow("mes")}</button></th>
          ${pid == null ? `<th><button class="th-btn" data-table="combo" data-k="intervalo">Intervalo${arrow("intervalo")}</button></th>` : ""}
          <th><button class="th-btn" data-table="combo" data-k="año">Año${arrow("año")}</button></th>
          <th><button class="th-btn" data-table="combo" data-k="total">Total${arrow("total")}</button></th>
        </tr></thead>
        <tbody>${rows.map((r) => `
          <tr class="top-row" onclick="showComboPanel(${jsArg(r.name)}, ${pid != null ? "'me'" : "'all'"})" title="Ver detalle de la combinación">
            <td>${esc(r.name)}</td>
            <td>${r.mes}</td>
            ${pid == null ? `<td>${r.intervalo}</td>` : ""}
            <td>${r.año}</td>
            <td>${r.total}</td>
          </tr>`).join("")}</tbody>
      </table>
    </div>
    <div class="stats-export-row"><button class="btn small" onclick="exportComboTable(${pid == null ? "null" : pid})">Exportar tabla PNG</button></div>`;
}

function showComboPanel(comboKey, scope) {
  const prev = currentPanelDesc();
  const same = prev && prev.type === "combo" && prev.key === comboKey && prev.scope === scope;
  if (prev && !same) state.modalStack.push(prev);
  state.comboPanelKey = comboKey;
  state.comboPanelScope = scope;
  state.panelTaskKey = null;
  const rows = comboPanelRows(comboKey, scope);
  const { key, dir } = state.comboPanelSort;
  rows.sort((a, b) => {
    if (key === "persona") return dir * a.p.localeCompare(b.p, "es");
    if (key === "name") return dir * a.m.localeCompare(b.m, "es");
    return dir * (a[key] - b[key]);
  });
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  const top = scope === "all" ? comboTopPerson(comboKey) : null;
  const topHtml = top
    ? `<div class="combo-top">Quien más suma esta combinación: <strong>${esc(top.label)}</strong> (${top.sum})</div>`
    : "";
  const head = scope === "all"
    ? `<th><button class="th-btn" data-k="persona" onclick="comboPanelSortBy('persona')">Persona${arrow("persona")}</button></th>`
    : "";
  openModal(`Combinación ${esc(comboKey)}`, `
    ${topHtml}
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          ${head}
          <th><button class="th-btn" data-k="name" onclick="comboPanelSortBy('name')">Asignación${arrow("name")}</button></th>
          <th><button class="th-btn" data-k="mes" onclick="comboPanelSortBy('mes')">Mes${arrow("mes")}</button></th>
          <th><button class="th-btn" data-k="año" onclick="comboPanelSortBy('año')">Año${arrow("año")}</button></th>
          <th><button class="th-btn" data-k="total" onclick="comboPanelSortBy('total')">Total${arrow("total")}</button></th>
        </tr></thead>
        <tbody>${rows.map((r) => {
          return `<tr>${scope === "all" ? `<td>${esc(r.p)}</td>` : ""}<td class="top-row" onclick="showTaskPanel(${jsArg(r.m)})" title="Ver estadísticas de esta asignación">${esc(r.m)}</td><td>${r.mes}</td><td>${r.año}</td><td>${r.total}</td></tr>`;
        }).join("")}</tbody>
      </table>
    </div>
    <div class="panel-export-row">
      <button class="btn" onclick="exportComboPanel(${jsArg(comboKey)})">Exportar imagen PNG</button>
    </div>`);
}

function comboPanelSortBy(k) {
  if (state.comboPanelSort.key === k) state.comboPanelSort.dir = -state.comboPanelSort.dir;
  else state.comboPanelSort = { key: k, dir: 1 };
  showComboPanel(state.comboPanelKey, state.comboPanelScope);
}

function exportComboPanel(comboKey) {
  const dark = state.settings.theme !== "light";
  const pal = {
    bg: dark ? "#14161a" : "#f4f5f7",
    bg2: dark ? "#1d2026" : "#ffffff",
    fg: dark ? "#e8eaed" : "#20242c",
    muted: dark ? "#9aa0a8" : "#6a7078",
    border: dark ? "#333842" : "#d5d9e0",
  };
  const scope = state.comboPanelScope;
  const data = comboPanelRows(comboKey, scope);
  const isAll = scope === "all";
  const headers = isAll ? ["Persona", "Asignación", "Mes", "Año", "Total"] : ["Asignación", "Mes", "Año", "Total"];
  const rows = data.map((r) => (isAll ? [r.p, r.m, r.mes, r.año, r.total] : [r.m, r.mes, r.año, r.total]));
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  const margin = 24;
  const top = isAll ? comboTopPerson(comboKey) : null;
  const topTxt = top ? ` · Más: ${top.label} (${top.sum})` : "";
  const title = `Combinación ${comboKey} — ${MONTHS[state.view.month - 1]} ${state.view.year}${topTxt}${exportSuffix().replace(/_/g, " — ")}`;
  ctx.font = "bold 16px Segoe UI, sans-serif";
  const tableW = measureCanvasTableW(ctx, headers, rows);
  const width = Math.ceil(margin * 2 + Math.max(ctx.measureText(title).width, tableW));
  const rowH = 26;
  const height = margin + 30 + rowH * (rows.length + 1) + margin;
  canvas.width = width;
  canvas.height = height;
  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);
  ctx.fillStyle = pal.fg;
  ctx.textAlign = "center";
  ctx.fillText(title, width / 2, margin + 20);
  canvasTable(ctx, pal, width / 2 - tableW / 2, margin + 30, headers, rows);
  return canvas;
}

function exportStatsImage() {
  const canvas = buildStatsCanvas();
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_stats_${state.view.year}-${pad(state.view.month)}${exportSuffix()}.png`;
  link.click();
}

function downloadTablePNG(title, headers, rows, file) {
  const dark = state.settings.theme !== "light";
  const pal = {
    bg: dark ? "#14161a" : "#f4f5f7",
    bg2: dark ? "#1d2026" : "#ffffff",
    fg: dark ? "#e8eaed" : "#20242c",
    muted: dark ? "#9aa0a8" : "#6a7078",
    border: dark ? "#333842" : "#d5d9e0",
  };
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  const margin = 24;
  ctx.font = "bold 16px Segoe UI, sans-serif";
  const tableW = measureCanvasTableW(ctx, headers, rows);
  const width = Math.ceil(margin * 2 + Math.max(ctx.measureText(title).width, tableW));
  const rowH = 26;
  const height = margin + 30 + rowH * (rows.length + 1) + margin;
  canvas.width = width;
  canvas.height = height;
  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);
  ctx.fillStyle = pal.fg;
  ctx.textAlign = "center";
  ctx.fillText(title, width / 2, margin + 20);
  canvasTable(ctx, pal, width / 2 - tableW / 2, margin + 30, headers, rows);
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `${file}.png`;
  link.click();
}

function exportTaskTable(pid) {
  const person = personById(pid);
  const keys = taskKeysAll();
  const rows = keys
    .map((k) => ({ name: k, mes: taskCountsFor(pid, k, "mes"), año: taskCountsFor(pid, k, "año"), total: taskCountsFor(pid, k, "total") }))
    .filter((r) => r.total > 0 || r.mes > 0 || r.año > 0)
    .sort((a, b) => b.total - a.total || a.name.localeCompare(b.name, "es"));
  downloadTablePNG(
    `Asignaciones de ${person ? person.name : "?"} — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`,
    ["Asignación", "Mes", "Año", "Total"],
    rows.map((r) => [r.name, r.mes, r.año, r.total]),
    `shifter_asignaciones_${pid}_${state.view.year}-${pad(state.view.month)}${exportSuffix()}`
  );
}

function exportTopTable() {
  const keys = taskKeysAll();
  const rows = keys.map((k) => [k, topCell(k, "mes"), topCell(k, "intervalo"), topCell(k, "año"), topCell(k, "total")]);
  downloadTablePNG(
    `Personas por asignación — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`,
    ["Asignación", "Mes", "Intervalo", "Año", "Total"],
    rows,
    `shifter_por_asignacion_${state.view.year}-${pad(state.view.month)}${exportSuffix()}`
  );
}

function exportPeopleTable() {
  const rows = peopleMonthRows();
  downloadTablePNG(
    `Personas — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`,
    ["Persona", "Días trabajados", "Horas", "M", "N", "T", "Mañana/Tarde", "24h", "Libre", "Asueto h", "Asignaciones"],
    rows.map((x) => [x.name, x.m.worked, fmtHours(x.m.hours), x.m.mañana, x.m.noche, x.m.tarde, x.m.completo, x.m["24h"], x.m.libre, x.asu.days ? `${fmtHours(x.asu.hours)} (${x.asu.days}d)` : "0", x.m.total]),
    `shifter_personas_${state.view.year}-${pad(state.view.month)}${exportSuffix()}`
  );
}

function exportTurnosTable() {
  const rows = turnoYearRows();
  const cell = (r, k) => `${r.intervalo[k]} / ${r.año[k]} / ${r.total[k]}`;
  downloadTablePNG(
    `Turnos por persona — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`,
    ["Persona", "Mañana", "Noche", "Tarde", "Mañana/Tarde", "24h", "Asueto d"],
    rows.map((r) => [displayName(r.p), cell(r, "mañana"), cell(r, "noche"), cell(r, "tarde"), cell(r, "completo"), cell(r, "24h"), cell(r, "asueto")]),
    `shifter_turnos_${state.view.year}-${pad(state.view.month)}${exportSuffix()}`
  );
}

function exportComboTable(pid) {
  const entries = Object.keys(COMBOS);
  const rows = entries.map((name) => {
    const members = COMBOS[name];
    if (pid != null) {
      return [name, comboCountsFor(pid, members, "mes"), comboCountsFor(pid, members, "año"), comboCountsFor(pid, members, "total")];
    }
    const cellOf = (period) => {
      const counts = state.people
        .map((p) => ({ p, c: comboCountsFor(p.id, members, period) }))
        .filter((x) => x.c > 0);
      if (!counts.length) return "—";
      const max = Math.max(...counts.map((x) => x.c));
      const ties = counts.filter((x) => x.c === max);
      if (ties.length > 1) return `Varios [${ties.length}] (${max})`;
      return `${displayName(ties[0].p)} (${ties[0].c})`;
    };
    return [name, cellOf("mes"), cellOf("intervalo"), cellOf("año"), cellOf("total")];
  });
  downloadTablePNG(
    `Combinaciones — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`,
    pid != null ? ["Combinación", "Mes", "Año", "Total"] : ["Combinación", "Mes", "Intervalo", "Año", "Total"],
    rows,
    `shifter_combinaciones_${state.view.year}-${pad(state.view.month)}${exportSuffix()}`
  );
}

function asuetoStats(pid) {
  const map = byPersonDate().get(pid) || new Map();
  let hours = 0;
  let days = 0;
  for (const [date, arr] of map) {
    if (arr.some(isIncapAssignment)) continue;
    const as = arr.find((a) => {
      const s = shiftById(a.shift_id);
      return s && (s.shift_group || "") === "asueto";
    });
    if (!as) continue;
    const co = arr.find((a) => {
      const s = shiftById(a.shift_id);
      if (!s) return false;
      const g = s.shift_group || "";
      return g === "mañana" || g === "tarde" || g === "noche" || g === "descanso";
    });
    if (!co) continue;
    days++;
    const s = shiftById(co.shift_id);
    const g = s.shift_group || "";
    if (g === "noche") hours += 9 * 60;
    else if (g === "descanso") hours += 7 * 60;
    else hours += durOf(co);
  }
  return { hours, days };
}

function periodAssignments(pid, period) {
  if (period === "mes") return personMonthAssignments(pid);
  const all = (state.stats ? state.stats.assignments : []).filter((a) => a.person_id === pid);
  if (period === "año") {
    const y = state.view.year;
    return all.filter((a) => a.date >= `${y}-01-01` && a.date < `${y + 1}-01-01`);
  }
  if (period === "intervalo") {
    const [s, e] = statsIntervalRange();
    return all.filter((a) => a.date >= s && a.date < e);
  }
  return all;
}

function turnoCountsPeriod(pid, period) {
  const mm = memo();
  const ck = `${pid}|${period}`;
  if (mm.turno.has(ck)) return mm.turno.get(ck);
  const r = turnoCountsCalc(pid, period);
  mm.turno.set(ck, r);
  return r;
}

function turnoCountsCalc(pid, period) {
  const counts = { mañana: 0, tarde: 0, noche: 0, completo: 0, "24h": 0, libre: 0 };
  const by = new Map();
  for (const a of periodAssignments(pid, period)) {
    if (!by.has(a.date)) by.set(a.date, []);
    by.get(a.date).push(a);
  }
  for (const [, assigns] of by) {
    if (assigns.some(isNtAssignment) || assigns.some(isPermisoAssignment)) continue;
    if (assigns.some(isIncapAssignment)) { counts.libre++; continue; }
    const key = classifyDay(assigns);
    if (key in counts) counts[key]++;
  }
  return counts;
}

function workedPeriodCount(pid, period) {
  const by = new Map();
  for (const a of periodAssignments(pid, period)) {
    if (!by.has(a.date)) by.set(a.date, []);
    by.get(a.date).push(a);
  }
  let units = 0;
  for (const [, assigns] of by) {
    if (assigns.some(isNtAssignment) || assigns.some(isPermisoAssignment)) continue;
    if (assigns.some(isIncapAssignment)) continue;
    units += assigns.reduce((sum, a) => {
      const s = shiftById(a.shift_id);
      if (!s || s.is_off || isMarkerAssignment(a)) return sum;
      return sum + ((s.shift_group || "") === "noche" ? 2 : 1);
    }, 0);
  }
  return units;
}

function asuetoPeriodDays(pid, period) {
  const by = new Map();
  for (const a of periodAssignments(pid, period)) {
    if (!by.has(a.date)) by.set(a.date, []);
    by.get(a.date).push(a);
  }
  let days = 0;
  for (const [, arr] of by) {
    if (arr.some(isNtAssignment) || arr.some(isPermisoAssignment)) continue;
    if (arr.some(isIncapAssignment)) continue;
    if (arr.some(isAsuetoAssignment)) days++;
  }
  return days;
}

function incapPeriodDays(pid, period) {
  const by = new Map();
  for (const a of periodAssignments(pid, period)) {
    if (!by.has(a.date)) by.set(a.date, []);
    by.get(a.date).push(a);
  }
  let days = 0;
  for (const [, arr] of by) {
    if (arr.some(isNtAssignment) || arr.some(isPermisoAssignment)) continue;
    if (arr.some(isIncapAssignment)) days++;
  }
  return days;
}

function paintedPeriodDays(pid, period) {
  return new Set(periodAssignments(pid, period).map((a) => a.date)).size;
}

function paintedGapsSummary(ppl) {
  const dates = new Set();
  for (const p of ppl) {
    for (const a of periodAssignments(p.id, "total")) dates.add(a.date);
  }
  if (!dates.size) return "Sin turnos pintados.";
  const sorted = [...dates].sort();
  const [y0, m0] = sorted[0].split("-").map(Number);
  const now = new Date();
  let ym = y0 * 12 + (m0 - 1);
  const curYM = now.getFullYear() * 12 + now.getMonth();
  const gaps = [];
  let painted = 0;
  while (ym <= curYM) {
    const y = Math.floor(ym / 12);
    const m = ym % 12 + 1;
    const isCur = y === now.getFullYear() && m === now.getMonth() + 1;
    const dim = isCur ? now.getDate() : new Date(y, m, 0).getDate();
    const prefix = `${y}-${pad(m)}`;
    const count = sorted.filter((d) => d.startsWith(prefix) && (!isCur || Number(d.slice(8)) <= dim)).length;
    painted += count;
    if (count < dim) gaps.push(`${MONTHS[m - 1]} ${y} (${dim - count})`);
    ym++;
  }
  const lastMonth = MONTHS[now.getMonth()];
  if (!gaps.length) {
    return `✔ Desde ${MONTHS[m0 - 1]} ${y0} hasta ${lastMonth} ${now.getFullYear()}: todos los días pintados (${painted} días).`;
  }
  return `Faltan días por pintar en: ${gaps.join(", ")}.`;
}

function turnoPanelData(ppl) {
  const sumOf = (period, key) => ppl.reduce((s, p) => s + turnoCountsPeriod(p.id, period)[key], 0);
  const daysOf = (period) => {
    const w = ppl.reduce((s, p) => s + workedPeriodCount(p.id, period), 0);
    const i = ppl.reduce((s, p) => s + incapPeriodDays(p.id, period), 0);
    return `${w} / ${w + i}`;
  };
  const paintedOf = (period) => ppl.reduce((s, p) => s + paintedPeriodDays(p.id, period), 0);
  const asuetoOf = (period) => ppl.reduce((s, p) => s + asuetoPeriodDays(p.id, period), 0);
  const incapOf = (period) => ppl.reduce((s, p) => s + incapPeriodDays(p.id, period), 0);
  return {
    cellOf: (key) => `${sumOf("año", key)} / ${sumOf("total", key)}`,
    daysOf,
    paintedOf,
    asuetoOf,
    incapOf,
  };
}

function showTurnoPanel(pid) {
  const ppl = pid == null ? state.people : [personById(pid)].filter(Boolean);
  const person = pid != null ? personById(pid) : null;
  const d = turnoPanelData(ppl);
  const title = pid == null ? "Turnos de todos — año / total" : `Turnos de ${person ? esc(labelOf(person)) : "?"} — año / total`;
  openModal(title, `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th>Persona</th><th>Días trabajados</th><th>Días pintados</th><th>M</th><th>N</th><th>T</th><th>Mañana/Tarde</th><th>24h</th><th>Libre</th><th>Asueto d</th><th>Incapacidades d</th>
        </tr></thead>
        <tbody><tr>
          <td>${pid == null ? "Todos" : person ? esc(labelOf(person)) : "?"}</td>
          <td>${d.daysOf("total")}</td>
          <td>${d.paintedOf("año")} / ${d.paintedOf("total")}</td>
          <td>${d.cellOf("mañana")}</td>
          <td>${d.cellOf("noche")}</td>
          <td>${d.cellOf("tarde")}</td>
          <td>${d.cellOf("completo")}</td>
          <td>${d.cellOf("24h")}</td>
          <td>${d.cellOf("libre")}</td>
          <td>${d.asuetoOf("año")} / ${d.asuetoOf("total")}</td>
          <td>${d.incapOf("año")} / ${d.incapOf("total")}</td>
        </tr></tbody>
      </table>
    </div>
    <div class="combo-top">${esc(paintedGapsSummary(ppl))}</div>
    <h4 class="stats-sub">Asignaciones — número de veces</h4>
    ${assignmentBarChart(ppl)}
    <div class="panel-export-row">
      <button class="btn" onclick="exportTurnoPanel(${pid == null ? "null" : pid})">Exportar imagen PNG</button>
    </div>`);
}

function assignmentBarChart(ppl) {
  const keys = taskKeysAll();
  const rows = keys
    .map((k) => ({ k, c: ppl.reduce((s, p) => s + taskCountsFor(p.id, k, "total"), 0) }))
    .filter((x) => x.c > 0)
    .sort((a, b) => b.c - a.c);
  if (!rows.length) return `<div class="empty-note">Sin asignaciones registradas.</div>`;
  const max = rows[0].c;
  return `<div class="bar-chart">${rows.map((x) => `
    <div class="bar-row">
      <span class="bar-label">${esc(x.k)}</span>
      <div class="bar-track"><div class="bar-fill" style="width:${((x.c / max) * 100).toFixed(1)}%"></div></div>
      <span class="bar-val">${x.c}</span>
    </div>`).join("")}</div>`;
}

function exportTurnoPanel(pid) {
  const ppl = pid == null ? state.people : [personById(pid)].filter(Boolean);
  const person = pid != null ? personById(pid) : null;
  const d = turnoPanelData(ppl);
  const dark = state.settings.theme !== "light";
  const pal = {
    bg: dark ? "#14161a" : "#f4f5f7",
    bg2: dark ? "#1d2026" : "#ffffff",
    fg: dark ? "#e8eaed" : "#20242c",
    muted: dark ? "#9aa0a8" : "#6a7078",
    border: dark ? "#333842" : "#d5d9e0",
  };
  const who = pid == null ? "Todos" : person ? person.name : "?";
  const title = `Turnos de ${who} — año / total — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`;
  const headers = ["Métrica", "Año", "Total"];
  const rows = [
    ["Días trabajados", d.daysOf("año"), d.daysOf("total")],
    ["Días pintados", d.paintedOf("año"), d.paintedOf("total")],
    ["Mañana", d.cellOf("mañana").split(" / ")[0], d.cellOf("mañana").split(" / ")[1]],
    ["Noche", d.cellOf("noche").split(" / ")[0], d.cellOf("noche").split(" / ")[1]],
    ["Tarde", d.cellOf("tarde").split(" / ")[0], d.cellOf("tarde").split(" / ")[1]],
    ["Mañana/Tarde", d.cellOf("completo").split(" / ")[0], d.cellOf("completo").split(" / ")[1]],
    ["24h", d.cellOf("24h").split(" / ")[0], d.cellOf("24h").split(" / ")[1]],
    ["Libre", d.cellOf("libre").split(" / ")[0], d.cellOf("libre").split(" / ")[1]],
    ["Asueto d", d.asuetoOf("año"), d.asuetoOf("total")],
    ["Incapacidades d", d.incapOf("año"), d.incapOf("total")],
  ];
  const keys = taskKeysAll();
  const counts = keys
    .map((k) => [k, ppl.reduce((s, p) => s + taskCountsFor(p.id, k, "total"), 0)])
    .filter((x) => x[1] > 0)
    .sort((a, b) => b[1] - a[1]);
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  const margin = 24;
  ctx.font = "bold 16px Segoe UI, sans-serif";
  const tableW = measureCanvasTableW(ctx, headers, rows);
  const width = Math.ceil(margin * 2 + Math.max(ctx.measureText(title).width, tableW));
  const rowH = 26;
  const countRows = counts.length ? counts.length + 1 : 0;
  const summaryH = 46;
  const height = margin + 30 + rowH * (rows.length + 1) + summaryH + (countRows ? rowH * countRows + 20 : 0) + margin;
  canvas.width = width;
  canvas.height = height;
  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);
  ctx.fillStyle = pal.fg;
  ctx.textAlign = "center";
  ctx.fillText(title, width / 2, margin + 20);
  let y = margin + 30;
  canvasTable(ctx, pal, width / 2 - tableW / 2, y, headers, rows);
  y += rowH * (rows.length + 1) + 14;
  ctx.font = "13px Segoe UI, sans-serif";
  ctx.fillStyle = pal.muted;
  const summary = paintedGapsSummary(ppl);
  const lines = [];
  let line = "";
  for (const w of summary.split(" ")) {
    if (ctx.measureText(line + " " + w).width > width - margin * 2) { lines.push(line); line = w; }
    else line = line ? line + " " + w : w;
  }
  if (line) lines.push(line);
  lines.forEach((l, i) => ctx.fillText(l, width / 2, y + i * 18));
  y += lines.length * 18 + 12;
  if (countRows) {
    const headers2 = ["Asignación", "Veces"];
    const rows2 = counts.map((c) => [c[0], c[1]]);
    canvasTable(ctx, pal, width / 2 - measureCanvasTableW(ctx, headers2, rows2) / 2, y, headers2, rows2);
  }
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_turnos_${who.replace(/[^\w]+/g, "_").toLowerCase()}_${state.view.year}-${pad(state.view.month)}${exportSuffix()}.png`;
  link.click();
}

function peopleMonthRows() {
  const { key, dir } = state.peopleSort;
  const rows = state.people.map((p) => {
    const m = monthCounts(p.id);
    const asu = asuetoStats(p.id);
    return {
      p, m, asu,
      name: displayName(p),
      worked: m.worked, hours: m.hours, mañana: m.mañana, noche: m.noche, tarde: m.tarde,
      completo: m.completo, h24: m["24h"], libre: m.libre, asueto: asu.hours, total: m.total,
    };
  });
  rows.sort((a, b) => (key === "name"
    ? dir * a.name.localeCompare(b.name, "es")
    : dir * ((a[key] ?? 0) - (b[key] ?? 0))));
  return rows;
}

function renderMoreLess(kind, total) {
  if (total <= 10) return "";
  const shown = Math.min(state.statsLimit, total);
  return `<div class="stats-more">
    <span class="cnt">${shown} de ${total} personas</span>
    ${state.statsLimit > 10 ? `<button class="btn small" id="less-${kind}">Mostrar menos</button>` : ""}
    ${state.statsLimit < total ? `<button class="btn small" id="more-${kind}">Mostrar 10 más</button>` : ""}
  </div>`;
}

function turnoYearRows() {
  const { key, dir } = state.turnoSort;
  const rows = state.people.map((p) => {
    const intervalo = { ...turnoCountsPeriod(p.id, "intervalo"), asueto: asuetoPeriodDays(p.id, "intervalo") };
    const año = { ...turnoCountsPeriod(p.id, "año"), asueto: asuetoPeriodDays(p.id, "año") };
    const total = { ...turnoCountsPeriod(p.id, "total"), asueto: asuetoPeriodDays(p.id, "total") };
    return { p, intervalo, año, total };
  });
  rows.sort((a, b) => (key === "name"
    ? dir * displayName(a.p).localeCompare(displayName(b.p), "es")
    : dir * (a.total[key] - b.total[key])));
  return rows;
}

function renderTurnoYearTable() {
  const { key, dir } = state.turnoSort;
  const rows = turnoYearRows();
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  const cellOf = (r, k) => `${r.intervalo[k]} / ${r.año[k]} / ${r.total[k]}`;
  return `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th><button class="th-btn" data-table="turnos" data-k="name">Persona${arrow("name")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="mañana">Mañana${arrow("mañana")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="noche">Noche${arrow("noche")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="tarde">Tarde${arrow("tarde")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="completo">Mañana/Tarde${arrow("completo")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="24h">24h${arrow("24h")}</button></th>
          <th><button class="th-btn" data-table="turnos" data-k="asueto">Asueto d${arrow("asueto")}</button></th>
        </tr></thead>
        <tbody>${rows.slice(0, state.statsLimit).map((r) => `
          <tr class="top-row" onclick="showTurnoPanel(${r.p.id})" title="Ver turnos de todos (intervalo / año / total)">
            <td>${esc(labelOf(r.p))}</td>
            <td>${cellOf(r, "mañana")}</td>
            <td>${cellOf(r, "noche")}</td>
            <td>${cellOf(r, "tarde")}</td>
            <td>${cellOf(r, "completo")}</td>
            <td>${cellOf(r, "24h")}</td>
            <td>${cellOf(r, "asueto")}</td>
          </tr>`).join("")}</tbody>
      </table>
    </div>
    ${renderMoreLess("turnos", rows.length)}
    <div class="stats-export-row"><button class="btn small" onclick="exportTurnosTable()">Exportar tabla PNG</button></div>`;
}

function renderStats() {
  // Opciones → Avanzado → Nuevas estadísticas (experimental, en stats_v2.js)
  if (state.settings.stats_v2 === "1" && window.renderStatsV2) return window.renderStatsV2();
  const el = $("#statsContent");
  const active = personById(state.activePersonId) || state.people[0];
  const dim = daysInMonth();
  let html = `
    <div class="stats-head-row">
      <h3 class="stats-title">Estadísticas de ${MONTHS[state.view.month - 1]} ${state.view.year}</h3>
      <div class="seg">
        <button id="segOne" class="seg-btn ${!state.statsAll ? "on" : ""}">Individual</button>
        <button id="segAll" class="seg-btn ${state.statsAll ? "on" : ""}">Todos</button>
      </div>
    </div>`;
  if (!state.statsAll) {
    if (!active) {
      html += `<div class="empty-note">Sin personas</div>`;
    } else {
      const m = monthCounts(active.id);
      const avg = m.worked ? fmtHours(m.hours / m.worked) : "0h";
      const asueto = asuetoStats(active.id);
      html += `
        <h4 class="stats-sub">${esc(labelOf(active))}</h4>
        <div class="stat-cards">
          <div class="stat-chip-card"><span class="val">${m.worked}</span><span class="lbl">días trabajados / ${dim}</span></div>
          <div class="stat-chip-card"><span class="val">${fmtHours(m.hours)}</span><span class="lbl">horas del mes</span></div>
          <div class="stat-chip-card"><span class="val">${m.total}</span><span class="lbl">asignaciones</span></div>
          <div class="stat-chip-card"><span class="val">${avg}</span><span class="lbl">media por día trabajado</span></div>
        </div>
        <div class="stat-combos">
          <span class="combo" style="border-color:#f6a92b">M ${m.mañana}</span>
          <span class="combo" style="border-color:#e8753a">T ${m.tarde}</span>
          <span class="combo" style="border-color:#7b6cf0">N ${m.noche}</span>
          <span class="combo" style="border-color:#34d399">Mañana/Tarde ${m.completo}</span>
          <span class="combo" style="border-color:#2dd4bf">24h ${m["24h"]}</span>
          <span class="combo" style="border-color:#9aa0a6">Libre ${m.libre}</span>
          ${m.otros ? `<span class="combo" style="border-color:#8a8a8a">Otros ${m.otros}</span>` : ""}
          ${asueto.days ? `<span class="combo" style="border-color:#2dd4bf">Asueto ${asueto.days}d · ${fmtHours(asueto.hours)}</span>` : ""}
        </div>
        <h4 class="stats-sub">Asignaciones de ${esc(displayName(active))} — mes, año y total</h4>
        ${renderTaskTable(active.id)}
        <h4 class="stats-sub">Combinaciones de ${esc(displayName(active))} — mes, año y total</h4>
        ${renderComboTable(active.id)}`;
    }
  } else {
    const { key } = state.peopleSort;
    const rows = peopleMonthRows();
    const maxN = Math.max(0, ...rows.map((r) => r.m.noche));
    const maxAsueto = Math.max(0, ...rows.map((r) => r.asu.hours));
    const arrow = (k) => (key === k ? (state.peopleSort.dir > 0 ? " ▲" : " ▼") : "");
    const th = (k, label) => `<th><button class="th-btn" data-table="people" data-k="${k}">${label}${arrow(k)}</button></th>`;
    const visible = rows.slice(0, state.statsLimit);
    html += `<div class="stats-table-wrap"><table class="stats-table">
      <thead><tr>
        ${th("name", "Persona")}${th("worked", "Días trabajados")}${th("hours", "Horas")}${th("mañana", "M")}${th("noche", "N")}${th("tarde", "T")}${th("completo", "Mañana/Tarde")}${th("h24", "24h")}${th("libre", "Libre")}${th("asueto", "Asueto h")}${th("total", "Asignaciones")}
      </tr></thead><tbody>`;
    for (const x of visible) {
      const m = x.m;
      const topN = m.noche === maxN && maxN > 0 ? " top" : "";
      const topA = x.asu.hours === maxAsueto && maxAsueto > 0 ? " top" : "";
      html += `<tr class="${active && x.p.id === active.id ? "sel" : ""} top-row" onclick="showTurnoPanel(${x.p.id})" title="Ver año y total de esta persona">
        <td>${esc(labelOf(x.p))}</td>
        <td>${m.worked}</td>
        <td>${fmtHours(m.hours)}</td>
        <td>${m.mañana}</td>
        <td class="${topN}">${m.noche}</td>
        <td>${m.tarde}</td>
        <td>${m.completo}</td>
        <td>${m["24h"]}</td>
        <td>${m.libre}</td>
        <td class="${topA}">${x.asu.days ? `${fmtHours(x.asu.hours)} (${x.asu.days}d)` : "0"}</td>
        <td>${m.total}</td>
      </tr>`;
    }
    html += `</tbody></table></div>`;
    html += renderMoreLess("people", rows.length);
    html += `<div class="stats-export-row"><button class="btn small" onclick="exportPeopleTable()">Exportar tabla PNG</button></div>`;
    const [ivS, ivE] = statsIntervalRange();
    const ivTo = (() => { const d = new Date(ivE); d.setDate(d.getDate() - 1); return fmtDate(d.getFullYear(), d.getMonth() + 1, d.getDate()); })();
    html += `<div class="stats-interval">
      <span class="lbl">Intervalo:</span>
      <input type="date" id="fIntFrom" value="${esc(ivS)}">
      <span class="sep">→</span>
      <input type="date" id="fIntTo" value="${esc(ivTo)}">
      <button class="btn" id="fIntApply">Aplicar</button>
      <button class="btn" id="fIntTrim">Trimestre actual</button>
    </div>`;
    html += `<h4 class="stats-sub">Personas por asignación (mes / intervalo / año / total)</h4>`;
    html += renderTopTable();
    html += `<h4 class="stats-sub">Turnos por persona (intervalo / año / total) — click para ver todos</h4>`;
    html += renderTurnoYearTable();
    html += `<h4 class="stats-sub">Personas por combinación (mes / intervalo / año / total)</h4>`;
    html += renderComboTable(null);
  }
  el.innerHTML = html;
  $("#segOne").addEventListener("click", () => {
    state.statsAll = false;
    try { localStorage.setItem("shifter_section", "stats_me"); } catch (e) {}
    render();
  });
  $("#segAll").addEventListener("click", () => {
    state.statsAll = true;
    try { localStorage.setItem("shifter_section", "stats_all"); } catch (e) {}
    render();
  });
  el.querySelectorAll(".th-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const k = btn.dataset.k;
      const table = btn.dataset.table || "task";
      const sort = table === "top" ? state.topSort
        : table === "turnos" ? state.turnoSort
        : table === "combo" ? state.comboSort
        : table === "people" ? state.peopleSort
        : state.taskSort;
      if (sort.key === k) sort.dir = -sort.dir;
      else { sort.key = k; sort.dir = 1; }
      renderStats();
    });
  });
  for (const kind of ["people", "turnos"]) {
    const more = $(`#more-${kind}`);
    if (more) more.addEventListener("click", () => { state.statsLimit += 10; renderStats(); });
    const less = $(`#less-${kind}`);
    if (less) less.addEventListener("click", () => { state.statsLimit = 10; renderStats(); });
  }
  const fIntFrom = $("#fIntFrom");
  if (fIntFrom) {
    $("#fIntApply").addEventListener("click", () => {
      const from = fIntFrom.value;
      const to = $("#fIntTo").value;
      if (!from || !to) return;
      const e = new Date(to);
      e.setDate(e.getDate() + 1);
      state.statsInterval = [from, fmtDate(e.getFullYear(), e.getMonth() + 1, e.getDate())];
      try { localStorage.setItem("shifter_stats_interval", JSON.stringify(state.statsInterval)); } catch (err) {}
      renderStats();
    });
    $("#fIntTrim").addEventListener("click", () => {
      state.statsInterval = null;
      try { localStorage.removeItem("shifter_stats_interval"); } catch (err) {}
      renderStats();
    });
  }
}

function openMonthPicker() {
  state.pickerYear = state.view.year;
  state.mpCoverage = null; // se recalcula cada vez: puede haber días nuevos
  $("#monthPicker").classList.remove("hidden");
  renderMonthPicker();
}

function closeMonthPicker() {
  $("#monthPicker").classList.add("hidden");
}

// Mapa de calor del selector: qué tan pintado está cada mes de la persona activa (sin contar asuetos)
async function loadMonthCoverage(year) {
  const key = `${state.activePersonId}|${year}`;
  try {
    const r = await api("GET", `/api/coverage?person_id=${state.activePersonId}&year=${year}`);
    state.mpCoverage = { key, ...r };
  } catch (e) { state.mpCoverage = null; return; }
  if (!$("#monthPicker").classList.contains("hidden") && state.pickerYear === year) renderMonthPicker(true);
}

function renderMonthPicker(fromLoad) {
  $("#mpYear").textContent = state.pickerYear;
  const g = $("#mpGrid");
  g.innerHTML = "";
  const cov = state.mpCoverage && state.mpCoverage.key === `${state.activePersonId}|${state.pickerYear}` ? state.mpCoverage : null;
  if (!cov && !fromLoad) loadMonthCoverage(state.pickerYear);
  for (let m = 1; m <= 12; m++) {
    const b = document.createElement("button");
    b.className = "mp-month" + (m === state.view.month && state.pickerYear === state.view.year ? " on" : "");
    b.textContent = MONTHS[m - 1].slice(0, 3);
    if (cov) {
      const n = cov.months[m - 1], dim = cov.days[m - 1];
      const pct = Math.round((n / dim) * 100);
      if (n) b.style.background = `color-mix(in srgb, var(--accent) ${Math.round(12 + 0.55 * pct)}%, var(--bg3))`;
      b.title = n ? `${n} de ${dim} días pintados` : "Sin días pintados";
      b.classList.toggle("mp-empty", !n);
    }
    b.addEventListener("click", () => {
      closeMonthPicker();
      goToMonth(state.pickerYear, m);
    });
    g.appendChild(b);
  }
}

function turnsUntilPay() {
  const target = payTarget();
  if (!target) return 0;
  return turnsUntilDate(target.eff);
}

function monthMapFor(y, m) {
  if (y === state.view.year && m === state.view.month) return byPersonDate().get(state.activePersonId) || new Map();
  const key = `${y}-${pad(m)}`;
  const map = new Map();
  for (const a of state.adjAssigns[key] || []) {
    if (a.person_id !== state.activePersonId) continue;
    if (!map.has(a.date)) map.set(a.date, []);
    map.get(a.date).push(a);
  }
  return map;
}

function turnsUntilDate(effDate) {
  const tstr = todayStr();
  if (effDate < tstr) return 0;
  let n = 0;
  const cur = new Date(tstr);
  const end = new Date(effDate);
  const monthStart = new Date(cur.getFullYear(), cur.getMonth(), 1);
  while (monthStart <= end) {
    const y = monthStart.getFullYear();
    const m = monthStart.getMonth() + 1;
    const map = monthMapFor(y, m);
    for (const [date, arr] of map) {
      if (date < tstr || date > effDate) continue;
      if (arr.some((a) => {
        const s = shiftById(a.shift_id);
        return s && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
      })) n++;
    }
    monthStart.setMonth(monthStart.getMonth() + 1);
  }
  return n;
}

/* Ventanas de Pago, Reunión y Saldo: el mismo diseño para las tres (la cuenta atrás arriba,
   el ajuste del día del mes dentro de «Ajustes»). Las tres salen de aquí para no repetir el HTML. */
function specialPopBody(kind) {
  const pay = kind === "pay";
  const mon = MONTHS[state.view.month - 1].toLowerCase();
  const ymKey = `${state.view.year}-${pad(state.view.month)}`;
  const info = pay ? payInfo() : meetingInfo();
  const target = pay ? payTarget() : meetTarget();
  const fin = pay && window.financeEnabled && window.financeEnabled();
  const diff = target ? Math.max(0, Math.round((new Date(target.eff) - new Date(todayStr())) / 86400000)) : 0;
  const turns = target ? turnsUntilDate(target.eff) : 0;
  const notes = [];
  if (pay && info && info.shifted) notes.push("trasladado por caer en domingo");
  if (!pay && info && info.auto) notes.push("último viernes del mes");
  if (info && info.custom) notes.push("excepción de este mes");
  const def = pay ? (state.settings.pay_day || "22") : (state.settings.meeting_day || "0");
  const cur = pay
    ? (info ? info.orig : def)
    : (info && info.auto ? "0" : (state.settings[`meeting_day_${ymKey}`] || def));
  const hl = pay ? state.payHighlight : state.meetHighlight;
  const persist = pay ? state.payPersist : state.meetPersist;
  const fn = (name) => (pay ? name.replace("X", "Pay") : name.replace("X", "Meet"));
  return `
    <div class="sp-pop">
      <div class="sp-when">
        <div class="sp-date">${esc(info ? info.label : "sin día configurado")}</div>
        ${notes.length ? `<div class="sp-notes">${esc(notes.join(" · "))}</div>` : ""}
        ${target ? `<div class="sp-count">Faltan <b>${diff}</b> día${diff !== 1 ? "s" : ""} · <b>${turns}</b> turno${turns !== 1 ? "s" : ""}</div>` : ""}
        ${target && target.rolled ? `<div class="sp-rolled">${pay ? "El pago" : "La reunión"} de este mes ya pasó: se cuenta hasta ${pay ? "el próximo" : "la siguiente"} (${esc(target.label)}).</div>` : ""}
      </div>
      ${fin ? `<div id="paySalary" class="pay-salary"></div>` : ""}
      <details class="sp-set">
        <summary>Ajustes de ${pay ? "pago" : "reunión"}</summary>
        <div class="form">
          <div class="row">
            <label>Día de ${pay ? "pago" : "reunión"} de ${mon}
              <input type="number" id="${pay ? "fPayDayPop" : "fMeetDayPop"}" value="${esc(cur)}" min="0" max="31">
            </label>
          </div>
          <p class="sp-help">${pay
            ? `Solo aplica a ${mon}. Los demás meses usan el día por defecto (${esc(def)}). Si cae en domingo se adelanta al viernes.`
            : `0 = automático (último viernes del mes). Solo aplica a ${mon}.`}</p>
          <label class="check"><input type="checkbox" ${persist ? "checked" : ""} onclick="${fn("setXPersist")}(this.checked)"> Mantener el resaltado al cerrar</label>
          <div class="btn-row">
            <button class="btn primary" onclick="${fn("saveXDay")}()">Guardar</button>
            ${info && info.custom ? `<button class="btn" onclick="${fn("clearXException")}()">Volver ${pay ? "al día por defecto" : "al automático"}</button>` : ""}
          </div>
        </div>
      </details>
      <div class="btn-row sp-foot">
        <button class="btn" onclick="${fn("toggleXHighlight")}()">${hl ? "Quitar resaltado" : "Resaltar en el calendario"}</button>
        <button class="btn" onclick="${fn("closeXPop")}()">Cerrar</button>
      </div>
    </div>`;
}

function openPayPop() {
  const target = payTarget();
  const fin = window.financeEnabled && window.financeEnabled();
  $("#payPopBody").innerHTML = specialPopBody("pay");
  $("#payPop").classList.toggle("pay-fin", !!fin);
  $("#payPop h3").textContent = fin ? "Pago y salario" : "Día de pago";
  $("#payPop").classList.remove("hidden");
  positionPopAt("#payPop", "#payBox");
  if (fin) window.loadPaySalary($("#paySalary"), target ? target.eff.slice(0, 7) : null);
}

async function savePayDay() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  const value = $("#fPayDayPop").value;
  try {
    await api("POST", "/api/settings", { [`pay_day_${ym}`]: value });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closePayPop();
  await refresh();
}

async function clearPayException() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  try {
    await api("POST", "/api/settings", { [`pay_day_${ym}`]: "" });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closePayPop();
  await refresh();
}

function closePayPop() {
  $("#payPop").classList.add("hidden");
  if (!state.payPersist && state.payHighlight) {
    state.payHighlight = false;
    render();
  }
}

/** Coloca una ventana flotante bajo su caja (o encima si no cabe). La usan Pago y Reunión. */
function positionPopAt(popSel, boxSel) {
  const pop = $(popSel);
  const rect = $(boxSel).getBoundingClientRect();
  const pw = pop.offsetWidth;
  const ph = pop.offsetHeight;
  let left = rect.left;
  if (left + pw > window.innerWidth - 10) left = Math.max(10, window.innerWidth - pw - 10);
  let top = rect.bottom + 8;
  if (top + ph > window.innerHeight - 10) top = Math.max(10, rect.top - ph - 8);
  pop.style.left = `${left}px`;
  pop.style.top = `${top}px`;
}

function positionPayPop() {
  positionPopAt("#payPop", "#payBox");
}

function togglePayHighlight() {
  state.payHighlight = !state.payHighlight;
  closePayPop();
  render();
}

function openMeetPop() {
  $("#meetPopBody").innerHTML = specialPopBody("meet");
  $("#meetPop").classList.remove("hidden");
  positionPopAt("#meetPop", "#meetBox");
}

function closeMeetPop() {
  $("#meetPop").classList.add("hidden");
  if (!state.meetPersist && state.meetHighlight) {
    state.meetHighlight = false;
    render();
  }
}

function positionMeetPop() {
  positionPopAt("#meetPop", "#meetBox");
}

function toggleMeetHighlight() {
  state.meetHighlight = !state.meetHighlight;
  closeMeetPop();
  render();
}

async function saveMeetDay() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  const value = $("#fMeetDayPop").value;
  try {
    await api("POST", "/api/settings", { [`meeting_day_${ym}`]: value });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeMeetPop();
  await refresh();
}

async function clearMeetException() {
  const ym = `${state.view.year}-${pad(state.view.month)}`;
  try {
    await api("POST", "/api/settings", { [`meeting_day_${ym}`]: "" });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeMeetPop();
  await refresh();
}

function openHelp() {
  openModal("Atajos de teclado", `
    <div class="help-list">
      <div><span><kbd>←</kbd> <kbd>→</kbd></span> Mes anterior / siguiente</div>
      <div><kbd>,</kbd> Ir a hoy</div>
      <div><kbd>.</kbd> Buscar persona para coincidencias</div>
      <div><kbd>o</kbd> Opciones</div>
      <div><kbd>h</kbd> Esta ayuda</div>
      <div><kbd>1-9</kbd> Elegir turno para pintar</div>
      <div><kbd>Enter</kbd> Aplicar secuencia</div>
      <div><kbd>Esc</kbd> Cerrar / limpiar selección</div>
    </div>`);
}

function capName(p) {
  const n = (p.name || "").trim();
  return n.charAt(0).toUpperCase() + n.slice(1);
}

function exportName() {
  const sel = [...state.selectedSearch]
    .map((id) => personById(id))
    .filter(Boolean)
    .map((p) => p.name);
  const a = personById(state.activePersonId);
  const owner = a ? a.name : "";
  const names = sel.filter((n) => n && n !== owner);
  if (!names.length) return owner;
  return [owner, ...names].filter(Boolean).join("-");
}

function exportSuffix() {
  const n = exportName().replace(/[^\p{L}\p{N}]+/gu, "_").replace(/^_+|_+$/g, "").slice(0, 60);
  return n ? `_${n}` : "";
}

function exportImage() {
  if (state.section === "stats") exportStatsImage();
  else exportCalendarImage();
}

function buildCalendarCanvas(opts = {}) {
  const off = opts.off ?? firstWeekdayOffset();
  const dim = opts.dim ?? daysInMonth();
  const rows = opts.rows ?? Math.ceil((off + dim) / 7);
  const dateOf = opts.dateOf || ((dayNum) => fmtDate(state.view.year, state.view.month, dayNum));
  const titleText = opts.title || `${MONTHS[state.view.month - 1]} ${state.view.year}`;
  const cw = 130, ch = 84, hw = 30, margin = 20, weekw = 62, gap = 4;
  const dark = state.settings.theme !== "light";
  const bg = dark ? "#14161a" : "#f4f5f7";
  const bg2 = dark ? "#1d2026" : "#ffffff";
  const fg = dark ? "#e8eaed" : "#20242c";
  const muted = dark ? "#9aa0a8" : "#6a7078";
  const showTasks = state.settings.export_tasks === "1";

  const canvas = document.createElement("canvas");
  const selNames = [...state.selectedSearch].map((id) => personById(id)).filter(Boolean).map((p) => capName(p));
  const titleH = selNames.length ? 88 : 64;
  canvas.width = margin * 2 + weekw + gap + 7 * cw + 6 * gap;
  canvas.height = margin * 2 + titleH + hw + gap + rows * (ch + gap);
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = bg;
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.fillStyle = fg;
  ctx.font = "bold 20px Segoe UI, sans-serif";
  ctx.textAlign = "left";
  ctx.fillText(titleText, margin, margin + 24);
  const active = personById(state.activePersonId);
  if (active) {
    ctx.fillStyle = fg;
    ctx.font = "700 15px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    ctx.fillText(capName(active), canvas.width / 2, margin + 44);
    // saldo de horas al cierre del mes (como la franja del calendario)
    const saldo = opts.title ? null : balanceUpTo(active.id, monthRange()[1]);
    if (saldo && saldo.total) {
      ctx.fillStyle = saldo.total > 0 ? "#16a34a" : "#dc2626";
      ctx.font = "700 14px Segoe UI, sans-serif";
      ctx.textAlign = "right";
      ctx.fillText(`Saldo: ${saldoPhrase(saldo.total)}`, canvas.width - margin, margin + 24);
    }
  }
  if (selNames.length) {
    ctx.strokeStyle = muted;
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(margin + 40, margin + 56);
    ctx.lineTo(canvas.width - margin - 40, margin + 56);
    ctx.stroke();
    ctx.fillStyle = muted;
    ctx.font = "600 12px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    ctx.fillText(`${state.matchMode === "libres" ? "Buscar libres con" : "Buscar turno con"}: ${selNames.join(", ")}`, canvas.width / 2, margin + 74);
  }

  const gridX = margin + weekw + gap;
  const headerY = margin + titleH;
  ctx.font = "600 12px Segoe UI, sans-serif";
  ctx.textAlign = "center";
  const wdWeekend = state.settings.first_day === "monday" ? new Set([5, 6]) : new Set([0, 6]);
  const letterColor = state.settings.weekend_letter_color || "#e74c3c";
  dayNames().forEach((name, i) => {
    ctx.fillStyle = wdWeekend.has(i) ? letterColor : muted;
    ctx.fillText(name, gridX + i * (cw + gap) + cw / 2, headerY + hw / 2 + 4);
  });

  const map = opts.map || byPersonDate();
  const effMap = state.selectedSearch.size ? effectiveByPersonDate() : map;
  const activeAssign = state.activePersonId ? (map.get(state.activePersonId) || new Map()) : new Map();
  const swapOvMap = state.settings.swap_overlay_letters !== "0" ? activeSwapOverlay() : new Map();
  const highlightWknd = state.settings.highlight_weekends !== "0";
  const showWeeks = state.settings.show_week_of_month !== "0";
  const showHours = state.settings.show_week_hours !== "0";
  const pay = payInfo();
  const meet = meetingInfo();

  const cellY = headerY + hw + gap;
  for (let r = 0; r < rows; r++) {
    const y = cellY + r * (ch + gap);
    let hours = 0;
    for (let col = 0; col < 7; col++) {
      const hd = r * 7 - off + col + 1;
      if (!opts.allowOut && (hd < 1 || hd > dim)) continue;
      const hdate = dateOf(hd);
      hours += dayMinutes(activeAssign.get(hdate));
    }
    ctx.fillStyle = muted;
    ctx.font = "11px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    let wkLabel = showWeeks ? `S${r + 1}` : "";
    if (showHours) wkLabel += (wkLabel ? "\n" : "") + fmtHours(hours);
    wkLabel.split("\n").forEach((line, li) => ctx.fillText(line, margin + weekw / 2, y + ch / 2 - 6 + li * 14));
    for (let col = 0; col < 7; col++) {
      const dayNum = r * 7 - off + col + 1;
      const x = gridX + col * (cw + gap);
      if (!opts.allowOut && (dayNum < 1 || dayNum > dim)) continue;
      const date = dateOf(dayNum);
      const assigns = (activeAssign.get(date) || [])
        .filter((a) => shiftById(a.shift_id))
        .sort((a, b) => shiftRank(shiftById(a.shift_id)) - shiftRank(shiftById(b.shift_id)));
      ctx.fillStyle = bg2;
      ctx.fillRect(x, y, cw, ch);
      const blocks = assigns.slice(0, 3);
      const bh = ch / blocks.length;
      blocks.forEach((a, i) => {
        const s = shiftById(a.shift_id);
        ctx.fillStyle = s.color;
        ctx.fillRect(x, y + i * bh, cw, bh);
        ctx.fillStyle = contrastColor(s.color);
        ctx.textAlign = "center";
        ctx.font = blocks.length === 1 ? "800 20px Segoe UI, sans-serif" : blocks.length === 2 ? "800 15px Segoe UI, sans-serif" : "800 12px Segoe UI, sans-serif";
        ctx.fillText(s.abbr, x + cw / 2, y + i * bh + bh / 2 + 5);
        if (showTasks && a.task) {
          ctx.font = "600 9px Segoe UI, sans-serif";
          const tw = ctx.measureText(a.task).width + 8;
          ctx.fillStyle = "rgba(0, 0, 0, 0.22)";
          ctx.fillRect(x + cw / 2 - tw / 2, y + i * bh + bh - 14, tw, 12);
          ctx.fillStyle = contrastColor(s.color);
          ctx.fillText(a.task, x + cw / 2, y + i * bh + bh - 5);
        }
      });
      if (highlightWknd && isWeekend(dayNum)) {
        ctx.strokeStyle = state.settings.weekend_border_color || "#f1c40f";
        ctx.lineWidth = 1.5;
        ctx.strokeRect(x + 0.75, y + 0.75, cw - 1.5, ch - 1.5);
      }
      const score = state.matchMode === "libres" ? freeMatchScore(date, effMap) : matchScore(date, effMap);
      if (score === 3) { ctx.strokeStyle = "#2ecc71"; ctx.lineWidth = 3; ctx.strokeRect(x, y, cw, ch); }
      if (score === 2) { ctx.strokeStyle = "#f1c40f"; ctx.lineWidth = 3; ctx.strokeRect(x, y, cw, ch); }
      if (score === 1) { ctx.strokeStyle = "#e74c3c"; ctx.lineWidth = 3; ctx.strokeRect(x, y, cw, ch); }
      ctx.fillStyle = blocks.length ? contrastColor(shiftById(blocks[0].shift_id).color) : fg;
      ctx.font = "600 12px Segoe UI, sans-serif";
      ctx.textAlign = "left";
      ctx.fillText(String(dayNum), x + 6, y + 16);
      if (pay && pay.eff === date) {
        ctx.fillStyle = "#f1c40f";
        ctx.beginPath();
        ctx.arc(x + cw - 15, y + 15, 10, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#1a1a1a";
        ctx.font = "800 12px Segoe UI, sans-serif";
        ctx.textAlign = "center";
        ctx.fillText("$", x + cw - 15, y + 19);
      }
      if (meet && meet.eff === date) {
        ctx.fillStyle = "#a78bfa";
        ctx.beginPath();
        ctx.arc(x + cw - 15, y + 15, 10, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#1a1a1a";
        ctx.font = "800 11px Segoe UI, sans-serif";
        ctx.textAlign = "center";
        ctx.fillText("\u2691", x + cw - 15, y + 19);
      }
      const o = swapOvMap.get(date);
      if (o && (o.pending || o.applied)) {
        const applied = o.applied && !o.pending;
        if (applied) {
          const prev = previousSwapShifts(assigns, o).sort((a, b) => shiftRank(a) - shiftRank(b));
          const delta = appliedSwapDelta(assigns, o).sort((a, b) => shiftRank(a) - shiftRank(b));
          const markers = assigns.filter(isMarkerAssignment).map((a) => shiftById(a.shift_id)).filter(Boolean);
          // igual que el calendario: turno nuevo arriba, el de antes abajo
          const top = [...delta, ...markers];
          const blocks = [...top, ...prev].slice(0, 3);
          const onlyFranja = top.length === 0 && blocks.length === 1;
          const bh = blocks.length === 1 ? (onlyFranja ? ch / 2 : ch) : ch / blocks.length;
          const yOff = onlyFranja ? ch / 2 : 0;
          blocks.forEach((s, i) => {
            ctx.fillStyle = s.color;
            ctx.fillRect(x, y + yOff + i * bh, cw, bh);
            ctx.fillStyle = contrastColor(s.color);
            ctx.textAlign = "center";
            ctx.font = blocks.length === 1 ? "800 18px Segoe UI, sans-serif" : blocks.length === 2 ? "800 15px Segoe UI, sans-serif" : "800 12px Segoe UI, sans-serif";
            ctx.fillText(s.abbr, x + cw / 2, y + yOff + i * bh + bh / 2 + 5);
            if (i < delta.length && showTasks) {
              const ra = assigns.find((a) => a.shift_id === s.id);
              if (ra && ra.task) {
                ctx.font = "600 9px Segoe UI, sans-serif";
                const tw2 = ctx.measureText(ra.task).width + 8;
                ctx.fillStyle = "rgba(0, 0, 0, 0.22)";
                ctx.fillRect(x + cw / 2 - tw2 / 2, y + yOff + i * bh + bh - 14, tw2, 12);
                ctx.fillStyle = contrastColor(s.color);
                ctx.fillText(ra.task, x + cw / 2, y + yOff + i * bh + bh - 5);
              }
            }
          });
        } else {
          const trace = tentativeSwapShifts(assigns, o);
          if (trace.length) {
            const th = 16;
            const bw = cw / trace.length;
            trace.forEach((s, i) => {
              ctx.fillStyle = s.color;
              ctx.fillRect(x + i * bw, y + ch - th, bw, th);
              ctx.fillStyle = contrastColor(s.color);
              ctx.font = "800 11px Segoe UI, sans-serif";
              ctx.textAlign = "center";
              ctx.fillText(s.abbr, x + i * bw + bw / 2, y + ch - th / 2 + 4);
            });
          }
        }
        const onBadge = (pay && pay.eff === date) || (meet && meet.eff === date);
        const icoX = onBadge ? x + 10 : x + cw - 10;
        const icoY = y + ch - 10;
        ctx.font = "800 10px Segoe UI, sans-serif";
        const tw = ctx.measureText("\u21C4").width;
        const pillW = tw + 12;
        const pillH = 16;
        const px = icoX - pillW / 2;
        const py = icoY - pillH / 2;
        const r = 8;
        ctx.fillStyle = applied ? "#4da3ff" : "#ff9500";
        ctx.beginPath();
        ctx.moveTo(px + r, py);
        ctx.arcTo(px + pillW, py, px + pillW, py + pillH, r);
        ctx.arcTo(px + pillW, py + pillH, px, py + pillH, r);
        ctx.arcTo(px, py + pillH, px, py, r);
        ctx.arcTo(px, py, px + pillW, py, r);
        ctx.closePath();
        ctx.fill();
        ctx.strokeStyle = "rgba(0, 0, 0, 0.4)";
        ctx.lineWidth = 1;
        ctx.stroke();
        ctx.fillStyle = "#fff";
        ctx.textAlign = "center";
        ctx.fillText("\u21C4", icoX, icoY + 3.5);
      }
    }
  }
  return canvas;
}

function exportCalendarImage() {
  const canvas = buildCalendarCanvas();
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_calendar_${state.view.year}-${pad(state.view.month)}${exportSuffix()}.png`;
  link.click();
}

function buildWeekCanvas(anchor) {
  const [ay, am, ad] = anchor.split("-").map(Number);
  const anchorDate = new Date(ay, am - 1, ad);
  const monday = new Date(ay, am - 1, ad - ((anchorDate.getDay() + 6) % 7));
  const map = byPersonDate();
  const seen = new Set();
  const curKey = adjKey(state.view.year, state.view.month);
  for (const [key, arr] of Object.entries(state.adjAssigns || {})) {
    if (key === curKey) continue;
    for (const a of arr) {
      if (seen.has(a.id)) continue;
      seen.add(a.id);
      if (!map.has(a.person_id)) map.set(a.person_id, new Map());
      if (!map.get(a.person_id).has(a.date)) map.get(a.person_id).set(a.date, []);
      map.get(a.person_id).get(a.date).push(a);
    }
  }
  const off = 1 - monday.getDate();
  const dateOf = (dayNum) => {
    const d = new Date(state.view.year, state.view.month - 1, dayNum);
    return fmtDate(d.getFullYear(), d.getMonth() + 1, d.getDate());
  };
  const first = dateOf(1 - off);
  const last = dateOf(7 - off);
  const [fy, fm, fd] = first.split("-").map(Number);
  const [ly, lm, ld] = last.split("-").map(Number);
  let title;
  if (fm === lm && fy === ly) title = `Semana del ${fd} al ${ld} de ${MONTHS[fm - 1].toLowerCase()}`;
  else title = `Semana del ${fd} de ${MONTHS[fm - 1].toLowerCase()} al ${ld} de ${MONTHS[lm - 1].toLowerCase()}`;
  return buildCalendarCanvas({ off, rows: 1, allowOut: true, map, dateOf, title });
}

window.shifterRender = {
  setActive(id) { state.activePersonId = Number(id); },
  setCompare(ids) { state.selectedSearch = new Set((ids || []).map(Number)); },
  setMode(mode) { if (mode === "libres" || mode === "turnos") state.matchMode = mode; },
  async renderMonth(year, month) {
    state.view = { year: Number(year), month: Number(month) };
    state.section = "calendar";
    await refresh();
    return buildCalendarCanvas().toDataURL("image/png");
  },
  async renderWeek(year, month, anchor) {
    state.view = { year: Number(year), month: Number(month) };
    state.section = "calendar";
    await refresh();
    return buildWeekCanvas(anchor).toDataURL("image/png");
  },
  async renderDay(year, month, day) {
    state.view = { year: Number(year), month: Number(month) };
    state.section = "calendar";
    await refresh();
    return buildDayCanvas(year, month, day).toDataURL("image/png");
  },
  async renderStats(year, month) {
    state.view = { year: Number(year), month: Number(month) };
    state.section = "stats";
    await refresh();
    state.statsAll = false;
    const one = buildStatsCanvas();
    state.statsAll = true;
    const all = buildStatsCanvas();
    const bg = state.settings.theme !== "light" ? "#14161a" : "#f4f5f7";
    const pad = 18;
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(one.width, all.width);
    canvas.height = one.height + pad + all.height;
    const ctx = canvas.getContext("2d");
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.drawImage(one, 0, 0);
    ctx.drawImage(all, 0, one.height + pad);
    return canvas.toDataURL("image/png");
  },
};
window.shifterRender.v = 8;

function buildDayCanvas(year, month, day) {
  const date = fmtDate(year, month, day);
  const d = new Date(year, month - 1, day);
  const dark = state.settings.theme !== "light";
  const bg = dark ? "#14161a" : "#f4f5f7";
  const bg2 = dark ? "#1d2026" : "#ffffff";
  const fg = dark ? "#e8eaed" : "#20242c";
  const muted = dark ? "#9aa0a8" : "#6a7078";
  const map = byPersonDate();
  const pad = 22;
  const titleH = 82;
  const rowH = 64;
  const gap = 8;
  const width = 620;
  const timeRank = (a) => {
    const s = shiftById(a.shift_id);
    const st = a.custom_start || (s ? s.start_time : null);
    return st ? toMin(st) : 9999;
  };
  const sortRank = (a) => shiftById(a.shift_id)?.sort_order ?? 999;
  const rows = [];
  for (const p of state.people) {
    const assigns = (map.get(p.id)?.get(date) || [])
      .filter((a) => shiftById(a.shift_id))
      .filter((a) => {
        const g = shiftById(a.shift_id).shift_group || "";
        return g !== "libre" && g !== "asueto";
      })
      .sort((a, b) => shiftRank(shiftById(a.shift_id)) - shiftRank(shiftById(b.shift_id)));
    if (!assigns.length) continue;
    rows.push({ p, assigns });
  }
  rows.sort((x, y) => {
    const a = x.assigns[0], b = y.assigns[0];
    const da = (shiftById(a.shift_id)?.shift_group || "") === "descanso";
    const db = (shiftById(b.shift_id)?.shift_group || "") === "descanso";
    if (da !== db) return da ? -1 : 1;
    const diff = timeRank(a) - timeRank(b);
    if (diff !== 0) return diff;
    const so = sortRank(a) - sortRank(b);
    if (so !== 0) return so;
    return displayName(x.p).localeCompare(displayName(y.p));
  });
  const height = pad * 2 + titleH + rows.length * (rowH + gap);
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = bg;
  ctx.fillRect(0, 0, width, height);
  ctx.fillStyle = fg;
  ctx.font = "bold 20px Segoe UI, sans-serif";
  ctx.textAlign = "left";
  ctx.fillText(`${day} de ${MONTHS[month - 1].toLowerCase()} de ${year}`, pad, pad + 24);
  ctx.fillStyle = muted;
  ctx.font = "600 13px Segoe UI, sans-serif";
  ctx.fillText(d.toLocaleDateString("es-MX", { weekday: "long" }), pad, pad + 46);
  let y = pad + titleH;
  const active = personById(state.activePersonId);
  const compareSet = new Set(state.selectedSearch);
  for (const { p, assigns } of rows) {
    const firstShift = assigns.length ? shiftById(assigns[0].shift_id) : null;
    const barColor = firstShift ? firstShift.color : (p.color || "#888");
    const hasWork = assigns.some((a) => {
      const s = shiftById(a.shift_id);
      return s && !s.is_off && ["mañana", "tarde", "noche"].includes(s.shift_group || "");
    });
    ctx.fillStyle = bg2;
    ctx.beginPath();
    ctx.roundRect(pad, y, width - pad * 2, rowH, 12);
    ctx.fill();
    ctx.fillStyle = barColor;
    ctx.beginPath();
    ctx.roundRect(pad, y, 5, rowH, 3);
    ctx.fill();
    if (compareSet.has(p.id) && hasWork) {
      ctx.strokeStyle = "#2ecc71";
      ctx.lineWidth = 3;
      ctx.beginPath();
      ctx.roundRect(pad, y, width - pad * 2, rowH, 12);
      ctx.stroke();
    }
    const name = displayName(p) + (p.is_primary ? " (principal)" : "");
    ctx.fillStyle = p.id === state.activePersonId ? "#4da3ff" : fg;
    ctx.font = `bold 15px Segoe UI, sans-serif`;
    ctx.textAlign = "left";
    ctx.fillText(name, pad + 16, y + rowH / 2 + 5);
    if (p.id === state.activePersonId) {
      ctx.strokeStyle = fg;
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.roundRect(pad, y, width - pad * 2, rowH, 12);
      ctx.stroke();
    }
    let x = width - pad - 8;
    const parts = [...assigns].reverse();
    for (const a of parts) {
      const s = shiftById(a.shift_id);
      const task = (a.task || "").trim();
      ctx.font = "800 15px Segoe UI, sans-serif";
      const abbrW = ctx.measureText(s.abbr).width;
      let chipW = abbrW + 20;
      if (task) {
        ctx.font = "600 11px Segoe UI, sans-serif";
        chipW += ctx.measureText(task).width + 18;
      }
      x -= chipW + 6;
      if (x < pad + 220) break;
      ctx.fillStyle = s.color;
      ctx.beginPath();
      ctx.roundRect(x, y + rowH / 2 - 19, chipW, 38, 10);
      ctx.fill();
      ctx.fillStyle = contrastColor(s.color);
      ctx.font = "800 15px Segoe UI, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(s.abbr, x + abbrW / 2 + 10, y + rowH / 2 + 5);
      if (task) {
        const tw = ctx.measureText(task).width + 10;
        ctx.fillStyle = "rgba(0, 0, 0, 0.22)";
        ctx.beginPath();
        ctx.roundRect(x + abbrW + 14, y + rowH / 2 - 10, tw, 20, 6);
        ctx.fill();
        ctx.fillStyle = contrastColor(s.color);
        ctx.font = "600 11px Segoe UI, sans-serif";
        ctx.textAlign = "center";
        ctx.fillText(task, x + abbrW + 14 + tw / 2, y + rowH / 2 + 4);
      }
      if (a.is_lead) {
        ctx.fillStyle = contrastColor(s.color);
        ctx.font = "800 10px Segoe UI, sans-serif";
        ctx.fillText("\u25B2", x + chipW - 8, y + rowH / 2 - 12);
      }
    }
    if (!assigns.length) {
      ctx.fillStyle = muted;
      ctx.font = "600 13px Segoe UI, sans-serif";
      ctx.textAlign = "right";
      ctx.fillText("—", width - pad - 16, y + rowH / 2 + 5);
    }
    y += rowH + gap;
  }
  if (!rows.length) {
    ctx.fillStyle = muted;
    ctx.font = "600 15px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    ctx.fillText("Sin turnos este día", width / 2, pad + titleH + 20);
  }
  return canvas;
}

function taskPanelRows(taskKey) {
  return state.people
    .map((p) => ({
      p,
      mes: taskCountsFor(p.id, taskKey, "mes"),
      año: taskCountsFor(p.id, taskKey, "año"),
      total: taskCountsFor(p.id, taskKey, "total"),
    }))
    .filter((r) => r.mes > 0 || r.año > 0 || r.total > 0)
    .sort((a, b) => b.total - a.total || a.mes - b.mes);
}

function showTaskPanel(taskKey) {
  const prev = currentPanelDesc();
  const same = prev && prev.type === "task" && prev.key === taskKey;
  if (prev && !same) state.modalStack.push(prev);
  state.panelTaskKey = taskKey;
  state.comboPanelKey = null;
  const rows = taskPanelRows(taskKey);
  const { key, dir } = state.panelSort;
  rows.sort((a, b) => (key === "name" ? dir * capName(a.p).localeCompare(capName(b.p), "es") : dir * (a[key] - b[key])));
  const arrow = (k) => (key === k ? (dir > 0 ? " ▲" : " ▼") : "");
  openModal(`Asignación ${esc(taskKey)}`, `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th><button class="th-btn" data-k="name" onclick="panelSortBy('name')">Persona${arrow("name")}</button></th>
          <th><button class="th-btn" data-k="mes" onclick="panelSortBy('mes')">Mes${arrow("mes")}</button></th>
          <th><button class="th-btn" data-k="año" onclick="panelSortBy('año')">Año${arrow("año")}</button></th>
          <th><button class="th-btn" data-k="total" onclick="panelSortBy('total')">Total${arrow("total")}</button></th>
        </tr></thead>
        <tbody>${rows.map((r) => `<tr><td>${esc(capName(r.p))}</td><td>${r.mes}</td><td>${r.año}</td><td>${r.total}</td></tr>`).join("")}</tbody>
      </table>
    </div>
    <div class="panel-export-row">
      <button class="btn" onclick="exportTaskPanel(${jsArg(taskKey)})">Exportar imagen PNG</button>
    </div>`);
}

function panelSortBy(k) {
  if (state.panelSort.key === k) state.panelSort.dir = -state.panelSort.dir;
  else state.panelSort = { key: k, dir: 1 };
  showTaskPanel(state.panelTaskKey);
}

function exportTaskPanel(taskKey) {
  const dark = state.settings.theme !== "light";
  const pal = {
    bg: dark ? "#14161a" : "#f4f5f7",
    bg2: dark ? "#1d2026" : "#ffffff",
    fg: dark ? "#e8eaed" : "#20242c",
    muted: dark ? "#9aa0a8" : "#6a7078",
    border: dark ? "#333842" : "#d5d9e0",
  };
  const rows = taskPanelRows(taskKey).map((r) => [capName(r.p), r.mes, r.año, r.total]);
  const headers = ["Persona", "Mes", "Año", "Total"];
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  const margin = 24;
  const title = `Asignación ${taskKey} — ${MONTHS[state.view.month - 1]} ${state.view.year}${exportSuffix().replace(/_/g, " — ")}`;
  ctx.font = "bold 16px Segoe UI, sans-serif";
  const tableW = measureCanvasTableW(ctx, headers, rows);
  const width = Math.ceil(margin * 2 + Math.max(ctx.measureText(title).width, tableW));
  const rowH = 26;
  const height = margin + 30 + rowH * (rows.length + 1) + margin;
  canvas.width = width;
  canvas.height = height;
  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);
  ctx.fillStyle = pal.fg;
  ctx.textAlign = "center";
  ctx.fillText(title, width / 2, margin + 20);
  canvasTable(ctx, pal, width / 2 - tableW / 2, margin + 30, headers, rows);
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_asignacion_${taskKey}_${state.view.year}-${pad(state.view.month)}${exportSuffix()}.png`;
  link.click();
}

function canvasTable(ctx, pal, x, y, headers, rows) {
  const pad = 10;
  const rowH = 26;
  ctx.font = "13px Segoe UI, sans-serif";
  const colW = headers.map((h, i) => {
    let w = ctx.measureText(String(h)).width + pad * 2;
    for (const r of rows) {
      w = Math.max(w, ctx.measureText(String(r[i] ?? "")).width + pad * 2);
    }
    return Math.min(w, 300);
  });
  const tableW = colW.reduce((s, w) => s + w, 0);
  const drawRow = (cells, ry, header) => {
    if (header) {
      ctx.fillStyle = pal.bg2;
      ctx.fillRect(x, ry, tableW, rowH);
    }
    let cx = x;
    cells.forEach((cell, i) => {
      const cxp = x + colW.slice(0, i).reduce((s, w) => s + w, 0);
      ctx.save();
      ctx.beginPath();
      ctx.rect(cxp, ry, colW[i], rowH);
      ctx.clip();
      ctx.fillStyle = header ? pal.fg : pal.muted;
      ctx.textAlign = i === 0 ? "left" : "center";
      ctx.fillText(String(cell ?? ""), cxp + (i === 0 ? pad : colW[i] / 2), ry + rowH / 2 + 4);
      ctx.restore();
      cx += colW[i];
    });
    ctx.strokeStyle = pal.border;
    ctx.strokeRect(x, ry, tableW, rowH);
  };
  drawRow(headers, y, true);
  rows.forEach((r, i) => drawRow(r, y + rowH * (i + 1), false));
  return { tableW, height: rowH * (rows.length + 1) };
}

function measureCanvasTableW(ctx, headers, rows) {
  ctx.font = "13px Segoe UI, sans-serif";
  const pad = 10;
  const colW = headers.map((h, i) => {
    let w = ctx.measureText(String(h)).width + pad * 2;
    for (const r of rows) {
      w = Math.max(w, ctx.measureText(String(r[i] ?? "")).width + pad * 2);
    }
    return Math.min(w, 300);
  });
  return colW.reduce((s, w) => s + w, 0);
}

function buildStatsCanvas() {
  const dark = state.settings.theme !== "light";
  const pal = {
    bg: dark ? "#14161a" : "#f4f5f7",
    bg2: dark ? "#1d2026" : "#ffffff",
    fg: dark ? "#e8eaed" : "#20242c",
    muted: dark ? "#9aa0a8" : "#6a7078",
    border: dark ? "#333842" : "#d5d9e0",
  };
  const active = personById(state.activePersonId) || state.people[0];
  const margin = 24;
  const sections = [];

  const taskKeys = taskKeysAll();
  const freq = (k) => state.people.reduce((s, p) => s + taskCountsFor(p.id, k, "total"), 0);
  taskKeys.sort((a, b) => freq(b) - freq(a) || a.localeCompare(b, "es"));
  const pngTop = (taskKey, period) => topCell(taskKey, period);

  if (!state.statsAll && active) {
    const m = monthCounts(active.id);
    const asu = asuetoStats(active.id);
    const avg = m.worked ? fmtHours(m.hours / m.worked) : "0h";
    sections.push({
      title: `Estadísticas — ${MONTHS[state.view.month - 1]} ${state.view.year} — ${capName(active)}`,
      lines: [
        `Días trabajados: ${m.worked} · Horas: ${fmtHours(m.hours)} · Asignaciones: ${m.total} · Media por día: ${avg}`,
        `M ${m.mañana} · T ${m.tarde} · N ${m.noche} · Mañana/Tarde ${m.completo} · 24h ${m["24h"]} · Libre ${m.libre}${asu.days ? ` · Asueto ${asu.days}d · ${fmtHours(asu.hours)}` : ""}`,
      ],
      table: {
        headers: ["Asignación", "Mes", "Intervalo", "Año", "Total"],
        rows: taskKeys.map((k) => [k, taskCountsFor(active.id, k, "mes"), taskCountsFor(active.id, k, "intervalo"), taskCountsFor(active.id, k, "año"), taskCountsFor(active.id, k, "total")]),
      },
    });
  } else {
    sections.push({
      title: `Estadísticas — ${MONTHS[state.view.month - 1]} ${state.view.year} — Todas las personas`,
      lines: [],
      table: {
        headers: ["Persona", "Días trabajados", "Horas", "M", "N", "T", "Mañana/Tarde", "24h", "Libre", "Asueto h", "Asignaciones"],
        rows: state.people.map((p) => {
          const m = monthCounts(p.id);
          const asu = asuetoStats(p.id);
          return [capName(p), m.worked, fmtHours(m.hours), m.mañana, m.noche, m.tarde, m.completo, m["24h"], m.libre, asu.days ? fmtHours(asu.hours) : "0", m.total];
        }),
      },
    });
    sections.push({
      title: "Personas por asignación (mes / intervalo / año / total)",
      lines: [],
      table: {
        headers: ["Asignación", "Mes", "Intervalo", "Año", "Total"],
        rows: taskKeys.map((k) => [k, pngTop(k, "mes"), pngTop(k, "intervalo"), pngTop(k, "año"), pngTop(k, "total")]),
      },
    });
  }

  const measureTableW = (headers, rows) => measureCanvasTableW(ctx, headers, rows);

  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  const titleH = 34;
  const lineH = 22;
  const gapSection = 18;
  let contentW = 0;
  ctx.font = "bold 16px Segoe UI, sans-serif";
  for (const s of sections) {
    contentW = Math.max(contentW, ctx.measureText(s.title).width);
    ctx.font = "13px Segoe UI, sans-serif";
    for (const line of s.lines) contentW = Math.max(contentW, ctx.measureText(line).width);
    if (s.table) contentW = Math.max(contentW, measureTableW(s.table.headers, s.table.rows));
    ctx.font = "bold 16px Segoe UI, sans-serif";
  }
  const width = Math.ceil(margin * 2 + contentW);
  const cx = width / 2;
  let height = margin;
  for (const s of sections) {
    height += titleH + s.lines.length * lineH;
    if (s.table) height += 26 * (s.table.rows.length + 1);
    height += gapSection;
  }
  canvas.width = width;
  canvas.height = height;
  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);
  let y = margin;
  for (const s of sections) {
    ctx.fillStyle = pal.fg;
    ctx.font = "bold 16px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    ctx.fillText(s.title, cx, y + 20);
    y += titleH;
    for (const line of s.lines) {
      ctx.fillStyle = pal.muted;
      ctx.font = "13px Segoe UI, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(line, cx, y + 16);
      y += lineH;
    }
    if (s.table) {
      const tableW = measureTableW(s.table.headers, s.table.rows);
      const res = canvasTable(ctx, pal, cx - tableW / 2, y, s.table.headers, s.table.rows);
      y += res.height;
    }
    y += gapSection;
  }
  return canvas;
}

async function importFile(file, kind) {
  if (!file) return;
  const fd = new FormData();
  fd.append("file", file);
  try {
    const r = await fetch(`/api/import/${kind}`, { method: "POST", body: fd });
    const data = await r.json();
    if (!r.ok) throw new Error(data.error || "Error al importar");
    showMessage(`Importado correctamente (${kind}).`);
  } catch (e) {
    showMessage(e.message);
    return;
  }
  await refresh();
}

function openModal(title, html) {
  $("#modalTitle").textContent = title;
  $("#modalBody").innerHTML = html;
  const modal = document.querySelector("#modalBack .modal");
  if (modal) modal.classList.remove("modal-wide");
  $("#modalBack").classList.remove("hidden");
}
function currentPanelDesc() {
  if (state.panelTaskKey) return { type: "task", key: state.panelTaskKey };
  if (state.comboPanelKey) return { type: "combo", key: state.comboPanelKey, scope: state.comboPanelScope };
  return null;
}

function closeModal() {
  state.modalStack = [];
  state.panelTaskKey = null;
  state.comboPanelKey = null;
  $("#modalBack").classList.add("hidden");
}

function setSection(s) {
  if (s === state.section) return;
  state.openDay = null;
  if (s !== "calendar") state.swap = null;
  state.section = s;
  try {
    localStorage.setItem("shifter_section", s === "stats" ? (state.statsAll ? "stats_all" : "stats_me") : s);
  } catch (e) {}
  if (s === "stats" || (s === "interinatos" && !state.stats)) {
    fetchStats().then(render).catch((e) => { showMessage(e.message); render(); });
  } else {
    render();
  }
}

async function selectPerson(id) {
  await flushSeq();
  if (state.selectedSearch.size) {
    if (!state.searchPeople.has(id)) {
      state.selectedSearch.clear();
      state.searchPeople.clear();
      state.swapPending = false;
    } else {
      state.searchPeople.add(id);
    }
  }
  state.activePersonId = id;
  document.body.classList.remove("side-open");
  try { localStorage.setItem("shifter_activePerson", String(id)); } catch (e) {}
  state.paintShiftId = null;
  state.swap = null;
  state.suggestions = [];
  render();
}

function bindEvents() {
  $("#tabCalendar").addEventListener("click", () => setSection("calendar"));
  $("#tabStats").addEventListener("click", () => setSection("stats"));
  $("#tabSwaps").addEventListener("click", () => setSection("swaps"));
  $("#tabFinance").addEventListener("click", () => setSection("finance"));
  $("#tabInter").addEventListener("click", () => setSection("interinatos"));

  $("#prevMonth").addEventListener("click", () => {
    let y = state.view.year, m = state.view.month - 1;
    if (m < 1) { m = 12; y--; }
    goToMonth(y, m);
  });
  $("#nextMonth").addEventListener("click", () => {
    let y = state.view.year, m = state.view.month + 1;
    if (m > 12) { m = 1; y++; }
    goToMonth(y, m);
  });
  $("#todayBtn").addEventListener("click", () => {
    const now = new Date();
    goToMonth(now.getFullYear(), now.getMonth() + 1);
  });
  $("#monthTitleBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    if ($("#monthPicker").classList.contains("hidden")) openMonthPicker();
    else closeMonthPicker();
  });
  $("#mpPrevYear").addEventListener("click", (e) => { e.stopPropagation(); state.pickerYear--; renderMonthPicker(); });
  $("#mpNextYear").addEventListener("click", (e) => { e.stopPropagation(); state.pickerYear++; renderMonthPicker(); });
  $("#monthPicker").addEventListener("click", (e) => e.stopPropagation());
  document.addEventListener("click", () => closeMonthPicker());

  $("#settingsBtn").addEventListener("click", openSettings);
  $("#addPersonBtn").addEventListener("click", addPersonModal);
  $("#addShiftBtn").addEventListener("click", addShiftModal);

  $("#peopleSearch").addEventListener("input", (e) => {
    state.peopleQuery = e.target.value;
    renderSidebar();
  });
  $("#btnPendingAssign").addEventListener("click", () => {
    state.pendingMode = state.pendingMode === "assign" ? null : "assign";
    render();
  });
  $("#btnPendingTurnos").addEventListener("click", () => {
    state.pendingMode = state.pendingMode === "turnos" ? null : "turnos";
    render();
  });

  $("#payBox").addEventListener("click", () => {
    if ($("#payPop").classList.contains("hidden")) {
      state.payHighlight = !state.payHighlight;
      openPayPop();
      render();
    } else {
      closePayPop();
    }
  });
  $("#payPopClose").addEventListener("click", closePayPop);

  $("#meetBox").addEventListener("click", () => {
    if ($("#meetPop").classList.contains("hidden")) {
      state.meetHighlight = !state.meetHighlight;
      openMeetPop();
      render();
    } else {
      closeMeetPop();
    }
  });
  $("#meetPopClose").addEventListener("click", closeMeetPop);

  $("#qbModeShifts").addEventListener("click", () => {
    state.quickMode = "shifts";
    state.paintTask = null;
    state.leadMode = false;
    state.clearDayMode = false;
    state.swap = null;
    state.manualChangeMode = false;
    state.suggestions = [];
    $("#seqText").value = "";
    $("#taskSeqText").value = "";
    render();
  });
  $("#qbModeTasks").addEventListener("click", () => {
    state.quickMode = "tasks";
    state.paintShiftId = null;
    state.clearDayMode = false;
    state.swap = null;
    state.manualChangeMode = false;
    state.suggestions = [];
    $("#seqText").value = "";
    $("#taskSeqText").value = "";
    render();
  });
  $("#qbLead").addEventListener("click", () => {
    state.leadMode = !state.leadMode;
    state.paintShiftId = null;
    state.swap = null;
    state.manualChangeMode = false;
    state.suggestions = [];
    render();
  });
  $("#qbClearDay").addEventListener("click", () => {
    state.clearDayMode = !state.clearDayMode;
    if (state.clearDayMode) {
      state.swap = null;
      state.leadMode = false;
      state.manualChangeMode = false;
      state.paintShiftId = null;
      state.paintTask = null;
    }
    render();
  });

  $("#qbPerson").addEventListener("change", (e) => selectPerson(Number(e.target.value)));
  $("#qbFill").addEventListener("click", async () => {
    state.swap = null;
    state.suggestions = [];
    await flushSeq();
    try {
      await api("POST", "/api/assignments/fill", {
        person_id: state.activePersonId,
        year: state.view.year,
        month: state.view.month,
      });
    } catch (e) {
      showMessage(e.message);
      return;
    }
    await refresh();
  });
  $("#qbClearMonth").addEventListener("click", async () => {
    state.swap = null;
    state.suggestions = [];
    const p = personById(state.activePersonId);
    const ok = await confirmDialog(`¿Borrar TODAS las asignaciones de ${MONTHS[state.view.month - 1]} ${state.view.year} de ${p ? displayName(p) : ""}?`);
    if (!ok) return;
    try {
      await api("POST", "/api/assignments/clear", {
        person_id: state.activePersonId,
        year: state.view.year,
        month: state.view.month,
      });
    } catch (e) {
      showMessage(e.message);
    }
    await refresh();
  });
  $("#qbSwap").addEventListener("click", toggleSwap);
  $("#qbManualChange").addEventListener("click", () => {
    state.manualChangeMode = !state.manualChangeMode;
    if (state.manualChangeMode) {
      state.paintShiftId = null;
      state.paintTask = null;
      state.swap = null;
      state.leadMode = false;
      state.clearDayMode = false;
      state.suggestions = [];
    }
    render();
  });
  $("#swapSearchBtn").addEventListener("click", loadSuggestions);
  window.addEventListener("resize", syncQuickbarWidth);
  $("#qbToggle").addEventListener("click", () => {
    state.qbCollapsed = !state.qbCollapsed;
    renderQuickbar();
  });
  $("#trayBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    state.trayOpen = !state.trayOpen;
    if (state.trayOpen) state.trayUnread = 0;
    renderTray();
  });
  $("#trayPanel").addEventListener("click", (e) => e.stopPropagation());
  document.addEventListener("click", () => {
    if (state.trayOpen) {
      state.trayOpen = false;
      renderTray();
    }
  });
  $("#trayClear").addEventListener("click", () => {
    state.trayLog = [];
    state.trayUnread = 0;
    renderTray();
  });
  $("#sideToggle").addEventListener("click", () => {
    document.body.classList.toggle("side-open");
  });
  $("#swapClose").addEventListener("click", () => { state.swap = null; render(); });
  $("#swapPastToggle").addEventListener("change", (e) => {
    state.pastMode = e.target.checked;
    if (state.pastMode) pushTray("Modo pasado activo: podrás registrar cambios de días pasados (se pedirá confirmación)", "info");
    renderSwapPanel();
  });
  $("#swapNoRecToggle").addEventListener("change", (e) => {
    if (!state.swap) return;
    state.swap.noReceiver = e.target.checked;
    state.swap.personB = null;
    state.swap.theirs = [];
    state.suggestions = [];
    renderSwapPanel();
  });
  $("#swapPersonBInput").addEventListener("input", renderSwapPanel);
  $("#swapPersonBInput").addEventListener("focus", () => {
    if (!state.swap || !state.swap.personB) renderSwapPanel();
  });
  $("#swapPersonBInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      const first = $("#swapSuggest .chip");
      if (first) {
        first.click();
        loadSuggestions();
      }
      e.preventDefault();
    } else if (e.key === "Escape") {
      $("#swapPersonBInput").value = "";
      renderSwapPanel();
      e.stopPropagation();
    }
  });
  $("#swapPropose").addEventListener("click", proposeSwap);

  $("#seqApply").addEventListener("click", applySequence);
  $("#seqText").addEventListener("keydown", (e) => { if (e.key === "Enter") applySequence(); });
  $("#seqStart").addEventListener("change", (e) => { state.seqStart = e.target.value; });
  $("#taskSeqApply").addEventListener("click", applyTaskSequence);
  $("#taskSeqText").addEventListener("keydown", (e) => { if (e.key === "Enter") applyTaskSequence(); });
  $("#taskSeqStart").addEventListener("change", (e) => { state.taskSeqStart = e.target.value; });
  $("#popClose").addEventListener("click", closePopover);

  $("#searchInput").addEventListener("focus", () => { state.searchOpen = true; renderSearchBar(); });
  $("#matchModeBtn").addEventListener("click", () => {
    state.matchMode = state.matchMode === "turnos" ? "libres" : "turnos";
    render();
    renderSearchBar();
  });
  $("#searchInput").addEventListener("input", renderSearchBar);
  $("#searchInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      const first = $("#searchSuggest .chip");
      if (first) first.click();
      e.preventDefault();
    } else if (e.key === "Escape") {
      $("#searchInput").value = "";
      state.selectedSearch.clear();
      state.searchPeople.clear();
      state.searchOpen = false;
      renderSearchBar();
      $("#searchInput").blur();
      e.stopPropagation();
    }
  });
  document.addEventListener("mousedown", (e) => {
    if (!e.target.closest(".search-box")) {
      if (state.searchOpen) { state.searchOpen = false; renderSearchBar(); }
    }
  }, true);

  document.querySelectorAll(".io-btn").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      if (state.section === "stats") {
        exportStatsImage();
        return;
      }
      const menu = btn.parentElement.querySelector(".io-menu");
      document.querySelectorAll(".io-menu").forEach((m) => { if (m !== menu) m.classList.add("hidden"); });
      menu.classList.toggle("hidden");
    });
  });
  document.addEventListener("click", () => {
    document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
  });
  document.querySelectorAll(".io-menu").forEach((m) => m.addEventListener("click", (e) => e.stopPropagation()));
  document.querySelectorAll(".export-item").forEach((btn) => {
    btn.addEventListener("click", () => {
      const kind = btn.dataset.export;
      const name = encodeURIComponent(exportSuffix().replace(/^_/, ""));
      if (kind === "sqlite") window.location.href = `/api/export/sqlite?name=${name}`;
      else if (kind === "csv") window.location.href = `/api/export/csv?name=${name}`;
      else window.location.href = `/api/export/json?name=${name}`;
      document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
    });
  });
  document.querySelectorAll(".export-image").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
      exportImage();
    });
  });
  document.querySelectorAll(".export-plan").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
      if (!state.activePersonId) { showMessage("Elige primero la persona activa"); return; }
      window.location.href = `/api/export/plan?person_id=${state.activePersonId}`;
    });
  });
  document.querySelectorAll(".import-file").forEach((inp) => {
    inp.addEventListener("change", (e) => {
      importFile(e.target.files[0], inp.dataset.kind);
      e.target.value = "";
    });
  });

  $("#modalClose").addEventListener("click", closeModal);
  $("#modalBack").addEventListener("click", (e) => { if (e.target === $("#modalBack")) closeModal(); });
  $("#errOk").addEventListener("click", () => $("#errBack").classList.add("hidden"));
  $("#errBack").addEventListener("click", (e) => { if (e.target === $("#errBack")) $("#errBack").classList.add("hidden"); });
  $("#confirmOk").addEventListener("click", () => resolveConfirm(true));
  $("#confirmCancel").addEventListener("click", () => resolveConfirm(false));
  $("#asuetoNac").addEventListener("click", () => resolveAsueto("NAC"));
  $("#asuetoInst").addEventListener("click", () => resolveAsueto("INST"));
  $("#asuetoCancel").addEventListener("click", () => resolveAsueto(null));
  $("#confirmBack").addEventListener("click", (e) => { if (e.target === $("#confirmBack")) resolveConfirm(false); });

  document.addEventListener("click", (e) => {
    if (state.openDay && !e.target.closest("#dayPop") && !e.target.closest(".cell") && !e.target.closest(".modal-back")) {
      closePopover();
    }
    if (!$("#payPop").classList.contains("hidden") && !e.target.closest("#payPop") && !e.target.closest("#payBox") && !e.target.closest(".modal-back")) {
      closePayPop();
    }
    if (!$("#meetPop").classList.contains("hidden") && !e.target.closest("#meetPop") && !e.target.closest("#meetBox") && !e.target.closest(".modal-back")) {
      closeMeetPop();
    }
    if (!e.target.closest(".cell") && !e.target.closest("#quickBar") && !e.target.closest("#swapPanel") && !e.target.closest(".modal-back")) {
      if (state.swap) {
        state.swap = null;
        state.suggestions = [];
        render();
        return;
      }
      if (state.paintTask || state.leadMode || state.paintShiftId !== null || state.clearDayMode) {
        state.paintTask = null;
        state.leadMode = false;
        state.paintShiftId = null;
        state.clearDayMode = false;
        render();
      }
    }
  }, true);

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("#errBack").classList.contains("hidden")) { $("#errBack").classList.add("hidden"); return; }
      if (!$("#confirmBack").classList.contains("hidden")) { resolveConfirm(false); return; }
      if (!$("#modalBack").classList.contains("hidden")) {
        const prev = state.modalStack.pop();
        if (prev) {
          state.panelTaskKey = null;
          state.comboPanelKey = null;
          if (prev.type === "task") showTaskPanel(prev.key);
          else showComboPanel(prev.key, prev.scope);
        } else {
          closeModal();
        }
      }
      else if (state.clearDayMode) { state.clearDayMode = false; render(); }
      else if (state.swap) { state.swap = null; render(); }
      else if (state.manualChangeMode) { state.manualChangeMode = false; render(); }
      else if (state.paintTask || state.leadMode) { state.paintTask = null; state.leadMode = false; render(); }
      else if (state.paintShiftId !== null) { state.paintShiftId = null; render(); }
      else if (state.openDay) closePopover();
      else if (!$("#payPop").classList.contains("hidden")) closePayPop();
      else if (!$("#meetPop").classList.contains("hidden")) closeMeetPop();
      else if (!$("#monthPicker").classList.contains("hidden")) closeMonthPicker();
      else if (state.searchOpen) { state.searchOpen = false; renderSearchBar(); }
      else if (state.selectedSearch.size) { state.selectedSearch.clear(); state.searchPeople.clear(); render(); }
      return;
    }
    if (!$("#modalBack").classList.contains("hidden") || !$("#errBack").classList.contains("hidden") || !$("#confirmBack").classList.contains("hidden")) return;
    const tag = (e.target.tagName || "").toLowerCase();
    const typing = tag === "input" || tag === "textarea" || tag === "select" || e.target.isContentEditable;
    if ((e.key === "f" || e.key === "F") && (e.ctrlKey || e.metaKey) && !e.shiftKey && !e.altKey) {
      e.preventDefault();
      state.quickMode = "tasks";
      if (state.qbCollapsed) state.qbCollapsed = false;
      render();
      const taskInput = document.querySelector("#qbTasks .qb-task-search");
      if (taskInput) taskInput.focus();
      return;
    }
    if (typing) return;
    const key = e.key.toLowerCase();
    if (e.key === "ArrowLeft") { $("#prevMonth").click(); e.preventDefault(); }
    else if (e.key === "ArrowRight") { $("#nextMonth").click(); e.preventDefault(); }
    else if (e.key === ",") { $("#todayBtn").click(); e.preventDefault(); }
    else if (key === "h") openHelp();
    else if (key === "o") openSettings();
    else if (key === "p") { exportImage(); e.preventDefault(); }
    else if (e.key === ".") {
      $("#searchInput").focus();
      e.preventDefault();
    }
    else if (e.key === "Enter" && tag !== "button") {
      if (state.quickMode === "tasks" && $("#taskSeqText").value.trim()) applyTaskSequence();
      else if ($("#seqText").value.trim()) applySequence();
      else if (state.section === "calendar") $("#seqText").focus();
    }
    else if (/^[1-9]$/.test(e.key) && state.section === "calendar" && !state.swap) {
      const s = state.shifts[Number(e.key) - 1];
      if (s) { state.paintShiftId = state.paintShiftId === s.id ? null : s.id; render(); }
    }
  });
}

window.editPerson = editPerson;
window.deletePerson = deletePerson;
window.savePerson = savePerson;
window.createPerson = createPerson;
window.selectPerson = selectPerson;
window.toggleSide = (k) => {
  state.sideOpen[k] = !state.sideOpen[k];
  renderSidebar();
};
window.editShift = editShift;
window.deleteShift = deleteShift;
window.saveShift = saveShift;
window.createShift = createShift;
window.editAssignment = editAssignment;
window.deleteAssignment = deleteAssignment;
window.saveAssignment = saveAssignment;
window.addAssignment = addAssignment;
window.saveSettings = saveSettings;
window.closeModal = closeModal;
window.togglePayHighlight = togglePayHighlight;
window.closePayPop = closePayPop;
window.setPayPersist = (v) => { state.payPersist = v; };
window.setMeetPersist = (v) => { state.meetPersist = v; };
window.toggleMeetHighlight = toggleMeetHighlight;
window.closeMeetPop = closeMeetPop;
window.saveMeetDay = saveMeetDay;
window.applySuggestion = (personB, idsJson) => {
  const sw = state.swap;
  if (!sw) return;
  sw.personB = personB;
  const ids = JSON.parse(idsJson);
  const s = state.suggestions.find((x) => x.person_b === personB);
  const combo = s && s.combos.find((c) => JSON.stringify(c.ids) === JSON.stringify(ids));
  if (combo) {
    sw.theirs = combo.entries.map((e) => ({
      id: e.id,
      date: e.date,
      shift_id: e.shift_id,
      abbr: e.abbr,
      color: e.color,
      shift_name: e.shift_name,
      shift_group: e.shift_group || "",
      hours: e.hours,
    }));
  }
  renderSwapPanel();
  renderCalendar();
};
window.removeSwapPick = (side, id) => {
  const sw = state.swap;
  if (!sw) return;
  sw[side] = sw[side].filter((x) => String(x.id) !== String(id));
  state.suggestions = [];
  renderSwapPanel();
  renderCalendar();
};
window.chooseSwapPick = async (entryId) => {
  const sw = state.swap;
  if (!sw || !sw.pending) return;
  const entry = sw.pending.entries.find((e) => String(e.id) === String(entryId));
  if (!entry) return;
  const list = sw.pending.list === "mine" ? sw.mine : sw.theirs;
  if (sw.noReceiver) {
    sw.mine = sw.mine.filter((x) => x.date !== entry.date);
    sw.mine.push({ ...entry });
    sw.pending = null;
    state.suggestions = [];
    renderSwapPanel();
    renderCalendar();
    return;
  }
  const anchorDate = (sw.mine[0] || sw.theirs[0] || {}).date || null;
  const addOne = async (x) => {
    const idx = list.findIndex((y) => String(y.id) === String(x.id));
    if (idx >= 0) {
      list.splice(idx, 1);
      return true;
    }
    if (list.length >= 2) {
      const ok = await confirmDialog("Este lado ya tiene 2 turnos. ¿Agregar uno más de todos modos?");
      if (!ok) return false;
    }
    if (swapTooLate(x)) { showMessage("Este turno de hoy inicia en menos de 1h: ya no se puede cambiar"); return false; }
    if (x.date < todayStr() && !state.pastMode) { showMessage("Solo se pueden cambiar días futuros (activa «Modo pasado» para registros)"); return false; }
    if (anchorDate && Math.abs((new Date(x.date) - new Date(anchorDate)) / 86400000) > SWAP_SPAN_DAYS) {
      showMessage(`Los turnos del cambio deben estar dentro de ${SWAP_SPAN_DAYS} días`);
      return false;
    }
    if (list.reduce((s, y) => s + y.hours, 0) + x.hours > 16 * 60) {
      const ok = await confirmDialog("Este lado sumaría más de 16h de turnos. ¿Estás seguro de continuar?");
      if (!ok) return false;
    }
    list.push(x);
    return true;
  };
  if (entry.kind === "mt") {
    const inList = entry.parts.filter((p) => list.some((y) => String(y.id) === String(p.id)));
    if (inList.length === entry.parts.length) {
      entry.parts.forEach((p) => {
        const i = list.findIndex((y) => String(y.id) === String(p.id));
        if (i >= 0) list.splice(i, 1);
      });
    } else {
      const missing = entry.parts.filter((p) => !list.some((y) => String(y.id) === String(p.id)));
      let allow = true;
      if (list.length + missing.length > 2) {
        allow = await confirmDialog("Este lado tendría más de 2 turnos. ¿Continuar de todos modos?");
      } else if (list.reduce((s, y) => s + y.hours, 0) + missing.reduce((s, p) => s + p.hours, 0) > 16 * 60) {
        allow = await confirmDialog("Este lado sumaría más de 16h de turnos. ¿Continuar de todos modos?");
      }
      if (allow) missing.forEach((p) => list.push(p));
    }
  } else {
    await addOne(entry);
  }
  sw.pending = null;
  state.suggestions = [];
  renderSwapPanel();
  renderCalendar();
  if (list === sw.mine && sw.mine.length === 2) await loadSuggestions();
};
window.cancelSwapPick = () => {
  if (state.swap) state.swap.pending = null;
  renderSwapPanel();
};

bindEvents();
setInterval(renderUtcClock, 1000);
setInterval(pollState, 8000);
renderUtcClock();
(async () => {
  if (state.section === "stats") {
    try { await fetchStats(); } catch (e) {}
  }
  fetchState().catch((e) => showMessage(e.message));
})();
