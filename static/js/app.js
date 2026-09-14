const $ = (sel) => document.querySelector(sel);

const MONTHS = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
const DAYS_MON = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"];
const DAYS_SUN = ["Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb"];

const state = {
  settings: {},
  shifts: [],
  people: [],
  assignments: [],
  view: { year: new Date().getFullYear(), month: new Date().getMonth() + 1 },
  activePersonId: null,
  paintShiftId: null,
  searchMode: false,
  selectedSearch: new Set(),
  openDay: null,
  seqStart: null,
};

function pad(n) { return String(n).padStart(2, "0"); }
function fmtDate(y, m, d) { return `${y}-${pad(m)}-${pad(d)}`; }
function esc(s) { return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function toMin(t) { if (!t) return null; const [h, m] = t.split(":").map(Number); return h * 60 + m; }
function contrastColor(hex) {
  const c = String(hex || "#888888").replace("#", "");
  if (c.length < 6) return "#1a1a1a";
  const r = parseInt(c.substring(0, 2), 16), g = parseInt(c.substring(2, 4), 16), b = parseInt(c.substring(4, 6), 16);
  return (0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.6 ? "#1a1a1a" : "#ffffff";
}

function shiftById(id) { return state.shifts.find((s) => s.id === id); }
function personById(id) { return state.people.find((p) => p.id === id); }
function primaryPerson() { return state.people.find((p) => p.is_primary) || state.people[0] || null; }

function intervalOf(a) {
  const s = shiftById(a.shift_id);
  if (!s) return null;
  const st = a.custom_start || s.start_time;
  const en = a.custom_end || s.end_time;
  if (!st || !en) return null;
  let sm = toMin(st), em = toMin(en);
  if (em <= sm) em += 1440;
  return [sm, em];
}
function durOf(a) { const iv = intervalOf(a); return iv ? iv[1] - iv[0] : 0; }
function overlap(iv1, iv2) { return Math.max(0, Math.min(iv1[1], iv2[1]) - Math.max(iv1[0], iv2[0])); }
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

async function fetchState() {
  const r = await fetch(`/api/state?year=${state.view.year}&month=${state.view.month}`);
  if (!r.ok) throw new Error("No se pudo cargar el estado");
  const d = await r.json();
  state.settings = d.settings;
  state.shifts = d.shifts;
  state.people = d.people;
  state.assignments = d.assignments;
  if (!state.activePersonId || !d.people.some((p) => p.id === state.activePersonId)) {
    const p = primaryPerson();
    state.activePersonId = p ? p.id : null;
  }
  if (!state.seqStart) state.seqStart = fmtDate(state.view.year, state.view.month, 1);
  applyTheme();
  render();
}

function applyTheme() {
  document.body.classList.toggle("light", state.settings.theme === "light");
}

function render() {
  renderMonthTitle();
  renderSidebar();
  renderCalendar();
  renderQuickbar();
  renderSearchBar();
  renderDayPanel();
}

function renderMonthTitle() {
  $("#monthTitle").textContent = `${MONTHS[state.view.month - 1]} ${state.view.year}`;
}

function personMonthCount(pid) {
  const start = fmtDate(state.view.year, state.view.month, 1);
  const end = state.view.month === 12
    ? fmtDate(state.view.year + 1, 1, 1)
    : fmtDate(state.view.year, state.view.month + 1, 1);
  return state.assignments.filter((a) => a.person_id === pid && a.date >= start && a.date < end).length;
}
function personMonthHours(pid) {
  const start = fmtDate(state.view.year, state.view.month, 1);
  const end = state.view.month === 12
    ? fmtDate(state.view.year + 1, 1, 1)
    : fmtDate(state.view.year, state.view.month + 1, 1);
  return state.assignments
    .filter((a) => a.person_id === pid && a.date >= start && a.date < end)
    .reduce((sum, a) => sum + durOf(a), 0);
}

function renderSidebar() {
  const peopleEl = $("#peopleList");
  peopleEl.innerHTML = "";
  for (const p of state.people) {
    const item = document.createElement("div");
    item.className = "person-item" + (p.id === state.activePersonId ? " active" : "");
    item.innerHTML = `
      <span class="dot" style="background:${esc(p.color)}"></span>
      <span class="name">${esc(p.name)}</span>
      ${p.is_primary ? '<span class="primary-tag">principal</span>' : ""}
      <span class="count">${personMonthCount(p.id)}</span>
      <span class="row-actions">
        <button title="Editar" onclick="editPerson(${p.id})">&#9998;</button>
        <button class="del" title="Borrar" onclick="deletePerson(${p.id})">&#10005;</button>
      </span>`;
    item.addEventListener("click", () => {
      state.activePersonId = p.id;
      state.paintShiftId = null;
      render();
    });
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
  const active = personById(state.activePersonId);
  const summary = $("#summaryBox");
  if (active) {
    const hours = personMonthHours(active.id);
    summary.innerHTML = `
      <div><strong>${esc(active.name)}</strong></div>
      <div>Asignaciones (mes): <strong>${personMonthCount(active.id)}</strong></div>
      <div>Horas (mes): <strong>${(hours / 60).toFixed(1)} h</strong></div>
      <div>Personas: <strong>${state.people.length}</strong></div>`;
  } else {
    summary.innerHTML = `<div class="empty-note">Sin personas</div>`;
  }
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
  if (!state.searchMode || state.selectedSearch.size === 0) return null;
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
        else if (overlap(ia, ib) > 0) best = Math.max(best, 2);
      }
    }
    cell = Math.min(cell, best);
  }
  return cell;
}

