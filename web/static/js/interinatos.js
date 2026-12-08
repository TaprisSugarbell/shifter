// Interinatos (beta): los contratos temporales de cada quien, con su fecha de inicio y de fin.
// Se activa en Opciones → Avanzado. No toca el calendario ni las cuentas de Finanzas: solo guarda
// los periodos, avisa de los días que faltan por pintar y los manda a la app de finanzas (cashew).
// La app Android hace lo mismo en Interinatos.kt y InterinatosScreen.kt.
(function () {
  const MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
  // Lo que puede cubrir un interinato (lo que deja libre a la persona a la que se sustituye).
  const AUSENCIAS = ["vacacion", "permiso", "incapacidad", "notrabajado"];
  const TIPOS = [["interinato", "Interinato"], ["contrato", "Contrato"], ["nombramiento", "Nombramiento"]];
  const MOTIVOS = [["", "Sin decir"], ["maternidad", "Maternidad"], ["permiso", "Permiso"], ["vacacion", "Vacación"],
    ["incapacidad", "Incapacidad"], ["plaza", "Plaza vacante"], ["contrato", "Contrato propio"]];

  let pick = null; // persona que se está viendo; null = la activa

  window.interinatosEnabled = () => state.settings.interinatos_beta === "1";

  // --- datos ---

  /** { "3": [ {start, end, kind, covers_id, covers_name, reason, note} ] } tal cual se guarda. */
  function all() {
    try {
      const v = JSON.parse(state.settings.interinatos || "{}");
      return v && typeof v === "object" && !Array.isArray(v) ? v : {};
    } catch (e) {
      return {};
    }
  }

  function listOf(pid) {
    const l = all()[String(pid)];
    return (Array.isArray(l) ? l : []).filter((i) => i && i.start).sort((a, b) => String(a.start).localeCompare(String(b.start)));
  }

  async function save(map, msg) {
    try {
      await api("POST", "/api/settings", { interinatos: JSON.stringify(map) });
      await refresh();
      if (msg) showMessage(msg);
    } catch (e) { showMessage(e.message); }
  }

  function saveList(pid, list, msg) {
    const map = all();
    const clean = list.filter((i) => i && i.start && i.end).sort((a, b) => String(a.start).localeCompare(String(b.start)));
    if (clean.length) map[String(pid)] = clean; else delete map[String(pid)];
    return save(map, msg);
  }

  // --- fechas ---

  const dayAfter = (iso) => {
    const d = new Date(`${iso}T00:00:00`);
    d.setDate(d.getDate() + 1);
    return d.toISOString().slice(0, 10);
  };

  function days(start, end) {
    const out = [];
    for (let d = start; d <= end; d = dayAfter(d)) out.push(d);
    return out;
  }

  function fmtDate(iso) {
    const [y, m, d] = String(iso).split("-").map(Number);
    if (!y) return String(iso || "");
    return `${d} de ${MESES[(m || 1) - 1]} de ${y}`;
  }

  /** «4 meses», «21 días»: lo que dura el interinato, para leerlo de un vistazo. */
  function duration(start, end) {
    const n = days(start, end).length;
    if (n < 45) return `${n} día${n === 1 ? "" : "s"}`;
    const meses = Math.round(n / 30.44);
    return `${meses} mes${meses === 1 ? "" : "es"} (${n} días)`;
  }

  // --- asignaciones de una persona (todo el historial si ya se cargó) ---

  function assignmentsOf(pid) {
    const all = state.stats ? state.stats.assignments : state.assignments;
    return all.filter((a) => a.person_id === pid);
  }

  /** Fecha → grupos de turno que tiene esa persona ese día. */
  function groupsBy(pid) {
    const g = new Map(state.shifts.map((s) => [s.id, s.shift_group || ""]));
    const out = new Map();
    for (const a of assignmentsOf(pid)) {
      if (!out.has(a.date)) out.set(a.date, new Set());
      out.get(a.date).add(g.get(a.shift_id) || "");
    }
    return out;
  }

  /**
   * Días que cuentan como de contrato: tienen turno, libre, descanso, vacación, permiso o
   * incapacidad. Un día «No trabajado» dice justo lo contrario, y un día que solo es asueto no dice
   * nada: el asueto se le pone a todo el equipo, esté o no contratada la persona.
   */
  function paintedDates(pid) {
    const out = [];
    for (const [d, gs] of groupsBy(pid)) {
      if ([...gs].some((g) => g !== "notrabajado" && g !== "asueto")) out.push(d);
    }
    return out.sort();
  }

  /** Días en los que esa persona solo tiene asueto: ni dicen que hay contrato ni lo cortan. */
  function neutralDates(pid) {
    const out = new Set();
    for (const [d, gs] of groupsBy(pid)) {
      if (gs.size && [...gs].every((g) => g === "asueto")) out.add(d);
    }
    return out;
  }

  /**
   * Rachas de días de contrato seguidos: cada una es un interinato que proponer. Un hueco sin
   * pintar o un «No trabajado» la corta; un permiso o una incapacidad no, y un día que solo es
   * asueto tampoco: ese lo tiene todo el equipo, así que la racha sigue por encima de él.
   */
  function runs(pid) {
    const neutral = neutralDates(pid);
    const out = [];
    let cur = null;
    for (const d of paintedDates(pid)) {
      let sigue = false;
      if (cur) {
        sigue = true;
        for (let x = dayAfter(cur.end); x < d; x = dayAfter(x)) if (!neutral.has(x)) { sigue = false; break; }
      }
      if (sigue) cur.end = d;
      else { cur = { start: d, end: d }; out.push(cur); }
    }
    return out;
  }

  /** Personas ausentes dentro del periodo (a quienes se podría estar cubriendo). */
  function coverCandidates(pid, start, end) {
    const groups = new Map(state.shifts.map((s) => [s.id, s.shift_group || ""]));
    const list = (state.stats ? state.stats.assignments : state.assignments)
      .filter((a) => a.person_id !== pid && a.date >= start && a.date <= end && AUSENCIAS.includes(groups.get(a.shift_id)));
    const by = new Map();
    for (const a of list) {
      const k = a.person_id;
      const g = groups.get(a.shift_id);
      const cur = by.get(k) || { id: k, days: 0, kinds: new Set() };
      cur.days++;
      cur.kinds.add(g);
      by.set(k, cur);
    }
    return [...by.values()].sort((a, b) => b.days - a.days);
  }

  /** Lo que no cuadra: días sin pintar dentro del interinato y periodos que se pisan. */
  function issues(pid, list) {
    const groups = groupsBy(pid);
    const painted = new Set(paintedDates(pid));
    const out = [];
    list.forEach((i, k) => {
      const dentro = days(i.start, i.end).filter((d) => !painted.has(d));
      // un día solo con asueto no es un hueco: ese día no se trabaja y lo tiene todo el equipo
      const falta = dentro.filter((d) => !groups.has(d));
      const nt = dentro.filter((d) => groups.get(d)?.has("notrabajado"));
      if (falta.length) out.push({ k, kind: "falta", days: falta });
      if (nt.length) out.push({ k, kind: "notrabajado", days: nt });
      const prev = list[k - 1];
      if (prev && i.start <= prev.end) out.push({ k, kind: "pisa", with: k - 1 });
    });
    const dentro = (d) => list.some((i) => d >= i.start && d <= i.end);
    const fuera = [...painted].filter((d) => !dentro(d));
    if (list.length && fuera.length) out.push({ kind: "fuera", days: fuera });
    return out;
  }

  /** Dónde está hoy: con contrato y cuánto le queda, o sin él. */
  function estadoHoy(list) {
    if (!list.length) return "Todavía ningún interinato: añádelo abajo o usa una de las sugerencias.";
    const hoy = new Date().toISOString().slice(0, 10);
    const vigente = list.find((i) => i.start <= hoy && i.end >= hoy);
    if (vigente) {
      const quedan = days(hoy, vigente.end).length - 1;
      return `Con contrato hasta el ${fmtDate(vigente.end)} · ${quedan > 0 ? `quedan ${quedan} días` : "termina hoy"}.`;
    }
    const siguiente = list.find((i) => i.start > hoy);
    if (siguiente) return `Sin contrato hoy: el siguiente empieza el ${fmtDate(siguiente.start)}.`;
    return `Sin contrato hoy: el último terminó el ${fmtDate(list[list.length - 1].end)}.`;
  }

  /** «1/01 → 28/02, 11/03 → 31/03…»: muchos días sueltos se leen mejor por rachas. */
  function rangeList(ds, bridge = new Set()) {
    if (ds.length <= 3) return dayList(ds);
    const rangos = [];
    for (const d of [...ds].sort()) {
      const last = rangos[rangos.length - 1];
      let sigue = false;
      if (last) {
        sigue = true;
        for (let x = dayAfter(last[1]); x < d; x = dayAfter(x)) if (!bridge.has(x)) { sigue = false; break; }
      }
      if (sigue) last[1] = d; else rangos.push([d, d]);
    }
    const corto = (d) => `${Number(d.slice(8))}/${d.slice(5, 7)}`;
    const txt = rangos.slice(0, 4).map(([a, b]) => (a === b ? corto(a) : `${corto(a)} → ${corto(b)}`)).join(", ");
    return rangos.length > 4 ? `${txt}… (${ds.length} días en ${rangos.length} rachas)` : `${txt} (${ds.length} días)`;
  }

  /** «3 al 7 de enero» (o los primeros, si son muchos). */
  function dayList(ds) {
    const show = ds.slice(0, 8).map((d) => d.slice(8) + "/" + d.slice(5, 7)).join(", ");
    return ds.length > 8 ? `${show}… (${ds.length} días)` : show;
  }

  // --- pantalla ---

  function personId() {
    return pick ?? state.activePersonId;
  }

  function coversText(i) {
    const p = i.covers_id ? personById(i.covers_id) : null;
    const quien = p ? (p.nick || p.name) : (i.covers_name || "");
    const motivo = (MOTIVOS.find(([k]) => k === (i.reason || ""))?.[1] || "").toLowerCase();
    if (!quien && !motivo) return "";
    if (!quien) return motivo;
    return motivo ? `${motivo} de ${quien}` : `cubre a ${quien}`;
  }

  function row(pid, i, k) {
    const tipo = TIPOS.find(([t]) => t === (i.kind || "interinato"))?.[1] || "Interinato";
    const cubre = coversText(i);
    return `<tr>
      <td><b>${esc(tipo)}</b>${cubre ? `<div class="muted">${esc(cubre)}</div>` : ""}${i.note ? `<div class="muted">${esc(i.note)}</div>` : ""}</td>
      <td>${esc(fmtDate(i.start))}</td>
      <td>${esc(fmtDate(i.end))}</td>
      <td>${esc(duration(i.start, i.end))}</td>
      <td style="white-space:nowrap">
        <button class="btn icon" title="Editar" onclick="interEdit(${pid}, ${k})">✎</button>
        <button class="btn icon" title="Quitar" onclick="interDel(${pid}, ${k})">×</button>
      </td>
    </tr>`;
  }

  window.renderInterinatos = function () {
    const pid = personId();
    const p = personById(pid);
    const box = $("#viewInterinatos");
    if (!p) { box.innerHTML = `<div class="v2-card">Elige una persona.</div>`; return; }
    const list = listOf(pid);
    const faltan = issues(pid, list);
    const libres = runs(pid).filter((r) => !list.some((i) => i.start === r.start && i.end === r.end));
    const opciones = state.people.map((q) => `<option value="${q.id}" ${q.id === pid ? "selected" : ""}>${esc(q.nick || q.name)}</option>`).join("");
    box.innerHTML = `
      <div class="v2-card">
        <div class="row fin-row">
          <label>Persona <select onchange="interPerson(this.value)">${opciones}</select></label>
          <span class="chip">BETA</span>
        </div>
        <h4 class="stats-sub">Interinatos de ${esc(p.nick || p.name)}</h4>
        <p class="fin-note">${estadoHoy(list)}</p>
        <table class="fin-table">
          <thead><tr><th>Qué</th><th>Desde</th><th>Hasta</th><th>Dura</th><th></th></tr></thead>
          <tbody>${list.map((i, k) => row(pid, i, k)).join("") || `<tr><td colspan="5" class="muted">Todavía ninguno.</td></tr>`}</tbody>
        </table>
        <div class="btn-row"><button class="btn primary" onclick="interEdit(${pid}, -1)">Añadir interinato</button></div>
        <p class="fin-note">Esto no cambia el calendario ni las cuentas de Finanzas: solo guarda de cuándo a cuándo estuviste contratada o contratado, y se lo pasa a tu app de finanzas.</p>
      </div>
      ${libres.length ? `
      <div class="v2-card">
        <h4 class="stats-sub">Sugerencias (días pintados seguidos)</h4>
        <table class="fin-table"><tbody>
          ${libres.map((r) => `<tr><td>${esc(fmtDate(r.start))} → ${esc(fmtDate(r.end))}</td><td>${esc(duration(r.start, r.end))}</td>
            <td style="white-space:nowrap"><button class="btn" onclick="interUse('${r.start}','${r.end}')">Usar</button></td></tr>`).join("")}
        </tbody></table>
        <p class="fin-note">Cada racha de días seguidos con turno (o libre, vacación, permiso o incapacidad) es un interinato posible. Los días «No trabajado» la cortan, y los que solo son asueto no cuentan: ese se le pone a todo el equipo.</p>
      </div>` : ""}
      ${faltan.length ? `
      <div class="v2-card">
        <h4 class="stats-sub">Lo que no cuadra</h4>
        <ul class="inter-list">
          ${faltan.map((f) => {
            if (f.kind === "falta") return `<li>Del ${esc(fmtDate(list[f.k].start))} al ${esc(fmtDate(list[f.k].end))} faltan días por pintar: ${esc(dayList(f.days))}.</li>`;
            if (f.kind === "notrabajado") return `<li>Del ${esc(fmtDate(list[f.k].start))} al ${esc(fmtDate(list[f.k].end))} hay días como «No trabajado»: ${esc(dayList(f.days))}.</li>`;
            if (f.kind === "pisa") return `<li>El interinato que empieza el ${esc(fmtDate(list[f.k].start))} se pisa con el anterior.</li>`;
            return `<li>Hay días con turno fuera de todo interinato: ${esc(rangeList(f.days, neutralDates(pid)))}.</li>`;
          }).join("")}
        </ul>
      </div>` : ""}`;
  };

  window.interPerson = function (v) {
    pick = Number(v);
    window.renderInterinatos();
  };

  window.interUse = function (start, end) {
    openDialog(personId(), -1, { start, end, kind: "interinato" });
  };

  window.interDel = function (pid, k) {
    const list = listOf(pid);
    list.splice(k, 1);
    saveList(pid, list, "Interinato quitado");
  };

  window.interEdit = function (pid, k) {
    openDialog(pid, k, k >= 0 ? listOf(pid)[k] : null);
  };

  function openDialog(pid, k, base) {
    const painted = paintedDates(pid);
    const i = base || { start: painted[0] || new Date().toISOString().slice(0, 10), end: "", kind: "interinato" };
    const cand = coverCandidates(pid, i.start, i.end || i.start);
    const quienes = state.people.filter((q) => q.id !== pid)
      .map((q) => `<option value="${q.id}" ${q.id === i.covers_id ? "selected" : ""}>${esc(q.nick || q.name)}${cand.some((c) => c.id === q.id) ? " · ausente en esas fechas" : ""}</option>`).join("");
    openModal(k >= 0 ? "Editar interinato" : "Nuevo interinato", `
      <div class="form">
        <div class="row">
          <label>Desde <input type="date" id="intStart" value="${esc(i.start || "")}"></label>
          <label>Hasta <input type="date" id="intEnd" value="${esc(i.end || "")}"></label>
        </div>
        <div class="row">
          <label>Qué es
            <select id="intKind">${TIPOS.map(([t, l]) => `<option value="${t}" ${t === (i.kind || "interinato") ? "selected" : ""}>${l}</option>`).join("")}</select>
          </label>
          <label>Motivo
            <select id="intReason">${MOTIVOS.map(([t, l]) => `<option value="${t}" ${t === (i.reason || "") ? "selected" : ""}>${l}</option>`).join("")}</select>
          </label>
        </div>
        <div class="row">
          <label>Cubre a <select id="intCovers"><option value="">Nadie o todavía no está</option>${quienes}</select></label>
          <label>Si no está en la lista <input type="text" id="intCoversName" maxlength="40" placeholder="Nombre" value="${esc(i.covers_name || "")}"></label>
        </div>
        <label>Nota <input type="text" id="intNote" maxlength="120" value="${esc(i.note || "")}"></label>
      </div>
      <div class="btn-row">
        <button class="btn" onclick="closeModal()">Cancelar</button>
        <button class="btn primary" onclick="interSave(${pid}, ${k})">Guardar</button>
      </div>`);
  }

  window.interSave = function (pid, k) {
    const start = $("#intStart").value;
    const end = $("#intEnd").value;
    if (!start || !end) return showMessage("Pon la fecha de inicio y la de fin.");
    if (end < start) return showMessage("La fecha de fin va después de la de inicio.");
    const covers = $("#intCovers").value;
    const i = {
      start, end,
      kind: $("#intKind").value,
      reason: $("#intReason").value,
      covers_id: covers ? Number(covers) : undefined,
      covers_name: $("#intCoversName").value.trim() || undefined,
      note: $("#intNote").value.trim() || undefined,
    };
    const list = listOf(pid);
    if (k >= 0) list[k] = i; else list.push(i);
    closeModal();
    saveList(pid, list, "Interinato guardado");
  };
})();
