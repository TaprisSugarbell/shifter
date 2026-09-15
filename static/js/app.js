const $ = (sel) => document.querySelector(sel);

const MONTHS = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
const DAYS_MON = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"];
const DAYS_SUN = ["Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb"];
const WEEK_SHORT = ["dom", "lun", "mar", "mié", "jue", "vie", "sáb"];
const WORK_GROUPS = ["mañana", "tarde", "noche"];
const PERSON_COLORS = ["#4da3ff", "#f472b6", "#34d399", "#fbbf24", "#a78bfa", "#f87171", "#2dd4bf", "#fb923c", "#eab308", "#22d3ee"];
const TASKS = [
  { code: "A", group: "mañana" }, { code: "B", group: "mañana" }, { code: "E", group: "mañana" },
  { code: "F", group: "mañana" }, { code: "G", group: "mañana" }, { code: "H", group: "mañana" },
  { code: "MT", group: "mañana" }, { code: "PR", group: "mañana" }, { code: "FG", group: "mañana" },
  { code: "CE", group: "mañana" }, { code: "HD", group: "mañana" }, { code: "CD", group: "mañana" },
  { code: "REL", group: "tarde" },
  { code: "I", group: "noche" }, { code: "J", group: "noche" }, { code: "K", group: "noche" },
];
const TASK_GROUPS_UI = [
  { label: "Día", group: "mañana", codes: ["A", "B", "E", "F", "G", "H"] },
  { label: "Extra", group: "mañana", codes: ["MT", "PR", "FG", "CE", "HD", "CD"] },
  { label: "Tarde", group: "tarde", codes: ["REL"] },
  { label: "Noche", group: "noche", codes: ["I", "J", "K"] },
];

const state = {
  settings: {},
  shifts: [],
  people: [],
  assignments: [],
  swaps: [],
  stats: null,
  view: { year: new Date().getFullYear(), month: new Date().getMonth() + 1 },
  activePersonId: null,
  paintShiftId: null,
  swap: null,
  selectedSearch: new Set(),
  openDay: null,
  seqStart: null,
  section: "calendar",
  sideOpen: { people: true, shifts: true },
  pickerYear: null,
  statsAll: false,
  taskSort: { key: "count", dir: -1 },
  peopleQuery: "",
  searchOpen: false,
  payHighlight: false,
  meetHighlight: false,
  payPersist: false,
  meetPersist: false,
  recentBadges: [],
  suggestions: [],
  quickMode: "shifts",
  paintTask: null,
  leadMode: false,
  qbCollapsed: false,
  trayLog: [],
  trayUnread: 0,
  trayOpen: false,
};

let confirmResolver = null;