function renderCalendar() {
  const off = firstWeekdayOffset();
  const dim = daysInMonth();
  const rows = Math.ceil((off + dim) / 7);
  const map = byPersonDate();
  const today = fmtDate(new Date().getFullYear(), new Date().getMonth() + 1, new Date().getDate());
  const activeAssign = state.activePersonId ? (map.get(state.activePersonId) || new Map()) : new Map();
  const showWeeks = state.settings.show_week_of_month !== "0";
  const highlightWknd = state.settings.highlight_weekends !== "0";

  const rowTemplate = `28px repeat(${rows}, 92px)`;
  const weekCol = $("#weekCol");
  const grid = $("#grid");
  weekCol.style.gridTemplateRows = rowTemplate;
  grid.style.gridTemplateRows = rowTemplate;
  grid.style.gridTemplateColumns = "repeat(7, 1fr)";
  weekCol.innerHTML = "";
  grid.innerHTML = "";

  weekCol.innerHTML += `<div class="wk"></div>`;
  for (const name of dayNames()) {
    grid.innerHTML += `<div class="cell-head">${esc(name)}</div>`;
  }

  for (let r = 0; r < rows; r++) {
    const hours = weekHoursForActive(r, off);
    weekCol.innerHTML += `
      <div class="wk">
        ${showWeeks ? `<span>S${r + 1}</span>` : ""}
        <span class="hours">${(hours / 60).toFixed(1)}h</span>
      </div>`;
  }

  for (let i = 0; i < off; i++) grid.innerHTML += `<div class="cell blank"></div>`;

  for (let dayNum = 1; dayNum <= dim; dayNum++) {
    const date = fmtDate(state.view.year, state.view.month, dayNum);
    const cell = document.createElement("div");
    cell.className = "cell";
    if (highlightWknd && isWeekend(dayNum)) cell.classList.add("weekend");
    if (date === today) cell.classList.add("today");
    if (state.paintShiftId !== null) cell.classList.add("editing");
    const score = matchScore(date, map);
    if (score === 3) cell.classList.add("match-green");
    else if (score === 2) cell.classList.add("match-yellow");
    else if (score === 1) cell.classList.add("match-red");
    cell.dataset.date = date;

    let inner = `<div class="daynum">${dayNum}</div>`;
    for (const a of activeAssign.get(date) || []) {
      const s = shiftById(a.shift_id);
      if (!s) continue;
      const tooltip = `${s.name} (${hoursText(a)})${a.task ? " — " + a.task : ""}`;
      inner += `<div class="shift-block" style="background:${esc(s.color)};color:${contrastColor(s.color)}" title="${esc(tooltip)}">
        ${esc(s.abbr)}${a.task ? `<span class="task">· ${esc(a.task)}</span>` : ""}
      </div>`;
    }
    cell.innerHTML = inner;
    cell.addEventListener("click", () => {
      if (state.paintShiftId !== null) paint(date);
      else openDay(date);
    });
    grid.appendChild(cell);
  }
}

