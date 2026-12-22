// Interinatos (beta): los contratos temporales de cada quien, con su fecha de inicio y de fin.
// Se activa en Opciones → Avanzado. No toca el calendario ni las cuentas de Finanzas: solo guarda
// los periodos, avisa de los días que faltan por pintar y los manda a la app de finanzas (cashew).
// La app Android hace lo mismo en Interinatos.kt y InterinatosScreen.kt.
(function () {
  const MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
  // Lo que puede cubrir un interinato (lo que deja libre a la persona a la que se sustituye).
  const AUSENCIAS = ["vacacion", "permiso", "incapacidad", "notrabajado", "promocion"];
  // Un interinato cubre a alguien y tiene principio y fin; un contrato dice que ya es recurso
  // interno, así que empieza un día y no termina (se guarda sin fecha de fin).
  const TIPOS = [["interinato", "Interinato"], ["contrato", "Contrato"]];
  const MOTIVOS = [["", "Sin decir"], ["maternidad", "Maternidad"], ["permiso", "Permiso"], ["vacacion", "Vacación"],
    ["incapacidad", "Incapacidad"], ["promocion", "Promoción"], ["plaza", "Plaza vacante"], ["contrato", "Planilla"]];

  // El nombramiento era lo mismo que el interinato, y un contrato no termina: si lo guardado tiene
  // fecha de fin es un interinato, aunque diga otra cosa.
  const kindOf = (i) => (i.kind === "contrato" && !i.end ? "contrato" : "interinato");
  /** ¿Ese día cae dentro? Un contrato no tiene fin: desde su día cubre todo lo que viene. */
  const covers = (i, d) => d >= i.start && (!i.end || d <= i.end);
  /** Hasta dónde se mira un periodo abierto: hasta hoy, que lo de mañana aún no ha pasado. */
  const endOr = (i, hoy) => i.end || (i.start > hoy ? i.start : hoy);

  let pick = null; // persona que se está viendo; null = la activa
  let tab = 0; // 0 los suyos, 1 sugerencias, 2 equipo
  let year = new Date().getFullYear(); // null = todos los años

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
    return (Array.isArray(l) ? l : []).filter((i) => i && i.start && (i.end || kindOf(i) === "contrato")).sort((a, b) => String(a.start).localeCompare(String(b.start)));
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
    const clean = list.filter((i) => i && i.start && (i.end || kindOf(i) === "contrato")).sort((a, b) => String(a.start).localeCompare(String(b.start)));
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
    if (!end) return "indefinido";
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
      if ([...gs].some((g) => g !== "notrabajado" && g !== "promocion" && g !== "asueto")) out.push(d);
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

  /**
   * Quién es interino: el que tiene días «No trabajado». Esos días dicen que estuvo fuera de
   * contrato, así que no es de planilla, y a un interino no se le cubre la plaza.
   */
  function interinos() {
    const g = new Map(state.shifts.map((s) => [s.id, s.shift_group || ""]));
    const out = new Set();
    for (const a of (state.stats ? state.stats.assignments : state.assignments)) {
      if (g.get(a.shift_id) === "notrabajado") out.add(a.person_id);
    }
    return out;
  }

  /** Personas ausentes dentro del periodo (a quienes se podría estar cubriendo; interinos no). */
  function coverCandidates(pid, start, end) {
    const groups = new Map(state.shifts.map((s) => [s.id, s.shift_group || ""]));
    const fuera = interinos();
    const list = (state.stats ? state.stats.assignments : state.assignments)
      .filter((a) => a.person_id !== pid && !fuera.has(a.person_id) && a.date >= start && a.date <= end && AUSENCIAS.includes(groups.get(a.shift_id)));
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

  /**
   * Rachas de días de contrato que todavía no están en ningún interinato guardado: lo que ya
   * registraste no se vuelve a proponer.
   */
  function freeRuns(pid, list) {
    const neutral = neutralDates(pid);
    const out = [];
    let cur = null;
    for (const d of paintedDates(pid)) {
      if (list.some((i) => covers(i, d))) { cur = null; continue; }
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

  /**
   * ¿Esa persona tiene vacaciones pintadas en esas fechas? Un interino no tiene vacaciones, así que
   * si las tiene se asume que es de planilla y esa racha no se propone como interinato.
   */
  function hasVacation(pid, start, end) {
    const g = new Map(state.shifts.map((s) => [s.id, s.shift_group || ""]));
    return assignmentsOf(pid).some((a) => a.date >= start && a.date <= end && g.get(a.shift_id) === "vacacion");
  }

  /**
   * Lo que se adivina de una racha: a quién cubre y por qué. Una racha de 21 días sobre la vacación
   * de alguien es justo eso, una vacación cubierta.
   */
  function guess(pid, start, end) {
    const total = days(start, end).length;
    const mejor = coverCandidates(pid, start, end).find((c) => c.days * 2 >= total);
    const motivo = !mejor ? ""
      : mejor.kinds.has("promocion") ? "promocion"
        : mejor.kinds.has("vacacion") ? "vacacion"
        : mejor.kinds.has("incapacidad") ? "incapacidad"
          : mejor.kinds.has("permiso") ? "permiso" : "plaza";
    return { start, end, kind: "interinato", reason: motivo, covers_id: mejor ? mejor.id : undefined };
  }

  // --- por año ---

  /** Los años que tocan los interinatos y el calendario: para ver la pestaña año por año. */
  function years() {
    const out = new Set();
    for (const a of (state.stats ? state.stats.assignments : state.assignments)) out.add(Number(a.date.slice(0, 4)));
    for (const l of Object.values(all())) {
      for (const i of (Array.isArray(l) ? l : [])) {
        if (i && i.start) out.add(Number(String(i.start).slice(0, 4)));
        if (i && i.end) out.add(Number(String(i.end).slice(0, 4)));
      }
    }
    return [...out].filter(Boolean).sort((a, b) => b - a);
  }

  /** Hasta dónde se cuenta: hoy, o el último día ya registrado si hay interinatos más adelante. */
  function horizonte(hoy) {
    let tope = hoy;
    for (const p of state.people) for (const i of listOf(p.id)) if (i.end && i.end > tope) tope = i.end;
    return tope;
  }

  const yearStart = (y) => (y ? `${y}-01-01` : "");
  const yearEnd = (y) => (y ? `${y}-12-31` : "9999-12-31");

  /** Días de ese periodo que caen dentro de la ventana (uno abierto se mira hasta hoy). */
  function daysIn(i, desde, hasta, hoy) {
    const a = i.start > desde ? i.start : desde;
    const fin = endOr(i, hoy);
    const b = fin < hasta ? fin : hasta;
    return b < a ? 0 : days(a, b).length;
  }

  /** Los números de una persona en esa ventana: lo registrado frente a lo que está pintado. */
  function summary(pid, desde, hasta, hoy) {
    const list = listOf(pid);
    // se cuenta hasta donde llega lo registrado, sin pasar del año que se mira
    const fin = horizonte(hoy);
    const tope = hasta < fin ? hasta : fin;
    const dentro = list.filter((i) => i.start <= hasta && endOr(i, hoy) >= desde);
    const pintados = paintedDates(pid).filter((d) => d >= desde && d <= hasta);
    const porMotivo = new Map();
    for (const i of dentro) {
      const r = i.reason || "";
      const n = daysIn(i, desde, tope, hoy);
      if (n) porMotivo.set(r, (porMotivo.get(r) || 0) + n);
    }
    return {
      dias: dentro.reduce((n, i) => n + daysIn(i, desde, tope, hoy), 0),
      periodos: dentro.length,
      pintados: pintados.length,
      sinRegistrar: pintados.filter((d) => !list.some((i) => covers(i, d))).length,
      motivos: [...porMotivo.entries()].sort((a, b) => b[1] - a[1]),
    };
  }

  /** Un aviso recortado al año que se está viendo (si no queda nada dentro, se calla). */
  function recortar(f, desde, hasta) {
    if (!f.days) return f;
    const ds = f.days.filter((d) => d >= desde && d <= hasta);
    return ds.length ? { ...f, days: ds } : null;
  }

  /**
   * Para repartir una plaza: quién lleva más días de interinato hasta esa fecha. Quien ya es recurso
   * interno (tiene contrato) va por encima de todos, por su fecha de entrada: tiene prioridad para la
   * plaza aunque haya hecho menos días de interinato.
   */
  function ranking(hasta, desde = "") {
    const filas = [];
    for (const p of state.people) {
      const l = listOf(p.id);
      if (!l.length) continue;
      const dias = l.filter((i) => kindOf(i) === "interinato")
        .reduce((n, i) => n + daysIn(i, desde, hasta, hasta), 0);
      const interno = l.some((i) => kindOf(i) === "contrato" && i.start <= hasta);
      const entrada = (l.filter((i) => kindOf(i) === "contrato").map((i) => i.start).sort()[0]) || l[0].start;
      filas.push({ id: p.id, days: dias, internal: interno, since: entrada });
    }
    return filas.sort((a, b) =>
      (b.internal - a.internal) ||
      (a.internal ? a.since.localeCompare(b.since) : 0) ||
      (b.days - a.days) || a.since.localeCompare(b.since));
  }

  /** Lo que no cuadra: días sin pintar dentro del interinato y periodos que se pisan. */
  function issues(pid, list) {
    const hoy = new Date().toISOString().slice(0, 10);
    const groups = groupsBy(pid);
    const painted = new Set(paintedDates(pid));
    const out = [];
    list.forEach((i, k) => {
      const dentro = days(i.start, endOr(i, hoy)).filter((d) => !painted.has(d));
      // un día solo con asueto no es un hueco: ese día no se trabaja y lo tiene todo el equipo
      const falta = dentro.filter((d) => !groups.has(d));
      const nt = dentro.filter((d) => groups.get(d)?.has("notrabajado"));
      if (falta.length) out.push({ k, kind: "falta", days: falta });
      if (nt.length) out.push({ k, kind: "notrabajado", days: nt });
      const prev = list[k - 1];
      if (prev && i.start <= endOr(prev, hoy)) out.push({ k, kind: "pisa", with: k - 1 });
    });
    const dentro = (d) => list.some((i) => covers(i, d));
    const fuera = [...painted].filter((d) => !dentro(d));
    if (list.length && fuera.length) out.push({ kind: "fuera", days: fuera });
    return out;
  }

  /** Dónde está hoy: con contrato y cuánto le queda, o sin él. */
  function estadoHoy(list) {
    if (!list.length) return "Todavía ningún interinato: añádelo abajo o usa una de las sugerencias.";
    const hoy = new Date().toISOString().slice(0, 10);
    const vigente = list.find((i) => covers(i, hoy));
    if (vigente && !vigente.end) return `Recurso interno desde el ${fmtDate(vigente.start)}, sin fecha de fin.`;
    if (vigente) {
      const quedan = days(hoy, vigente.end).length - 1;
      return `Con contrato hasta el ${fmtDate(vigente.end)} · ${quedan > 0 ? `quedan ${quedan} días` : "termina hoy"}.`;
    }
    const siguiente = list.find((i) => i.start > hoy);
    if (siguiente) return `Sin contrato hoy: el siguiente empieza el ${fmtDate(siguiente.start)}.`;
    return `Sin contrato hoy: el último terminó el ${fmtDate(list.map((i) => i.end).sort().pop())}.`;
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
    const tipo = TIPOS.find(([t]) => t === kindOf(i))?.[1] || "Interinato";
    const cubre = coversText(i);
    return `<tr>
      <td><b>${esc(tipo)}</b>${cubre ? `<div class="muted">${esc(cubre)}</div>` : ""}${i.note ? `<div class="muted">${esc(i.note)}</div>` : ""}</td>
      <td>${esc(fmtDate(i.start))}</td>
      <td>${i.end ? esc(fmtDate(i.end)) : "<i>indefinido</i>"}</td>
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
    const hoy = new Date().toISOString().slice(0, 10);
    const anios = years();
    const anio = anios.includes(year) ? year : null;
    const desde = yearStart(anio);
    const hasta = yearEnd(anio);
    const enRango = (a, b) => a <= hasta && (b || "9999-12-31") >= desde;

    const list = listOf(pid);
    const visibles = list.map((i, k) => ({ i, k })).filter(({ i }) => enRango(i.start, endOr(i, hoy)));
    // lo ya guardado no se vuelve a proponer, y a quien tiene vacaciones no se le propone nada:
    // un interino no tiene vacaciones, así que se asume que es de planilla
    const todas = freeRuns(pid, list).filter((r) => enRango(r.start, r.end));
    const conVacacion = todas.filter((r) => hasVacation(pid, r.start, r.end));
    const libres = todas.filter((r) => !conVacacion.includes(r));
    const fin = horizonte(hoy);
    const tabla = ranking(fin < hasta ? fin : hasta, desde);
    const puesto = tabla.findIndex((f) => f.id === pid);
    const res = summary(pid, desde, hasta, hoy);
    const faltan = issues(pid, list).map((f) => recortar(f, desde, hasta)).filter(Boolean);
    const opciones = state.people.map((q) => `<option value="${q.id}" ${q.id === pid ? "selected" : ""}>${esc(q.nick || q.name)}</option>`).join("");
    const nombre = (id) => { const q = personById(id); return esc(q ? (q.nick || q.name) : "?"); };
    const pestanas = [["Los suyos", visibles.length], ["Sugerencias", libres.length], ["Equipo", tabla.length]];

    const cabecera = `
      <div class="v2-card">
        <div class="row fin-row">
          <label>Persona <select onchange="interPerson(this.value)">${opciones}</select></label>
          ${puesto >= 0 ? `<span class="chip">${puesto + 1}.º · ${tabla[puesto].internal ? "interno" : `${tabla[puesto].days} días`}</span>` : ""}
          <span class="chip">BETA</span>
        </div>
        <div class="btn-row" style="margin-top:8px">
          ${pestanas.map(([t, n], k) => `<button class="btn ${tab === k ? "primary" : ""}" onclick="interTab(${k})">${t}${n ? ` (${n})` : ""}</button>`).join("")}
        </div>
        <div class="row" style="gap:6px;flex-wrap:wrap;margin-top:6px">
          <span class="chip ${anio === null ? "on" : ""}" onclick="interYear('')">Todo</span>
          ${anios.map((y) => `<span class="chip ${anio === y ? "on" : ""}" onclick="interYear(${y})">${y}</span>`).join("")}
        </div>
      </div>`;

    const suyos = `
      <div class="v2-card">
        <h4 class="stats-sub">Interinatos de ${esc(p.nick || p.name)}</h4>
        <p class="fin-note">${estadoHoy(list)}</p>
        <div class="btn-row"><button class="btn primary" onclick="interEdit(${pid}, -1)">Añadir interinato</button></div>
        ${res.periodos || res.pintados ? `
        <div class="row" style="gap:8px;flex-wrap:wrap;margin-top:10px">
          <div class="stat-chip-card"><div class="val">${res.dias}</div><div class="lbl">días</div></div>
          <div class="stat-chip-card"><div class="val">${res.periodos}</div><div class="lbl">${res.periodos === 1 ? "periodo" : "periodos"}</div></div>
          <div class="stat-chip-card"><div class="val">${res.pintados}</div><div class="lbl">pintados</div></div>
          <div class="stat-chip-card"><div class="val">${res.sinRegistrar}</div><div class="lbl">sin registrar</div></div>
        </div>
        ${res.motivos.length ? `<p class="fin-note">${res.motivos.map(([r, n]) => `${esc((MOTIVOS.find(([k]) => k === r)?.[1] || "Sin decir").toLowerCase())} ${n}`).join(" · ")}</p>` : ""}
        <p class="fin-note">«Pintados» son los días de contrato que hay en el calendario; «sin registrar», los que no caen en ningún interinato.</p>` : ""}
        <table class="fin-table">
          <thead><tr><th>Qué</th><th>Desde</th><th>Hasta</th><th>Dura</th><th></th></tr></thead>
          <tbody>${visibles.map(({ i, k }) => row(pid, i, k)).join("") || `<tr><td colspan="5" class="muted">${list.length ? `Ninguno en ${anio}. Toca «Todo» para verlos todos.` : "Todavía ninguno."}</td></tr>`}</tbody>
        </table>
        <p class="fin-note">Esto no cambia el calendario ni las cuentas de Finanzas: solo guarda de cuándo a cuándo estuviste contratada o contratado, y se lo pasa a tu app de finanzas.</p>
      </div>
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

    const sugerencias = `
      <div class="v2-card">
        <h4 class="stats-sub">Sugerencias (días pintados seguidos)</h4>
        ${libres.length ? `
        <table class="fin-table"><tbody>
          ${libres.map((r) => `<tr><td>${esc(fmtDate(r.start))} → ${esc(fmtDate(r.end))}</td><td>${esc(duration(r.start, r.end))}</td>
            <td style="white-space:nowrap"><button class="btn" onclick="interUse('${r.start}','${r.end}')">Usar</button></td></tr>`).join("")}
        </tbody></table>
        <p class="fin-note">Cada racha de días seguidos con turno (o libre, vacación, permiso o incapacidad) es un interinato posible. Los días «No trabajado» la cortan, y los que solo son asueto no cuentan: ese se le pone a todo el equipo.</p>`
        : `<p class="fin-note">Nada que proponer: todos los días pintados de ${anio || "siempre"} ya están registrados.</p>`}
        ${conVacacion.length ? `<p class="fin-note">No se propone ${conVacacion.map((r) => `${esc(fmtDate(r.start))} → ${esc(fmtDate(r.end))}`).join(", ")}: ahí hay vacaciones, y un interino no tiene, así que se asume que es de planilla.</p>` : ""}
        <div class="btn-row"><button class="btn" onclick="interEdit(${pid}, -1)">Añadir a mano</button></div>
      </div>`;

    const equipo = `
      <div class="v2-card">
        <h4 class="stats-sub">Quién lleva más días</h4>
        ${tabla.length ? `
        <div class="row" style="gap:8px;flex-wrap:wrap">
          <div class="stat-chip-card"><div class="val">${tabla.length}</div><div class="lbl">personas</div></div>
          <div class="stat-chip-card"><div class="val">${tabla.filter((f) => f.internal).length}</div><div class="lbl">internos</div></div>
          <div class="stat-chip-card"><div class="val">${tabla.reduce((n, f) => n + f.days, 0)}</div><div class="lbl">días</div></div>
        </div>
        <table class="fin-table">
          <thead><tr><th></th><th>Quién</th><th>Desde</th><th>Días</th></tr></thead>
          <tbody>${tabla.map((f, k) => `<tr${f.id === pid ? ' class="fin-row"' : ""} style="cursor:pointer" onclick="interPerson(${f.id}, 0)">
              <td class="muted">${k + 1}.</td>
              <td><b>${nombre(f.id)}</b>${f.internal ? ' <span class="chip">interno</span>' : ""}</td>
              <td>${esc(fmtDate(f.since))}</td>
              <td>${f.days || "—"}</td>
            </tr>`).join("")}</tbody>
        </table>
        <p class="fin-note">Días de interinato ${anio ? `en ${anio}` : "hasta hoy"}. Quien ya es recurso interno va primero, por su fecha de entrada: tiene prioridad para la plaza aunque lleve menos días.</p>`
        : `<p class="fin-note">Todavía nadie tiene interinatos ${anio ? `en ${anio}` : "registrados"}.</p>`}
      </div>`;

    box.innerHTML = cabecera + (tab === 1 ? sugerencias : tab === 2 ? equipo : suyos);
  };

  window.interTab = function (k) {
    tab = k;
    window.renderInterinatos();
  };

  window.interYear = function (v) {
    year = v === "" ? null : Number(v);
    window.renderInterinatos();
  };

  window.interPerson = function (v, ir) {
    pick = Number(v);
    if (ir !== undefined) tab = ir; // al tocar una fila del ranking se abren sus interinatos
    window.renderInterinatos();
  };

  window.interUse = function (start, end) {
    openDialog(personId(), -1, guess(personId(), start, end));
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
          <label>Hasta <input type="date" id="intEnd" value="${esc(i.end || "")}" ${kindOf(i) === "contrato" ? "disabled" : ""}>
            <span class="muted" id="intEndNota">${kindOf(i) === "contrato" ? "Un contrato no termina" : ""}</span></label>
        </div>
        <div class="row">
          <label>Qué es
            <select id="intKind" onchange="interKind(this.value)">${TIPOS.map(([t, l]) => `<option value="${t}" ${t === kindOf(i) ? "selected" : ""}>${l}</option>`).join("")}</select>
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

  /** Un contrato no lleva fecha de fin: desde ese día la persona ya es recurso interno. */
  window.interKind = function (v) {
    const abierto = v === "contrato";
    $("#intEnd").disabled = abierto;
    if (abierto) $("#intEnd").value = "";
    $("#intEndNota").textContent = abierto ? "Un contrato no termina" : "";
  };

  window.interSave = function (pid, k) {
    const start = $("#intStart").value;
    const end = $("#intEnd").value;
    const kind = $("#intKind").value;
    if (!start) return showMessage("Pon la fecha de inicio.");
    if (kind !== "contrato" && !end) return showMessage("Pon la fecha de fin.");
    if (end && end < start) return showMessage("La fecha de fin va después de la de inicio.");
    const covers = $("#intCovers").value;
    const i = {
      start,
      end: kind === "contrato" ? undefined : end,
      kind,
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