function pad(n) { return String(n).padStart(2, "0"); }
function fmtDate(y, m, d) { return `${y}-${pad(m)}-${pad(d)}`; }
function todayStr() { const n = new Date(); return fmtDate(n.getFullYear(), n.getMonth() + 1, n.getDate()); }
function esc(s) { return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function toMin(t) { if (!t) return null; const [h, m] = t.split(":").map(Number); return h * 60 + m; }
function fmtHours(min) { return `${2 * Math.round(min / 120)}h`; }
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

function payInfo() {
  const pd = Number(state.settings.pay_day || 0);
  if (!pd || pd < 1 || pd > 31) return null;
  const dim = daysInMonth();
  const orig = Math.min(pd, dim);
  const date = new Date(state.view.year, state.view.month - 1, orig);
  const wd = date.getDay();
  if (wd === 0) date.setDate(orig - 2);
  const eff = fmtDate(date.getFullYear(), date.getMonth() + 1, date.getDate());
  const shifted = eff !== fmtDate(state.view.year, state.view.month, orig);
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, orig: pd, shifted, label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
}

function meetingInfo() {
  const md = Number(state.settings.meeting_day || 0);
  let date;
  let auto = true;
  if (md >= 1 && md <= 31) {
    date = new Date(state.view.year, state.view.month - 1, Math.min(md, daysInMonth()));
    auto = false;
  } else {
    const dim = daysInMonth();
    date = new Date(state.view.year, state.view.month - 1, dim);
    while (date.getDay() !== 5) date.setDate(date.getDate() - 1);
  }
  const eff = fmtDate(date.getFullYear(), date.getMonth() + 1, date.getDate());
  const [y, m, d] = eff.split("-").map(Number);
  const wname = WEEK_SHORT[new Date(y, m - 1, d).getDay()];
  return { eff, auto, label: `${wname} ${d} de ${MONTHS[m - 1].toLowerCase()}` };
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

function byPersonDate() {
  const map = new Map();
  for (const a of state.assignments) {
    if (!map.has(a.person_id)) map.set(a.person_id, new Map());
    const dm = map.get(a.person_id);
    if (!dm.has(a.date)) dm.set(a.date, []);
    dm.get(a.date).push(a);
  }
  return map;
}

function effectiveByPersonDate() {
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
  return state.assignments.filter((a) => a.person_id === pid && a.date >= start && a.date < end);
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

function resolveConfirm(v) {
  $("#confirmBack").classList.add("hidden");
  if (confirmResolver) {
    const r = confirmResolver;
    confirmResolver = null;
    r(v);
  }
}

async function fetchState() {
  const r = await fetch(`/api/state?year=${state.view.year}&month=${state.view.month}`);
  if (!r.ok) throw new Error("No se pudo cargar el estado");
  const d = await r.json();
  state.settings = d.settings;
  state.shifts = d.shifts;
  state.people = d.people;
  state.assignments = d.assignments;
  state.swaps = d.swaps || [];
  state.recentBadges = topUsedPeople(4);
  if (!state.activePersonId || !d.people.some((p) => p.id === state.activePersonId)) {
    const p = primaryPerson();
    state.activePersonId = p ? p.id : null;
  }
  if (!state.seqStart) state.seqStart = fmtDate(state.view.year, state.view.month, 1);
  applyTheme();
  render();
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

function render() {
  renderMonthTitle();
  renderTabs();
  renderSidebar();
  renderSearchBar();
  if (state.section === "calendar") {
    renderCalendar();
    renderPopover();
  } else if (state.section === "stats") {
    renderStats();
    $("#dayPop").classList.add("hidden");
  } else {
    renderSwaps();
    $("#dayPop").classList.add("hidden");
  }
  renderQuickbar();
  renderSwapPanel();
}

function renderTabs() {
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

function renderSidebar() {
  $("#secPeople").classList.toggle("collapsed", !state.sideOpen.people);
  $("#secShifts").classList.toggle("collapsed", !state.sideOpen.shifts);
  const q = state.peopleQuery.trim().toLowerCase();
  const peopleEl = $("#peopleList");
  peopleEl.innerHTML = "";
  const sorted = [...state.people].sort((a, b) => (b.is_primary - a.is_primary) || displayName(a).localeCompare(displayName(b)));
  for (const p of sorted) {
    if (!p.is_primary && q) {
      const hit = p.name.toLowerCase().includes(q) || (p.nick || "").toLowerCase().includes(q) || (p.emoji || "").includes(q);
      if (!hit) continue;
    }
    const item = document.createElement("div");
    item.className = "person-item" + (p.id === state.activePersonId ? " active" : "");
    item.title = p.nick && p.nick !== p.name ? `${p.name} (${p.nick})` : p.name;
    item.innerHTML = `
      <span class="dot" style="background:${esc(p.color)}"></span>
      <span class="name">${esc(displayName(p))}</span>
      <span class="emoji">${esc(p.emoji || "")}</span>
      ${p.is_primary ? '<span class="primary-tag">principal</span>' : ""}
      <span class="count">${personMonthAssignments(p.id).length}</span>
      <span class="row-actions">
        <button title="Editar" onclick="editPerson(${p.id})">&#9998;</button>
        <button class="del" title="Borrar" onclick="deletePerson(${p.id})">&#10005;</button>
      </span>`;
    item.addEventListener("click", () => selectPerson(p.id));
    peopleEl.appendChild(item);
  }
  const shiftsEl = $("#shiftList");
  shiftsEl.innerHTML = "";
  for (const s of state.shifts) {
    const item = document.createElement("div");
    item.className = "shift-item";
    const hours = s.start_time && s.end_time ? `${s.start_time}–${s.end_time}` : (s.is_off ? "libre" : "");
    item.innerHTML = `
      <span class="swatch" style="background:${esc(s.color)}"></span>
      <span class="abbr">${esc(s.abbr)}</span>
      <span class="sname">${esc(s.name)}</span>
      <span class="hours">${esc(hours)}</span>
      <span class="row-actions">
        <button title="Editar" onclick="editShift(${s.id})">&#9998;</button>
        <button class="del" title="Borrar" onclick="deleteShift(${s.id})">&#10005;</button>
      </span>`;
    shiftsEl.appendChild(item);
  }
  const pay = payInfo();
  $("#payBox").innerHTML = pay
    ? `<span class="pay-ico">$</span><span>${pay.shifted ? `${pay.orig} → ` : ""}${pay.label}${pay.shifted ? " (domingo)" : ""}</span>`
    : `<span class="empty-note">Sin día de pago configurado</span>`;
  const meet = meetingInfo();
  $("#meetBox").innerHTML = `<span class="meet-ico">&#9873;</span><span>${meet.label}${meet.auto ? " (último viernes)" : ""}</span>`;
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
  const others = state.people.filter((p) => !p.is_primary);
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
  return chip;
}

function renderSearchBar() {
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
      state.selectedSearch.delete(id);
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
      if (p.is_primary || state.selectedSearch.has(p.id)) return false;
      return p.name.toLowerCase().includes(q) || (p.nick || "").toLowerCase().includes(q) || (p.emoji || "").includes(q);
    });
  } else {
    list = [];
  }
  for (const p of list) {
    any = true;
    sug.appendChild(personChip(p, () => {
      state.selectedSearch.add(p.id);
      bumpUsage(p.id);
      $("#searchInput").value = "";
      render();
    }));
  }
  if (q && !any) sug.innerHTML = `<span class="empty-note">Sin resultados</span>`;
  $("#searchLegend").classList.toggle("hidden", state.selectedSearch.size === 0);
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
    for (const a of map.get(date) || []) total += durOf(a);
  }
  return total;
}

function matchScore(date, map) {
  if (state.selectedSearch.size === 0) return null;
  const primary = primaryPerson();
  if (!primary) return null;
  const aps = map.get(primary.id)?.get(date) || [];
  const ids = [...state.selectedSearch].filter((id) => id !== primary.id);
  if (!ids.length) return null;
  let cell = 3;
  for (const pid of ids) {
    const bps = map.get(pid)?.get(date) || [];
    if (!aps.length || !bps.length) { cell = Math.min(cell, 1); continue; }
    let best = 1;
    for (const a of aps) {
      for (const b of bps) {
        const ia = intervalOf(a), ib = intervalOf(b);
        if (!ia || !ib) continue;
        if (a.shift_id === b.shift_id && ia[0] === ib[0] && ia[1] === ib[1]) best = 3;
        else if (Math.min(ia[1], ib[1]) >= Math.max(ia[0], ib[0])) best = Math.max(best, 2);
      }
    }
    cell = Math.min(cell, best);
  }
  return cell;
}

function activeSwapOverlay() {
  const ov = new Map();
  for (const sw of state.swaps) {
    if (sw.status !== "pendiente") continue;
    const isA = sw.person_a === state.activePersonId;
    const isB = sw.person_b === state.activePersonId;
    if (!isA && !isB) continue;
    const mine = isA ? sw.details.a : sw.details.b;
    const theirs = isA ? sw.details.b : sw.details.a;
    for (const d of mine) {
      if (!ov.has(d.date)) ov.set(d.date, { leaving: [], proposed: [] });
      ov.get(d.date).leaving.push(d);
    }
    for (const d of theirs) {
      if (!ov.has(d.date)) ov.set(d.date, { leaving: [], proposed: [] });
      ov.get(d.date).proposed.push(d);
    }
  }
  return ov;
}

function shiftRank(s) {
  const g = s ? (s.shift_group || "") : "";
  if (g === "mañana") return 0;
  if (g === "tarde" || g === "noche") return 1;
  if (g === "descanso") return 2;
  if (g === "libre") return 3;
  if (g === "asueto") return 4;
  return 5;
}

function cellContent(date, assigns, isPay) {
  const titleParts = [];
  for (const a of assigns) {
    const s = shiftById(a.shift_id);
    if (s) titleParts.push(`${s.name} (${hoursText(a)})${a.task ? " — " + a.task : ""}`);
  }
  const result = { title: titleParts.join(" · "), style: "", html: "" };
  const dayNum = date.split("-")[2];
  const payBadge = isPay ? `<div class="pay-badge">$</div>` : "";
  const valid = assigns
    .filter((a) => shiftById(a.shift_id))
    .sort((a, b) => shiftRank(shiftById(a.shift_id)) - shiftRank(shiftById(b.shift_id)));
  if (!valid.length) {
    result.html = `<div class="daynum">${dayNum}</div>${payBadge}`;
    return result;
  }
  const asueto = valid.filter((a) => (shiftById(a.shift_id).shift_group || "") === "asueto");
  const work = valid.filter((a) => (shiftById(a.shift_id).shift_group || "") !== "asueto");
  const blockInner = (a) => {
    const s = shiftById(a.shift_id);
    return `<span class="half-abbr">${esc(s.abbr)}</span>${a.task ? `<span class="half-task">${esc(a.task)}</span>` : ""}`;
  };
  if (work.length === 0 && asueto.length === 1) {
    const a = asueto[0];
    const s = shiftById(a.shift_id);
    const c = contrastColor(s.color);
    result.style = `background:${esc(s.color)};`;
    result.html = `
      <div class="daynum" style="color:${c}">${dayNum}</div>
      <div class="abbr-big" style="color:${c}">${esc(s.abbr)}</div>
      ${a.task ? `<div class="task-tag" style="color:${c}">${esc(a.task)}</div>` : ""}
      ${payBadge}`;
    return result;
  }
  if (work.length === 1 && asueto.length === 1) {
    const w = work[0];
    const a = asueto[0];
    const sw = shiftById(w.shift_id);
    const sa = shiftById(a.shift_id);
    result.html = `
      <div class="daynum" style="color:${contrastColor(sa.color)}">${dayNum}</div>
      <div class="half-block top" style="background:${esc(sw.color)};color:${contrastColor(sw.color)}">${blockInner(w)}</div>
      <div class="half-block bottom" style="background:${esc(sa.color)};color:${contrastColor(sa.color)}">${blockInner(a)}</div>
      ${payBadge}`;
    return result;
  }
  if (work.length === 2 && asueto.length === 1) {
    const w1 = work[0];
    const w2 = work[1];
    const a = asueto[0];
    const s1 = shiftById(w1.shift_id);
    const s2 = shiftById(w2.shift_id);
    const sa = shiftById(a.shift_id);
    const cA = contrastColor(sa.color);
    result.html = `
      <div class="daynum" style="color:${cA}">${dayNum}</div>
      <div class="tri-block t1" style="background:${esc(s1.color)};color:${contrastColor(s1.color)}">${blockInner(w1)}</div>
      <div class="tri-block t2" style="background:${esc(s2.color)};color:${contrastColor(s2.color)}">${blockInner(w2)}</div>
      <div class="tri-block t3 asueto-block" style="background:color-mix(in srgb, ${esc(sa.color)} 55%, #000 45%);color:${cA};border:2px solid ${esc(sa.color)}">${blockInner(a)}</div>
      ${payBadge}`;
    return result;
  }
  if (work.length === 1) {
    const a = work[0];
    const s = shiftById(a.shift_id);
    const c = contrastColor(s.color);
    result.style = `background:${esc(s.color)};`;
    result.html = `
      <div class="daynum" style="color:${c}">${dayNum}</div>
      <div class="abbr-big" style="color:${c}">${esc(s.abbr)}</div>
      ${a.task ? `<div class="task-tag" style="color:${c}">${esc(a.task)}</div>` : ""}
      ${payBadge}`;
    return result;
  }
  const [a1, a2] = work;
  const s1 = shiftById(a1.shift_id);
  const s2 = shiftById(a2.shift_id);
  result.html = `
    <div class="daynum" style="color:${contrastColor(s2.color)}">${dayNum}</div>
    <div class="half-block top" style="background:${esc(s1.color)};color:${contrastColor(s1.color)}">${blockInner(a1)}</div>
    <div class="half-block bottom" style="background:${esc(s2.color)};color:${contrastColor(s2.color)}">${blockInner(a2)}</div>
    ${payBadge}`;
  return result;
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

  const rowTemplate = `28px repeat(${rows}, 92px)`;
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

  for (let i = 0; i < off; i++) grid.innerHTML += `<div class="cell blank"></div>`;

  for (let dayNum = 1; dayNum <= dim; dayNum++) {
    const date = fmtDate(state.view.year, state.view.month, dayNum);
    const cell = document.createElement("div");
    cell.className = "cell";
    if (highlightWknd && isWeekend(dayNum)) cell.classList.add("weekend");
    if (date === today) cell.classList.add("today");
    if (state.paintShiftId !== null || state.swap) cell.classList.add("editing");
    if (state.swap) cell.classList.add("swapping");
    const isPay = pay && pay.eff === date;
    const isMeet = meet.eff === date;
    const payActive = state.payHighlight && isPay;
    const meetActive = state.meetHighlight && isMeet;
    if (!payActive && !meetActive) {
      const score = matchScore(date, effMap);
      if (score === 3) cell.classList.add("match-green");
      else if (score === 2) cell.classList.add("match-yellow");
      else if (score === 1) cell.classList.add("match-red");
      if (score !== null) {
        const dayCount = (activeAssign.get(date) || []).filter((a) => shiftById(a.shift_id)).length;
        if (dayCount >= 2) cell.classList.add("match-thick");
      }
    }
    if (payActive) cell.classList.add("pay-active");
    if (meetActive) cell.classList.add("meet-active");
    const swapOv = ov.get(date);
    let displayAssigns = activeAssign.get(date) || [];
    let isSwapCell = false;
    if (swapOv && swapOv.proposed.length) {
      isSwapCell = true;
      if (displayAssigns.length >= 2) displayAssigns = swapOv.proposed.slice(0, 2).map((d) => ({ shift_id: d.shift_id, task: "" }));
      else if (displayAssigns.length === 1) displayAssigns = [...displayAssigns, { shift_id: swapOv.proposed[0].shift_id, task: "" }];
      else displayAssigns = swapOv.proposed.slice(0, 2).map((d) => ({ shift_id: d.shift_id, task: "" }));
    } else if (swapOv && swapOv.leaving.length) {
      isSwapCell = true;
    }
    if (state.swap && (state.swap.mine.some((x) => x.date === date) || state.swap.theirs.some((x) => x.date === date))) {
      cell.classList.add("swap-picked");
    }
    cell.dataset.date = date;

    const dayAssigns = activeAssign.get(date) || [];
    const isLead = dayAssigns.some((a) => a.is_lead);
    const content = cellContent(date, displayAssigns, isPay);
    let extra = "";
    if (isSwapCell) extra += `<div class="swap-icon">&#8646;</div>`;
    if (isLead) extra += `<div class="lead-badge" title="Jefe de turno">&#9650;</div>`;
    if (isMeet) extra += `<div class="meet-badge" title="Día de reunión">&#9873;</div>`;
    cell.innerHTML = content.html + extra;
    if (content.style) cell.setAttribute("style", content.style);
    if (isSwapCell) cell.classList.add("swap-cell");
    let tip = content.title;
    if (isSwapCell) tip += (tip ? " · " : "") + "cambio de turno pendiente";
    if (isPay) tip += (tip ? " · " : "") + "Día de pago";
    if (isMeet) tip += (tip ? " · " : "") + "Día de reunión";
    if (isLead) tip += (tip ? " · " : "") + "Jefe de turno";
    cell.title = tip;
    cell.addEventListener("click", () => {
      if (state.swap) { handleSwapCellClick(date); return; }
      if (state.leadMode && state.section === "calendar") { handleTaskCellClick(date); return; }
      if (state.quickMode === "tasks" && state.paintTask) { handleTaskCellClick(date); return; }
      if (state.paintShiftId !== null) paint(date);
      else if (state.openDay === date) closePopover();
      else openPopover(date);
    });
    grid.appendChild(cell);
  }
}

function renderQuickbar() {
  const bar = $("#quickBar");
  bar.classList.toggle("collapsed", state.qbCollapsed);
  $("#qbToggle").textContent = state.qbCollapsed ? "▲" : "▼";
  const cal = state.section === "calendar";
  $("#qbEditWrap").classList.toggle("hidden", !cal);
  $("#qbSeqRow").classList.toggle("hidden", !cal || state.quickMode !== "shifts");
  $("#qbSwap").classList.toggle("on", !!state.swap);
  $("#qbModeShifts").classList.toggle("on", state.quickMode === "shifts");
  $("#qbModeTasks").classList.toggle("on", state.quickMode === "tasks");
  $("#qbShifts").classList.toggle("hidden", state.quickMode !== "shifts");
  $("#qbTasks").classList.toggle("hidden", state.quickMode !== "tasks");
  $("#qbLead").classList.toggle("on", state.leadMode);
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
  const qbOrder = { mañana: 0, noche: 1, tarde: 2, asueto: 3, libre: 4, descanso: 5 };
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
  for (const grp of TASK_GROUPS_UI) {
    const color = groupColor(grp.group);
    const span = document.createElement("span");
    span.className = "qb-task-group";
    span.innerHTML = `<span class="qb-task-label">${grp.label}:</span>`;
    for (const code of grp.codes) {
      const btn = document.createElement("button");
      btn.className = "qb-btn" + (state.paintTask === code ? " on" : "");
      btn.style.background = color;
      btn.style.color = contrastColor(color);
      btn.textContent = code;
      btn.title = `Asignación ${code} (${grp.label})`;
      btn.addEventListener("click", () => {
        state.paintShiftId = null;
        state.paintTask = state.paintTask === code ? null : code;
        render();
      });
      span.appendChild(btn);
    }
    tasksEl.appendChild(span);
  }
  $("#seqStart").value = state.seqStart;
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
  try {
    await api("POST", "/api/assignments/set", { person_id: state.activePersonId, date, shift_id: shiftId });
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

async function applySequence() {
  const text = $("#seqText").value.trim();
  if (!text) return;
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
  if (!v) return;
  await applySequence();
}

async function goToMonth(y, m) {
  await flushSeq();
  state.view.year = y;
  state.view.month = m;
  state.seqStart = fmtDate(y, m, 1);
  await refresh();
}

function popoverRows(date, map) {
  const rows = [];
  for (const p of state.people) {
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
  for (const g of groups) {
    const s = g.shift;
    const color = s ? s.color : "#888";
    html += `
      <div class="shift-group">
        <div class="shift-group-head">${esc(s ? `${s.abbr} - ${s.name}` : "Sin turno")}</div>
        <div class="shift-group-line" style="background:${esc(color)}"></div>`;
    for (const row of g.rows) {
      html += `
        <div class="person-line" onclick="editAssignment(${row.assignment.id})">
          <span class="emoji">${esc(row.person.emoji || "")}</span>
          <span class="pname">${esc(displayName(row.person))}${row.person.is_primary ? " ★" : ""}${row.assignment.is_lead ? ' <span class="lead-mark" title="Jefe de turno">&#9650;</span>' : ""}</span>
          <span class="task-text" style="color:${esc(color)}">${esc(row.assignment.task || "sin tarea")}</span>
          <span class="card-btns">
            <button title="Editar" onclick="event.stopPropagation(); editAssignment(${row.assignment.id})">&#9998;</button>
            <button class="del" title="Borrar" onclick="event.stopPropagation(); deleteAssignment(${row.assignment.id})">&#10005;</button>
          </span>
        </div>`;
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
      <input type="text" id="popAddTask" placeholder="Asignación (qué hace)">
      <button class="btn primary" onclick="addAssignment('${date}')">Añadir</button>
    </div>`;
  popBody.innerHTML = html;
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

async function addAssignment(date) {
  const personId = Number($("#popAddPerson").value);
  const shiftId = Number($("#popAddShift").value);
  const task = $("#popAddTask").value.trim();
  try {
    await api("POST", "/api/assignments", { person_id: personId, date, shift_id: shiftId, task });
  } catch (e) {
    showMessage(e.message);
  }
  await refresh();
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
        <input type="text" id="fTask" value="${esc(a.task)}">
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
}

async function saveAssignment(id) {
  try {
    await api("PUT", `/api/assignments/${id}`, {
      shift_id: Number($("#fShift").value),
      task: $("#fTask").value.trim(),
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
          <div class="color-picker"><input type="color" id="fColor" value="${esc(p.color)}"><span>${esc(p.color)}</span></div>
        </label>
      </div>
      <label class="check"><input type="checkbox" id="fPrimary" ${p.is_primary ? "checked" : ""}> Cuenta principal</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="savePerson(${id})">Guardar</button>
      </div>
    </div>`);
}

async function savePerson(id) {
  try {
    await api("PUT", `/api/people/${id}`, {
      name: $("#fName").value.trim(),
      color: $("#fColor").value,
      is_primary: $("#fPrimary").checked,
      emoji: $("#fEmoji").value.trim(),
      nick: $("#fNick").value.trim(),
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
  const ok = await confirmDialog(`¿Borrar a ${p ? p.name : ""} y todas sus asignaciones?`);
  if (!ok) return;
  try { await api("DELETE", `/api/people/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
}

function addPersonModal() {
  const c = PERSON_COLORS[Math.floor(Math.random() * PERSON_COLORS.length)];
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
            <button class="btn small" onclick="event.preventDefault(); document.getElementById('fColor').value = '#4da3ff'">Por defecto</button>
          </div>
        </label>
      </div>
      <label class="check"><input type="checkbox" id="fPrimary"> Cuenta principal</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="createPerson()">Añadir</button>
      </div>
    </div>`);
}

async function createPerson() {
  try {
    await api("POST", "/api/people", {
      name: $("#fName").value.trim(),
      color: $("#fColor").value,
      is_primary: $("#fPrimary").checked,
      emoji: $("#fEmoji").value.trim(),
      nick: $("#fNick").value.trim(),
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
  openModal("Editar turno", `
    <div class="form">
      <div class="row">
        <label>Nombre
          <input type="text" id="fName" value="${esc(s.name)}">
        </label>
        <label style="max-width:80px">Abrev.
          <input type="text" id="fAbbr" value="${esc(s.abbr)}" maxlength="2">
        </label>
      </div>
      <label>Color
        <div class="color-picker"><input type="color" id="fColor" value="${esc(s.color)}"></div>
      </label>
      <div class="row">
        <label>Inicio
          <input type="time" id="fStart" value="${esc(s.start_time || "")}">
        </label>
        <label>Fin
          <input type="time" id="fEnd" value="${esc(s.end_time || "")}">
        </label>
      </div>
      <label class="check"><input type="checkbox" id="fOff" ${s.is_off ? "checked" : ""}> Día libre (sin horario)</label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="saveShift(${id})">Guardar</button>
      </div>
    </div>`);
}

async function saveShift(id) {
  try {
    await api("PUT", `/api/shifts/${id}`, {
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

async function deleteShift(id) {
  const s = shiftById(id);
  const ok = await confirmDialog(`¿Borrar el turno ${s ? s.name : ""}? Se borrarán sus asignaciones.`);
  if (!ok) return;
  try { await api("DELETE", `/api/shifts/${id}`); } catch (e) { showMessage(e.message); }
  await refresh();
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
      <label>Tema
        <select id="fTheme">
          <option value="dark" ${s.theme === "dark" ? "selected" : ""}>Oscuro</option>
          <option value="light" ${s.theme === "light" ? "selected" : ""}>Claro</option>
        </select>
      </label>
      <label>Primer día de la semana
        <select id="fFirstDay">
          <option value="monday" ${s.first_day === "monday" ? "selected" : ""}>Lunes</option>
          <option value="sunday" ${s.first_day === "sunday" ? "selected" : ""}>Domingo</option>
        </select>
      </label>
      <label class="check"><input type="checkbox" id="fWeek" ${s.show_week_of_month !== "0" ? "checked" : ""}> Mostrar semana del mes</label>
      <label class="check"><input type="checkbox" id="fWeekHours" ${s.show_week_hours !== "0" ? "checked" : ""}> Mostrar horas de la semana</label>
      <label class="check"><input type="checkbox" id="fExportTasks" ${s.export_tasks === "1" ? "checked" : ""}> Mostrar asignaciones en la imagen exportada</label>
      <label class="check"><input type="checkbox" id="fWeekend" ${s.highlight_weekends !== "0" ? "checked" : ""}> Resaltar fines de semana (contorno)</label>
      <label>Color contorno fin de semana
        <div class="color-picker"><input type="color" id="fWeekendBorder" value="${esc(s.weekend_border_color || "#f1c40f")}"></div>
      </label>
      <label>Color letras Sáb/Dom
        <div class="color-picker"><input type="color" id="fWeekendLetter" value="${esc(s.weekend_letter_color || "#e74c3c")}"></div>
      </label>
      <label>Día de pago (0 = desactivado; si cae en domingo se traslada al viernes)
        <input type="number" id="fPayDay" value="${esc(s.pay_day || "0")}" min="0" max="31">
      </label>
      <label>Día de reunión (0 = automático: último viernes del mes)
        <input type="number" id="fMeetDay" value="${esc(s.meeting_day || "0")}" min="0" max="31">
      </label>
      <label>Objetivo de horas semanales
        <input type="number" id="fTarget" value="${esc(s.weekly_hours_target || "40")}" min="0">
      </label>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="saveSettings()">Guardar</button>
      </div>
    </div>`);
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
  state.swap = { personB: null, mine: [], theirs: [], side: "mine" };
  state.suggestions = [];
  state.paintShiftId = null;
  render();
}

function handleSwapCellClick(date) {
  const sw = state.swap;
  const map = byPersonDate();
  const tstr = todayStr();
  const anchorDate = (sw.mine[0] || sw.theirs[0] || {}).date || null;
  const pickWork = (pid, date) => {
    const assigns = (map.get(pid) || new Map()).get(date) || [];
    return assigns.filter((a) => {
      const s = shiftById(a.shift_id);
      return s && !s.is_off;
    });
  };
  const pushPick = (pid, list, entry) => {
    const idx = list.findIndex((x) => x.id === entry.id);
    if (idx >= 0) {
      list.splice(idx, 1);
      return;
    }
    if (list.length >= 2) {
      showMessage("Máximo 2 turnos por lado");
      return;
    }
    if (entry.date < tstr) {
      showMessage("Solo se pueden cambiar días futuros");
      return;
    }
    if (anchorDate) {
      const diff = Math.abs((new Date(entry.date) - new Date(anchorDate)) / 86400000);
      if (diff > 7) {
        showMessage("Los turnos del cambio deben estar dentro de 7 días");
        return;
      }
    }
    if (list.reduce((s, x) => s + x.hours, 0) + entry.hours > 16 * 60) {
      showMessage("Máximo 16h de turnos por lado (una noche o dos mañanas)");
      return;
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
  if (sw.side === "mine") {
    const work = pickWork(state.activePersonId, date);
    if (!work.length) {
      showMessage("No tienes turno de trabajo este día");
      return;
    }
    if (work.length > 1) {
      sw.pending = { pid: state.activePersonId, date, list: "mine", entries: work.map(snapshot) };
      renderSwapPanel();
      return;
    }
    pushPick(state.activePersonId, sw.mine, snapshot(work[0]));
  } else {
    if (!sw.personB) {
      showMessage("Primero selecciona la otra persona");
      return;
    }
    const work = pickWork(sw.personB, date);
    if (!work.length) {
      showMessage("Esa persona no tiene turno de trabajo este día");
      return;
    }
    if (work.length > 1) {
      sw.pending = { pid: sw.personB, date, list: "theirs", entries: work.map(snapshot) };
      renderSwapPanel();
      return;
    }
    pushPick(sw.personB, sw.theirs, snapshot(work[0]));
  }
  renderSwapPanel();
  renderCalendar();
}

async function loadSuggestions() {
  const sw = state.swap;
  if (!sw || !sw.mine.length) {
    pushTray("Selecciona primero tu turno para buscar cambios", "info");
    state.suggestions = [];
    renderSuggestList();
    return;
  }
  state.suggestions = [];
  renderSuggestList();
  pushTray("Buscando cambios posibles…", "info");
  try {
    state.suggestions = await api("POST", "/api/swaps/suggestions", {
      person_a: state.activePersonId,
      ids_a: sw.mine.map((x) => x.id),
      year: state.view.year,
      month: state.view.month,
    });
    const total = state.suggestions.reduce((s, x) => s + x.combos.length, 0);
    if (total > 0) {
      pushTray(`${total} opción${total !== 1 ? "es" : ""} de cambio encontrada${total !== 1 ? "s" : ""} (${state.suggestions.length} persona${state.suggestions.length !== 1 ? "s" : ""})`, "ok");
    } else {
      pushTray("Sin cambios viables según las reglas (ventana 7 días, rachas, 16h)", "warn");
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
    if (state.swap && state.swap.mine.length) {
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
          ${combo.compensa ? '<span class="sug-ok">✓ compensa</span>' : '<span class="sug-warn">no compensa</span>'}
        </div>`;
    }
  }
}

function renderSwapPanel() {
  const sw = state.swap;
  const open = !!sw && state.section === "calendar";
  $("#swapPanel").classList.toggle("hidden", !open);
  if (!open) return;
  const sel = $("#swapPersonB");
  sel.innerHTML = `<option value="">— sin seleccionar —</option>` + state.people
    .filter((p) => p.id !== state.activePersonId)
    .map((p) => `<option value="${p.id}" ${sw.personB === p.id ? "selected" : ""}>${esc(labelOf(p))}</option>`)
    .join("");
  const sug = $("#swapSuggest");
  sug.innerHTML = "";
  if (sw.personB) {
    const p = personById(sw.personB);
    if (p) {
      const chip = document.createElement("div");
      chip.className = "chip selected";
      chip.innerHTML = `<span class="emoji">${esc(p.emoji || "")}</span><span class="dot" style="background:${esc(p.color)}"></span>${esc(displayName(p))} <span class="x">×</span>`;
      chip.addEventListener("click", () => {
        sw.personB = null;
        renderSwapPanel();
      });
      sug.appendChild(chip);
    }
  }
  $("#swapSideMine").classList.toggle("on", sw.side === "mine");
  $("#swapSideTheirs").classList.toggle("on", sw.side === "theirs");
  $("#swapMineList").innerHTML = sw.mine.map((x) => `<span class="swap-tag" style="background:${esc(x.color)};color:${contrastColor(x.color)}" onclick="removeSwapPick('mine', ${x.id})">${shortDateLabel(x.date)} ${esc(x.abbr)} ×</span>`).join("");
  $("#swapTheirsList").innerHTML = sw.theirs.map((x) => `<span class="swap-tag" style="background:${esc(x.color)};color:${contrastColor(x.color)}" onclick="removeSwapPick('theirs', ${x.id})">${shortDateLabel(x.date)} ${esc(x.abbr)} ×</span>`).join("");
  const hMine = sw.mine.reduce((s, x) => s + x.hours, 0);
  const hTheirs = sw.theirs.reduce((s, x) => s + x.hours, 0);
  $("#swapHours").innerHTML = `Horas: <strong>${fmtHours(hMine)}</strong> &#8596; <strong>${fmtHours(hTheirs)}</strong> ${hMine && hTheirs && hMine !== hTheirs ? `<span class="warn-text">(no se compensan)</span>` : ""}`;
  $("#swapHint").textContent = sw.side === "mine"
    ? "Haz click en un día tuyo con turno (máx 16h, futuros, dentro de 7 días)"
    : "Haz click en un día de la otra persona con turno (máx 16h, futuros, dentro de 7 días)";
  const chooser = $("#swapPickChooser");
  chooser.innerHTML = "";
  if (sw.pending) {
    chooser.classList.remove("hidden");
    chooser.innerHTML = `<div class="swap-pick-row">
      <span>${sw.pending.date.slice(8)} (${sw.pending.list === "mine" ? "tuyo" : "de la otra persona"}) — elige el turno:</span>
      ${sw.pending.entries.map((e) => `<span class="sp-chip" style="background:${esc(e.color)};color:${contrastColor(e.color)}" onclick="chooseSwapPick(${e.id})">${esc(e.abbr)} ${esc(e.shift_name)}</span>`).join("")}
      <button class="btn small" onclick="cancelSwapPick()">×</button>
    </div>`;
  } else {
    chooser.classList.add("hidden");
  }
  renderSuggestList();
}

async function proposeSwap() {
  const sw = state.swap;
  if (!sw) return;
  if (!sw.personB) { showMessage("Selecciona la otra persona"); return; }
  if (!sw.mine.length || !sw.theirs.length) { showMessage("Selecciona tu turno y el de la otra persona"); return; }
  const hMine = sw.mine.reduce((s, x) => s + x.hours, 0);
  const hTheirs = sw.theirs.reduce((s, x) => s + x.hours, 0);
  if (hMine !== hTheirs) {
    const ok = await confirmDialog(`Las horas no se compensan: ${fmtHours(hMine)} ↔ ${fmtHours(hTheirs)}. ¿Proponer igualmente?`);
    if (!ok) return;
  }
  try {
    const d = await api("POST", "/api/swaps", {
      person_a: state.activePersonId,
      person_b: sw.personB,
      ids_a: sw.mine.map((x) => x.id),
      ids_b: sw.theirs.map((x) => x.id),
      year: state.view.year,
      month: state.view.month,
    });
    const newest = (d.swaps || []).find((s) => s.status === "pendiente" && s.exception);
    if (newest) {
      showMessage("Cambio propuesto. Supera el límite de 2 cambios del mes: necesitará excepción para aprobarse.");
    }
  } catch (e) {
    showMessage(e.message);
    return;
  }
  state.swap = null;
  state.suggestions = [];
  await refresh();
}

function swapCard(sw, done) {
  const pa = personById(sw.person_a);
  const pb = personById(sw.person_b);
  const chipsA = sw.details.a.length
    ? sw.details.a.map((d) => `<span class="sc-chip" style="background:${esc(d.color)};color:${contrastColor(d.color)}">${fullDateLabel(d.date)} · ${esc(d.abbr)} ${esc(d.shift_name)}</span>`).join(" ")
    : "—";
  const chipsB = sw.details.b.length
    ? sw.details.b.map((d) => `<span class="sc-chip" style="background:${esc(d.color)};color:${contrastColor(d.color)}">${fullDateLabel(d.date)} · ${esc(d.abbr)} ${esc(d.shift_name)}</span>`).join(" ")
    : "—";
  const badge = done ? `<span class="sc-status st-${esc(sw.status)}">${esc(sw.status)}</span>` : "";
  const excTag = !done && sw.exception ? `<span class="sc-status st-excepcion">límite mensual</span>` : "";
  const approveBtn = sw.exception
    ? `<button class="btn primary sw-approve-exc" data-id="${sw.id}">Aprobar (excepción)</button>`
    : `<button class="btn primary sw-approve" data-id="${sw.id}">Aprobar</button>`;
  const delLabel = done ? "Borrar del historial" : "Borrar";
  return `
    <div class="swap-card ${done ? "done" : ""}">
      <div class="sc-title">${esc(labelOf(pa))} &#8646; ${esc(labelOf(pb))} ${badge} ${excTag}</div>
      <div class="sc-line"><strong>${esc(displayName(pa))}</strong> da: ${chipsA}</div>
      <div class="sc-line"><strong>${esc(displayName(pb))}</strong> da: ${chipsB}</div>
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
  let html = `<h3 class="stats-title">Cambios de turno</h3>`;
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
}

async function deleteSwap(id) {
  const ok = await confirmDialog("¿Borrar este cambio de turno? No se aplicará.");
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
  let hasAsueto = false;
  let hasOther = false;
  for (const a of assigns) {
    const s = shiftById(a.shift_id);
    if (!s) continue;
    if (s.is_off) { hasOff = true; continue; }
    if ((s.shift_group || "") === "asueto") { hasAsueto = true; continue; }
    hasWork = true;
    const g = s.shift_group || "";
    if (WORK_GROUPS.includes(g)) groups.add(g);
    else hasOther = true;
  }
  if (!hasWork) return hasOff || hasAsueto ? "libre" : "vacío";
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
    total += assigns.filter((a) => {
      const s = shiftById(a.shift_id);
      return s && !s.is_off && (s.shift_group || "") !== "asueto";
    }).length;
    for (const a of assigns) hours += durOf(a);
    counts[classifyDay(assigns)]++;
    const dayUnits = assigns.reduce((sum, a) => {
      const s = shiftById(a.shift_id);
      if (!s || s.is_off || (s.shift_group || "") === "asueto") return sum;
      return sum + ((s.shift_group || "") === "noche" ? 2 : 1);
    }, 0);
    if (dayUnits > 0) worked += dayUnits;
  }
  return { ...counts, worked, hours, total };
}

function taskKeyOf(a) {
  return a.task && a.task.trim() ? a.task.trim() : "Sin tarea";
}

function isTaskable(a) {
  const s = shiftById(a.shift_id);
  return s && !s.is_off && (s.shift_group || "") !== "asueto";
}

function taskKeysAll() {
  const keys = new Set();
  const all = state.stats ? state.stats.assignments : state.assignments;
  for (const a of all) {
    if (isTaskable(a) && taskKeyOf(a) !== "Sin tarea") keys.add(taskKeyOf(a));
  }
  return [...keys];
}

function taskCountsFor(pid, taskKey, period) {
  let list;
  if (period === "mes") {
    list = personMonthAssignments(pid);
  } else {
    const all = (state.stats ? state.stats.assignments : []).filter((a) => a.person_id === pid);
    if (period === "año") {
      const y = state.view.year;
      list = all.filter((a) => a.date >= `${y}-01-01` && a.date < `${y + 1}-01-01`);
    } else {
      list = all;
    }
  }
  return list.filter((a) => isTaskable(a) && taskKeyOf(a) === taskKey).length;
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
    </div>`;
}

function renderTopTable() {
  const keys = taskKeysAll();
  const freq = (k) => state.people.reduce((s, p) => s + taskCountsFor(p.id, k, "total"), 0);
  keys.sort((a, b) => freq(b) - freq(a) || a.localeCompare(b, "es"));
  if (!keys.length) return `<div class="empty-note">Sin asignaciones registradas.</div>`;
  const cellOf = (taskKey, period) => {
    let best = null;
    for (const p of state.people) {
      const c = taskCountsFor(p.id, taskKey, period);
      if (c <= 0) continue;
      if (!best || c > best.count || (c === best.count && displayName(p).localeCompare(displayName(best.p)) < 0)) {
        best = { p, count: c };
      }
    }
    return best ? `${esc(displayName(best.p))} (${best.count})` : "—";
  };
  return `
    <div class="stats-table-wrap">
      <table class="stats-table">
        <thead><tr>
          <th>Asignación</th><th>Mes</th><th>Año</th><th>Total</th>
        </tr></thead>
        <tbody>${keys.map((k) => `
          <tr>
            <td>${esc(k)}</td>
            <td>${cellOf(k, "mes")}</td>
            <td>${cellOf(k, "año")}</td>
            <td>${cellOf(k, "total")}</td>
          </tr>`).join("")}</tbody>
      </table>
    </div>`;
}

function asuetoStats(pid) {
  const map = byPersonDate().get(pid) || new Map();
  let hours = 0;
  let days = 0;
  for (const [date, arr] of map) {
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
    else if (g === "descanso") hours += 8 * 60;
    else hours += durOf(co);
  }
  return { hours, days };
}

function renderStats() {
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
        ${renderTaskTable(active.id)}`;
    }
  } else {
    const rows = state.people.map((p) => ({ p, m: monthCounts(p.id), asueto: asuetoStats(p.id) }));
    const maxN = Math.max(0, ...rows.map((r) => r.m.noche));
    const maxAsueto = Math.max(0, ...rows.map((r) => r.asueto.hours));
    html += `<div class="stats-table-wrap"><table class="stats-table">
      <thead><tr>
        <th>Persona</th><th>Días trabajados</th><th>Horas</th><th>M</th><th>N</th><th>T</th><th>Mañana/Tarde</th><th>24h</th><th>Libre</th><th>Asueto h</th><th>Asignaciones</th>
      </tr></thead><tbody>`;
    for (const x of rows) {
      const m = x.m;
      const topN = m.noche === maxN && maxN > 0 ? " top" : "";
      const topA = x.asueto.hours === maxAsueto && maxAsueto > 0 ? " top" : "";
      html += `<tr class="${active && x.p.id === active.id ? "sel" : ""}" onclick="selectPerson(${x.p.id})">
        <td>${esc(labelOf(x.p))}</td>
        <td>${m.worked}</td>
        <td>${fmtHours(m.hours)}</td>
        <td>${m.mañana}</td>
        <td class="${topN}">${m.noche}</td>
        <td>${m.tarde}</td>
        <td>${m.completo}</td>
        <td>${m["24h"]}</td>
        <td>${m.libre}</td>
        <td class="${topA}">${x.asueto.days ? `${fmtHours(x.asueto.hours)} (${x.asueto.days}d)` : "0"}</td>
        <td>${m.total}</td>
      </tr>`;
    }
    html += `</tbody></table></div>`;
    html += `<h4 class="stats-sub">Personas por asignación (mes / año / total)</h4>`;
    html += renderTopTable();
  }
  el.innerHTML = html;
  $("#segOne").addEventListener("click", () => { state.statsAll = false; render(); });
  $("#segAll").addEventListener("click", () => { state.statsAll = true; render(); });
  el.querySelectorAll(".th-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const k = btn.dataset.k;
      if (state.taskSort.key === k) state.taskSort.dir = -state.taskSort.dir;
      else state.taskSort = { key: k, dir: 1 };
      renderStats();
    });
  });
}

function openMonthPicker() {
  state.pickerYear = state.view.year;
  $("#monthPicker").classList.remove("hidden");
  renderMonthPicker();
}

function closeMonthPicker() {
  $("#monthPicker").classList.add("hidden");
}

function renderMonthPicker() {
  $("#mpYear").textContent = state.pickerYear;
  const g = $("#mpGrid");
  g.innerHTML = "";
  for (let m = 1; m <= 12; m++) {
    const b = document.createElement("button");
    b.className = "mp-month" + (m === state.view.month && state.pickerYear === state.view.year ? " on" : "");
    b.textContent = MONTHS[m - 1].slice(0, 3);
    b.addEventListener("click", () => {
      closeMonthPicker();
      goToMonth(state.pickerYear, m);
    });
    g.appendChild(b);
  }
}

function turnsUntilPay() {
  const pay = payInfo();
  if (!pay) return 0;
  return turnsUntilDate(pay.eff);
}

function openPayPop() {
  const pay = payInfo();
  if (!pay) {
    showMessage("Configura el día de pago en Opciones (O)");
    return;
  }
  const tstr = todayStr();
  const diff = Math.max(0, Math.round((new Date(pay.eff) - new Date(tstr)) / 86400000));
  const turns = turnsUntilPay();
  $("#payPopBody").innerHTML = `
    <div class="form">
      <p class="pay-modal-text">Pago: <strong>${pay.label}</strong>${pay.shifted ? " (trasladado por caer en domingo)" : ""}</p>
      <p class="pay-modal-text big">Faltan ${diff} día${diff !== 1 ? "s" : ""} · ${turns} turno${turns !== 1 ? "s" : ""}</p>
      <label class="check"><input type="checkbox" id="fPayPersist" ${state.payPersist ? "checked" : ""} onclick="setPayPersist(this.checked)"> Mantener resaltado al cerrar</label>
      <div class="btn-row">
        <button class="btn" onclick="closePayPop()">Cerrar</button>
        <button class="btn primary" onclick="togglePayHighlight()">${state.payHighlight ? "Quitar resaltado" : "Resaltar en calendario"}</button>
      </div>
    </div>`;
  $("#payPop").classList.remove("hidden");
  positionPayPop();
}

function closePayPop() {
  $("#payPop").classList.add("hidden");
  if (!state.payPersist && state.payHighlight) {
    state.payHighlight = false;
    render();
  }
}

function positionPayPop() {
  const pop = $("#payPop");
  const box = $("#payBox");
  const rect = box.getBoundingClientRect();
  const pw = pop.offsetWidth;
  const ph = pop.offsetHeight;
  let left = rect.left;
  if (left + pw > window.innerWidth - 10) left = Math.max(10, window.innerWidth - pw - 10);
  let top = rect.bottom + 8;
  if (top + ph > window.innerHeight - 10) top = Math.max(10, rect.top - ph - 8);
  pop.style.left = `${left}px`;
  pop.style.top = `${top}px`;
}

function togglePayHighlight() {
  state.payHighlight = !state.payHighlight;
  closePayPop();
  render();
}

function openMeetPop() {
  const meet = meetingInfo();
  const tstr = todayStr();
  const diff = Math.max(0, Math.round((new Date(meet.eff) - new Date(tstr)) / 86400000));
  const turns = turnsUntilDate(meet.eff);
  const auto = meet.auto;
  $("#meetPopBody").innerHTML = `
    <div class="form">
      <p class="pay-modal-text">Reunión: <strong>${meet.label}</strong>${auto ? " (último viernes del mes)" : ""}</p>
      <p class="pay-modal-text big">Faltan ${diff} día${diff !== 1 ? "s" : ""} · ${turns} turno${turns !== 1 ? "s" : ""}</p>
      <label class="check"><input type="checkbox" id="fMeetPersist" ${state.meetPersist ? "checked" : ""} onclick="setMeetPersist(this.checked)"> Mantener resaltado al cerrar</label>
      <div class="row">
        <label>Día de reunión
          <input type="number" id="fMeetDay" value="${esc(state.settings.meeting_day || "0")}" min="0" max="31">
        </label>
      </div>
      <p class="pay-modal-text" style="color:var(--muted);font-size:12px">0 = automático (último viernes del mes). Pon un día para una excepción.</p>
      <div class="btn-row">
        <button class="btn" onclick="closeMeetPop()">Cerrar</button>
        <button class="btn primary" onclick="saveMeetDay()">Guardar</button>
        <button class="btn" onclick="toggleMeetHighlight()">${state.meetHighlight ? "Quitar resaltado" : "Resaltar"}</button>
      </div>
    </div>`;
  $("#meetPop").classList.remove("hidden");
  positionMeetPop();
}

function closeMeetPop() {
  $("#meetPop").classList.add("hidden");
  if (!state.meetPersist && state.meetHighlight) {
    state.meetHighlight = false;
    render();
  }
}

function positionMeetPop() {
  const pop = $("#meetPop");
  const box = $("#meetBox");
  const rect = box.getBoundingClientRect();
  const pw = pop.offsetWidth;
  const ph = pop.offsetHeight;
  let left = rect.left;
  if (left + pw > window.innerWidth - 10) left = Math.max(10, window.innerWidth - pw - 10);
  let top = rect.bottom + 8;
  if (top + ph > window.innerHeight - 10) top = Math.max(10, rect.top - ph - 8);
  pop.style.left = `${left}px`;
  pop.style.top = `${top}px`;
}

function toggleMeetHighlight() {
  state.meetHighlight = !state.meetHighlight;
  closeMeetPop();
  render();
}

async function saveMeetDay() {
  const value = $("#fMeetDay").value;
  try {
    await api("POST", "/api/settings", { meeting_day: value });
  } catch (e) {
    showMessage(e.message);
    return;
  }
  closeMeetPop();
  await refresh();
}

function turnsUntilDate(effDate) {
  const tstr = todayStr();
  const map = byPersonDate().get(state.activePersonId);
  if (!map) return 0;
  let n = 0;
  for (const [date, arr] of map) {
    if (date < tstr || date > effDate) continue;
    if (arr.some((a) => { const s = shiftById(a.shift_id); return s && !s.is_off; })) n++;
  }
  return n;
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
  const n = (p && p.name) || "";
  return n.charAt(0).toUpperCase() + n.slice(1);
}

function exportImage() {
  if (state.section === "stats") exportStatsImage();
  else exportCalendarImage();
}

function exportCalendarImage() {
  const off = firstWeekdayOffset();
  const dim = daysInMonth();
  const rows = Math.ceil((off + dim) / 7);
  const cw = 130, ch = 84, hw = 30, margin = 20, weekw = 62, gap = 4;
  const dark = state.settings.theme !== "light";
  const bg = dark ? "#14161a" : "#f4f5f7";
  const bg2 = dark ? "#1d2026" : "#ffffff";
  const fg = dark ? "#e8eaed" : "#20242c";
  const muted = dark ? "#9aa0a8" : "#6a7078";
  const showTasks = state.settings.export_tasks === "1";

  const canvas = document.createElement("canvas");
  canvas.width = margin * 2 + weekw + gap + 7 * cw + 6 * gap;
  canvas.height = margin * 2 + 64 + hw + gap + rows * (ch + gap);
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = bg;
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.fillStyle = fg;
  ctx.font = "bold 20px Segoe UI, sans-serif";
  ctx.textAlign = "left";
  ctx.fillText(`${MONTHS[state.view.month - 1]} ${state.view.year}`, margin, margin + 24);
  const active = personById(state.activePersonId);
  if (active) {
    ctx.fillStyle = fg;
    ctx.font = "700 15px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    ctx.fillText(capName(active), canvas.width / 2, margin + 44);
  }

  const gridX = margin + weekw + gap;
  const headerY = margin + 64;
  ctx.font = "600 12px Segoe UI, sans-serif";
  ctx.textAlign = "center";
  const wdWeekend = state.settings.first_day === "monday" ? new Set([5, 6]) : new Set([0, 6]);
  const letterColor = state.settings.weekend_letter_color || "#e74c3c";
  dayNames().forEach((name, i) => {
    ctx.fillStyle = wdWeekend.has(i) ? letterColor : muted;
    ctx.fillText(name, gridX + i * (cw + gap) + cw / 2, headerY + hw / 2 + 4);
  });

  const map = byPersonDate();
  const scoreMap = state.selectedSearch.size ? effectiveByPersonDate() : map;
  const activeAssign = state.activePersonId ? (map.get(state.activePersonId) || new Map()) : new Map();
  const highlightWknd = state.settings.highlight_weekends !== "0";
  const showWeeks = state.settings.show_week_of_month !== "0";
  const showHours = state.settings.show_week_hours !== "0";
  const pay = payInfo();
  const meet = meetingInfo();

  const cellY = headerY + hw + gap;
  for (let r = 0; r < rows; r++) {
    const y = cellY + r * (ch + gap);
    const hours = weekHoursForActive(r, off);
    ctx.fillStyle = muted;
    ctx.font = "11px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    let wkLabel = showWeeks ? `S${r + 1}` : "";
    if (showHours) wkLabel += (wkLabel ? "\n" : "") + fmtHours(hours);
    wkLabel.split("\n").forEach((line, li) => ctx.fillText(line, margin + weekw / 2, y + ch / 2 - 6 + li * 14));
    for (let col = 0; col < 7; col++) {
      const dayNum = r * 7 - off + col + 1;
      const x = gridX + col * (cw + gap);
      if (dayNum < 1 || dayNum > dim) continue;
      const date = fmtDate(state.view.year, state.view.month, dayNum);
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
      const score = matchScore(date, scoreMap);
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
    }
  }
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_${state.view.year}-${pad(state.view.month)}.png`;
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

function exportStatsImage() {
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
  const pngTop = (taskKey, period) => {
    let best = null;
    for (const p of state.people) {
      const c = taskCountsFor(p.id, taskKey, period);
      if (c <= 0) continue;
      if (!best || c > best.count || (c === best.count && p.name.localeCompare(best.p.name) < 0)) best = { p, count: c };
    }
    return best ? `${capName(best.p)} (${best.count})` : "—";
  };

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
        headers: ["Asignación", "Mes", "Año", "Total"],
        rows: taskKeys.map((k) => [k, taskCountsFor(active.id, k, "mes"), taskCountsFor(active.id, k, "año"), taskCountsFor(active.id, k, "total")]),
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
      title: "Personas por asignación (mes / año / total)",
      lines: [],
      table: {
        headers: ["Asignación", "Mes", "Año", "Total"],
        rows: taskKeys.map((k) => [k, pngTop(k, "mes"), pngTop(k, "año"), pngTop(k, "total")]),
      },
    });
  }

  const measureTableW = (headers, rows) => {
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
  };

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
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_stats_${state.view.year}-${pad(state.view.month)}.png`;
  link.click();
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
  $("#modalBack").classList.remove("hidden");
}
function closeModal() { $("#modalBack").classList.add("hidden"); }

function setSection(s) {
  if (s === state.section) return;
  state.openDay = null;
  if (s !== "calendar") state.swap = null;
  state.section = s;
  if (s === "stats") {
    fetchStats().then(render).catch((e) => { showMessage(e.message); render(); });
  } else {
    render();
  }
}

async function selectPerson(id) {
  await flushSeq();
  state.activePersonId = id;
  state.paintShiftId = null;
  render();
}

function bindEvents() {
  $("#tabCalendar").addEventListener("click", () => setSection("calendar"));
  $("#tabStats").addEventListener("click", () => setSection("stats"));
  $("#tabSwaps").addEventListener("click", () => setSection("swaps"));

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

  $("#payBox").addEventListener("click", () => {
    const pay = payInfo();
    if (!pay) {
      showMessage("Configura el día de pago en Opciones (O)");
      return;
    }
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
    render();
  });
  $("#qbModeTasks").addEventListener("click", () => {
    state.quickMode = "tasks";
    state.paintShiftId = null;
    render();
  });
  $("#qbLead").addEventListener("click", () => {
    state.leadMode = !state.leadMode;
    state.paintShiftId = null;
    render();
  });

  $("#qbPerson").addEventListener("change", (e) => selectPerson(Number(e.target.value)));
  $("#qbFill").addEventListener("click", async () => {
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
  $("#swapSearchBtn").addEventListener("click", loadSuggestions);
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
  $("#swapClose").addEventListener("click", () => { state.swap = null; render(); });
  $("#swapPersonB").addEventListener("change", (e) => {
    state.swap.personB = e.target.value ? Number(e.target.value) : null;
    renderSwapPanel();
  });
  $("#swapSideMine").addEventListener("click", () => { state.swap.side = "mine"; renderSwapPanel(); });
  $("#swapSideTheirs").addEventListener("click", () => { state.swap.side = "theirs"; renderSwapPanel(); });
  $("#swapPropose").addEventListener("click", proposeSwap);

  $("#seqApply").addEventListener("click", applySequence);
  $("#seqText").addEventListener("keydown", (e) => { if (e.key === "Enter") applySequence(); });
  $("#seqStart").addEventListener("change", (e) => { state.seqStart = e.target.value; });
  $("#popClose").addEventListener("click", closePopover);

  $("#searchInput").addEventListener("focus", () => { state.searchOpen = true; renderSearchBar(); });
  $("#searchInput").addEventListener("input", renderSearchBar);
  $("#searchInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      const first = $("#searchSuggest .chip");
      if (first) first.click();
      e.preventDefault();
    } else if (e.key === "Escape") {
      $("#searchInput").value = "";
      renderSearchBar();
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
      if (kind === "sqlite") window.location.href = "/api/export/sqlite";
      else if (kind === "csv") window.location.href = "/api/export/csv";
      else window.location.href = "/api/export/json";
      document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
    });
  });
  document.querySelectorAll(".export-image").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll(".io-menu").forEach((m) => m.classList.add("hidden"));
      exportImage();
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
      if (state.paintTask || state.leadMode || state.paintShiftId !== null) {
        state.paintTask = null;
        state.leadMode = false;
        state.paintShiftId = null;
        render();
      }
    }
  }, true);

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("#errBack").classList.contains("hidden")) { $("#errBack").classList.add("hidden"); return; }
      if (!$("#confirmBack").classList.contains("hidden")) { resolveConfirm(false); return; }
      if (!$("#modalBack").classList.contains("hidden")) closeModal();
      else if (state.swap) { state.swap = null; render(); }
      else if (state.paintTask || state.leadMode) { state.paintTask = null; state.leadMode = false; render(); }
      else if (state.paintShiftId !== null) { state.paintShiftId = null; render(); }
      else if (state.openDay) closePopover();
      else if (!$("#payPop").classList.contains("hidden")) closePayPop();
      else if (!$("#meetPop").classList.contains("hidden")) closeMeetPop();
      else if (!$("#monthPicker").classList.contains("hidden")) closeMonthPicker();
      else if (state.searchOpen) { state.searchOpen = false; renderSearchBar(); }
      return;
    }
    if (!$("#modalBack").classList.contains("hidden") || !$("#errBack").classList.contains("hidden") || !$("#confirmBack").classList.contains("hidden")) return;
    const tag = (e.target.tagName || "").toLowerCase();
    const typing = tag === "input" || tag === "textarea" || tag === "select" || e.target.isContentEditable;
    if (typing) return;
    const key = e.key.toLowerCase();
    if (e.key === "ArrowLeft") { $("#prevMonth").click(); e.preventDefault(); }
    else if (e.key === "ArrowRight") { $("#nextMonth").click(); e.preventDefault(); }
    else if (e.key === ",") { $("#todayBtn").click(); e.preventDefault(); }
    else if (key === "h") openHelp();
    else if (key === "o") openSettings();
    else if (e.key === ".") {
      $("#searchInput").focus();
      e.preventDefault();
    }
    else if (e.key === "Enter" && tag !== "button") {
      if ($("#seqText").value.trim()) applySequence();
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
  sw[side] = sw[side].filter((x) => x.id !== id);
  state.suggestions = [];
  renderSwapPanel();
  renderCalendar();
};
window.chooseSwapPick = (entryId) => {
  const sw = state.swap;
  if (!sw || !sw.pending) return;
  const entry = sw.pending.entries.find((e) => e.id === entryId);
  if (!entry) return;
  const list = sw.pending.list === "mine" ? sw.mine : sw.theirs;
  const idx = list.findIndex((x) => x.id === entry.id);
  if (idx >= 0) list.splice(idx, 1);
  else if (list.length >= 2) { showMessage("Máximo 2 turnos por lado"); }
  else if (list.reduce((s, x) => s + x.hours, 0) + entry.hours > 16 * 60) { showMessage("Máximo 16h por lado"); }
  else list.push(entry);
  sw.pending = null;
  state.suggestions = [];
  renderSwapPanel();
  renderCalendar();
};
window.cancelSwapPick = () => {
  if (state.swap) state.swap.pending = null;
  renderSwapPanel();
};

bindEvents();
fetchState().catch((e) => showMessage(e.message));