function renderQuickbar() {
  const sel = $("#qbPerson");
  sel.innerHTML = "";
  for (const p of state.people) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = p.name + (p.is_primary ? " (principal)" : "");
    if (p.id === state.activePersonId) opt.selected = true;
    sel.appendChild(opt);
  }
  const shiftsEl = $("#qbShifts");
  shiftsEl.innerHTML = "";
  for (const s of state.shifts) {
    const btn = document.createElement("button");
    btn.className = "qb-btn" + (state.paintShiftId === s.id ? " on" : "");
    btn.style.background = s.color;
    btn.style.color = contrastColor(s.color);
    btn.textContent = s.abbr;
    btn.title = `${s.name}${s.start_time ? ` (${s.start_time}–${s.end_time})` : ""}`;
    btn.addEventListener("click", () => {
      state.paintShiftId = state.paintShiftId === s.id ? null : s.id;
      render();
    });
    shiftsEl.appendChild(btn);
  }
  const clearBtn = $("#qbClear");
  clearBtn.classList.toggle("on", state.paintShiftId === "clear");
  $("#cancelPaint").classList.toggle("hidden", state.paintShiftId === null);
  $("#seqStart").value = state.seqStart;
}

async function paint(date) {
  const shiftId = state.paintShiftId === "clear" ? null : state.paintShiftId;
  try {
    await api("POST", "/api/assignments/set", { person_id: state.activePersonId, date, shift_id: shiftId });
  } catch (e) {
    alert(e.message);
  }
  await refresh();
}

async function refresh() {
  try { await fetchState(); } catch (e) { alert(e.message); }
}

function openDay(date) {
  state.openDay = date;
  render();
}

function dayPanelRows(date, map) {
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
    return x.person.name.localeCompare(y.person.name);
  });
  return rows;
}

function renderDayPanel() {
  const panel = $("#dayPanel");
  if (!state.openDay) { panel.classList.add("hidden"); return; }
  panel.classList.remove("hidden");
  const date = state.openDay;
  const map = byPersonDate();
  const rows = dayPanelRows(date, map);
  const [y, m, d] = date.split("-").map(Number);
  const off = firstWeekdayOffset();
  const wom = weekOfMonth(d, off);
  let html = `
    <div class="day-panel-head">
      <h3>${d} de ${MONTHS[m - 1].toLowerCase()} de ${y}</h3>
      <span class="sub">Semana ${wom} del mes</span>
      <button class="btn small" style="margin-left:auto" onclick="closeDay()">Cerrar</button>
    </div>`;
  if (!rows.length) html += `<div class="empty-note">Sin asignaciones este día.</div>`;
  for (const row of rows) {
    const s = row.shift;
    const hours = hoursText(row.assignment);
    html += `
      <div class="assignment-row">
        <span class="pdot" style="background:${esc(row.person.color)}"></span>
        <span class="pname">${esc(row.person.name)}${row.person.is_primary ? " ★" : ""}</span>
        <span class="chip-shift" style="background:${esc(s ? s.color : "#888")};color:${contrastColor(s ? s.color : "#888")}">
          ${esc(s ? s.abbr : "?")} · ${esc(s ? s.name : "?")}
        </span>
        <span class="hours-text">${esc(hours)}</span>
        <span class="task-text">${esc(row.assignment.task || "")}</span>
        <span class="row-btns">
          <button class="btn small" onclick="editAssignment(${row.assignment.id})">Editar</button>
          <button class="btn small danger" onclick="deleteAssignment(${row.assignment.id})">Borrar</button>
        </span>
      </div>`;
  }
  const peopleOptions = state.people.map((p) => `<option value="${p.id}">${esc(p.name)}</option>`).join("");
  const shiftOptions = state.shifts.map((s) => `<option value="${s.id}">${esc(s.name)}</option>`).join("");
  html += `
    <div class="add-row">
      <select id="addPerson">${peopleOptions}</select>
      <select id="addShift">${shiftOptions}</select>
      <input type="text" id="addTask" placeholder="Asignación (qué hace)">
      <button class="btn primary" onclick="addAssignment('${date}')">Añadir</button>
    </div>`;
  panel.innerHTML = html;
  const addPersonSel = $("#addPerson");
  if (state.activePersonId) addPersonSel.value = state.activePersonId;
}

function closeDay() { state.openDay = null; render(); }

async function addAssignment(date) {
  const personId = Number($("#addPerson").value);
  const shiftId = Number($("#addShift").value);
  const task = $("#addTask").value.trim();
  try {
    await api("POST", "/api/assignments", { person_id: personId, date, shift_id: shiftId, task });
  } catch (e) {
    alert(e.message);
  }
  await refresh();
}

function renderSearchBar() {
  const bar = $("#searchBar");
  bar.classList.toggle("hidden", !state.searchMode);
  $("#searchToggle").classList.toggle("on", state.searchMode);
  if (!state.searchMode) return;
  const primary = primaryPerson();
  const chips = $("#searchPeople");
  chips.innerHTML = "";
  for (const p of state.people) {
    if (p.is_primary) continue;
    const chip = document.createElement("div");
    chip.className = "chip" + (state.selectedSearch.has(p.id) ? " on" : "");
    chip.innerHTML = `<span class="dot" style="background:${esc(p.color)}"></span>${esc(p.name)}`;
    chip.addEventListener("click", () => {
      if (state.selectedSearch.has(p.id)) state.selectedSearch.delete(p.id);
      else state.selectedSearch.add(p.id);
      render();
    });
    chips.appendChild(chip);
  }
  if (!chips.children.length) chips.innerHTML = `<span class="empty-note">Añade más personas en la barra lateral.</span>`;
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
        <input type="text" value="${esc(person ? person.name : "")}" disabled>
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
    });
  } catch (e) {
    alert(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function deleteAssignment(id) {
  if (!confirm("¿Borrar esta asignación?")) return;
  try { await api("DELETE", `/api/assignments/${id}`); } catch (e) { alert(e.message); }
  await refresh();
}

function editPerson(id) {
  const p = personById(id);
  if (!p) return;
  openModal("Editar persona", `
    <div class="form">
      <label>Nombre
        <input type="text" id="fName" value="${esc(p.name)}">
      </label>
      <label>Color
        <div class="color-picker"><input type="color" id="fColor" value="${esc(p.color)}"><span>${esc(p.color)}</span></div>
      </label>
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
    });
  } catch (e) {
    alert(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function deletePerson(id) {
  const p = personById(id);
  if (!confirm(`¿Borrar a ${p ? p.name : ""} y todas sus asignaciones?`)) return;
  try { await api("DELETE", `/api/people/${id}`); } catch (e) { alert(e.message); }
  await refresh();
}

function addPersonModal() {
  openModal("Añadir persona", `
    <div class="form">
      <label>Nombre
        <input type="text" id="fName">
      </label>
      <label>Color
        <div class="color-picker"><input type="color" id="fColor" value="#4da3ff"></div>
      </label>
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
    });
  } catch (e) {
    alert(e.message);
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
    alert(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function deleteShift(id) {
  const s = shiftById(id);
  if (!confirm(`¿Borrar el turno ${s ? s.name : ""}? Se borrarán sus asignaciones.`)) return;
  try { await api("DELETE", `/api/shifts/${id}`); } catch (e) { alert(e.message); }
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
    alert(e.message);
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
      <label class="check"><input type="checkbox" id="fWeekend" ${s.highlight_weekends !== "0" ? "checked" : ""}> Resaltar fines de semana</label>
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
      highlight_weekends: $("#fWeekend").checked ? "1" : "0",
      weekly_hours_target: $("#fTarget").value,
    });
  } catch (e) {
    alert(e.message);
    return;
  }
  closeModal();
  await refresh();
}

async function applySequence() {
  const text = $("#seqText").value.trim();
  if (!text) return;
  const tokens = text.split(",").map((t) => t.trim());
  try {
    await api("POST", "/api/assignments/sequence", {
      person_id: state.activePersonId,
      start_date: $("#seqStart").value,
      tokens,
    });
  } catch (e) {
    alert(e.message);
    return;
  }
  $("#seqText").value = "";
  state.paintShiftId = null;
  await refresh();
}

function toggleSearch() {
  state.searchMode = !state.searchMode;
  render();
}

function exportImage() {
  const off = firstWeekdayOffset();
  const dim = daysInMonth();
  const rows = Math.ceil((off + dim) / 7);
  const cw = 130, ch = 84, hw = 30, margin = 20, weekw = 62, gap = 4;
  const dark = state.settings.theme !== "light";
  const bg = dark ? "#14161a" : "#f4f5f7";
  const bg2 = dark ? "#1d2026" : "#ffffff";
  const fg = dark ? "#e8eaed" : "#20242c";
  const muted = dark ? "#9aa0a8" : "#6a7078";
  const border = dark ? "#333842" : "#d5d9e0";

  const canvas = document.createElement("canvas");
  canvas.width = margin * 2 + weekw + gap + 7 * cw + 6 * gap;
  canvas.height = margin * 2 + 50 + hw + gap + rows * (ch + gap);
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = bg;
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.fillStyle = fg;
  ctx.font = "bold 20px Segoe UI, sans-serif";
  ctx.textAlign = "left";
  ctx.fillText(`${MONTHS[state.view.month - 1]} ${state.view.year}`, margin, margin + 24);

  const gridX = margin + weekw + gap;
  const headerY = margin + 50;
  ctx.font = "600 12px Segoe UI, sans-serif";
  ctx.textAlign = "center";
  dayNames().forEach((name, i) => {
    ctx.fillStyle = muted;
    ctx.fillText(name, gridX + i * (cw + gap) + cw / 2, headerY + hw / 2 + 4);
  });

  const map = byPersonDate();
  const activeAssign = state.activePersonId ? (map.get(state.activePersonId) || new Map()) : new Map();
  const today = fmtDate(new Date().getFullYear(), new Date().getMonth() + 1, new Date().getDate());
  const highlightWknd = state.settings.highlight_weekends !== "0";
  const showWeeks = state.settings.show_week_of_month !== "0";

  const cellY = headerY + hw + gap;
  for (let r = 0; r < rows; r++) {
    const y = cellY + r * (ch + gap);
    const hours = weekHoursForActive(r, off);
    ctx.fillStyle = muted;
    ctx.font = "11px Segoe UI, sans-serif";
    ctx.textAlign = "center";
    const wkLabel = showWeeks ? `S${r + 1}\n${(hours / 60).toFixed(1)}h` : `${(hours / 60).toFixed(1)}h`;
    wkLabel.split("\n").forEach((line, li) => ctx.fillText(line, margin + weekw / 2, y + ch / 2 - 6 + li * 14));
    for (let col = 0; col < 7; col++) {
      const dayNum = r * 7 - off + col + 1;
      const x = gridX + col * (cw + gap);
      if (dayNum < 1 || dayNum > dim) continue;
      const date = fmtDate(state.view.year, state.view.month, dayNum);
      ctx.fillStyle = bg2;
      if (highlightWknd && isWeekend(dayNum)) ctx.fillStyle = dark ? "#2a2417" : "#fdf6e0";
      const score = matchScore(date, map);
      if (score === 3) ctx.fillStyle = dark ? "#16351f" : "#e3f7e9";
      else if (score === 2) ctx.fillStyle = dark ? "#3a3412" : "#fdf3cf";
      else if (score === 1) ctx.fillStyle = dark ? "#3a1a1a" : "#fde6e6";
      ctx.fillRect(x, y, cw, ch);
      if (score === 3) { ctx.strokeStyle = "#2ecc71"; ctx.lineWidth = 2; ctx.strokeRect(x, y, cw, ch); }
      if (score === 2) { ctx.strokeStyle = "#f1c40f"; ctx.lineWidth = 2; ctx.strokeRect(x, y, cw, ch); }
      if (score === 1) { ctx.strokeStyle = "#e74c3c"; ctx.lineWidth = 2; ctx.strokeRect(x, y, cw, ch); }
      ctx.fillStyle = fg;
      ctx.font = "600 12px Segoe UI, sans-serif";
      ctx.textAlign = "left";
      if (date === today) {
        ctx.strokeStyle = "#4da3ff";
        ctx.lineWidth = 1.5;
        ctx.strokeRect(x + 0.75, y + 0.75, cw - 1.5, ch - 1.5);
        ctx.fillStyle = "#4da3ff";
      }
      ctx.fillText(String(dayNum), x + 6, y + 16);
      ctx.fillStyle = fg;
      let by = y + 30;
      for (const a of activeAssign.get(date) || []) {
        const s = shiftById(a.shift_id);
        if (!s) continue;
        const label = a.task ? `${s.abbr} · ${a.task}` : s.abbr;
        ctx.font = "700 11px Segoe UI, sans-serif";
        const w = ctx.measureText(label).width + 12;
        ctx.fillStyle = s.color;
        ctx.fillRect(x + 6, by - 12, Math.min(w, cw - 12), 16);
        ctx.fillStyle = contrastColor(s.color);
        ctx.save();
        ctx.beginPath();
        ctx.rect(x + 6, by - 12, Math.min(w, cw - 12), 16);
        ctx.clip();
        ctx.fillText(label, x + 12, by);
        ctx.restore();
        by += 20;
      }
    }
  }
  const link = document.createElement("a");
  link.href = canvas.toDataURL("image/png");
  link.download = `shifter_${state.view.year}-${pad(state.view.month)}.png`;
  link.click();
}

async function importFile(file, kind) {
  if (!file) return;
  const fd = new FormData();
  fd.append("file", file);
  let r;
  try {
    r = await fetch(`/api/import/${kind}`, { method: "POST", body: fd });
    const data = await r.json();
    if (!r.ok) throw new Error(data.error || "Error al importar");
    alert(`Importado correctamente (${kind}).`);
  } catch (e) {
    alert(e.message);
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

function bindEvents() {
  $("#prevMonth").addEventListener("click", () => {
    state.view.month--;
    if (state.view.month < 1) { state.view.month = 12; state.view.year--; }
    state.seqStart = fmtDate(state.view.year, state.view.month, 1);
    refresh();
  });
  $("#nextMonth").addEventListener("click", () => {
    state.view.month++;
    if (state.view.month > 12) { state.view.month = 1; state.view.year++; }
    state.seqStart = fmtDate(state.view.year, state.view.month, 1);
    refresh();
  });
  $("#todayBtn").addEventListener("click", () => {
    const now = new Date();
    state.view.year = now.getFullYear();
    state.view.month = now.getMonth() + 1;
    state.seqStart = fmtDate(state.view.year, state.view.month, 1);
    refresh();
  });
  $("#searchToggle").addEventListener("click", toggleSearch);
  $("#settingsBtn").addEventListener("click", openSettings);
  $("#addPersonBtn").addEventListener("click", addPersonModal);
  $("#addShiftBtn").addEventListener("click", addShiftModal);
  $("#qbPerson").addEventListener("change", (e) => {
    state.activePersonId = Number(e.target.value);
    state.paintShiftId = null;
    render();
  });
  $("#qbClear").addEventListener("click", () => {
    state.paintShiftId = state.paintShiftId === "clear" ? null : "clear";
    render();
  });
  $("#cancelPaint").addEventListener("click", () => {
    state.paintShiftId = null;
    render();
  });
  $("#seqApply").addEventListener("click", applySequence);
  $("#seqText").addEventListener("keydown", (e) => { if (e.key === "Enter") applySequence(); });
  $("#seqStart").addEventListener("change", (e) => { state.seqStart = e.target.value; });

  $("#ioBtn").addEventListener("click", (e) => {
    e.stopPropagation();
    $("#ioMenu").classList.toggle("hidden");
  });
  document.addEventListener("click", () => $("#ioMenu").classList.add("hidden"));
  $("#ioMenu").addEventListener("click", (e) => e.stopPropagation());

  document.querySelectorAll("[data-export]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const kind = btn.dataset.export;
      if (kind === "sqlite") window.location.href = "/api/export/sqlite";
      else if (kind === "csv") window.location.href = "/api/export/csv";
      else window.location.href = "/api/export/json";
      $("#ioMenu").classList.add("hidden");
    });
  });
  $("#exportImage").addEventListener("click", () => {
    $("#ioMenu").classList.add("hidden");
    exportImage();
  });
  $("#importJson").addEventListener("change", (e) => { importFile(e.target.files[0], "json"); e.target.value = ""; });
  $("#importCsv").addEventListener("change", (e) => { importFile(e.target.files[0], "csv"); e.target.value = ""; });
  $("#importSqlite").addEventListener("change", (e) => { importFile(e.target.files[0], "sqlite"); e.target.value = ""; });

  $("#modalClose").addEventListener("click", closeModal);
  $("#modalBack").addEventListener("click", (e) => { if (e.target === $("#modalBack")) closeModal(); });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("#modalBack").classList.contains("hidden")) closeModal();
      else if (state.paintShiftId !== null) { state.paintShiftId = null; render(); }
    }
  });
}

window.editPerson = editPerson;
window.deletePerson = deletePerson;
window.savePerson = savePerson;
window.createPerson = createPerson;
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
window.closeDay = closeDay;

bindEvents();
fetchState().catch((e) => alert(e.message));
