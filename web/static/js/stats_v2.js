/* Estadísticas nuevas (experimental). Opciones → Avanzado → «Nuevas estadísticas».
   Usa los datos que ya carga app.js (state.stats.assignments = todo el historial). */
(function () {
  const WORK = new Set(["mañana", "tarde", "noche"]);
  const SKIP = new Set(["notrabajado", "permiso", "incapacidad", "promocion"]);
  // Días que no cuentan para la equidad: vacación, no trabajado, permiso e incapacidad.
  // Nadie elige estar de vacaciones ese mes, sin contrato, con un imprevisto o enfermo: se compara
  // a cada quien solo por los días en que estuvo disponible.
  const AWAY = new Set(["vacacion", "notrabajado", "permiso", "incapacidad", "promocion"]);
  const WD = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"];
  let period = "mes"; // mes | trimestre | año
  let fairMetric = "hours";

  const num = (v) => (Number.isInteger(v) ? String(v) : v.toFixed(1).replace(/\.0$/, ""));
  const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  const parse = (s) => { const [y, m, d] = s.split("-").map(Number); return new Date(y, m - 1, d); };
  const addDays = (d, n) => new Date(d.getFullYear(), d.getMonth(), d.getDate() + n);

  function range() {
    const y = state.view.year, m = state.view.month;
    if (period === "año") return [new Date(y, 0, 1), new Date(y + 1, 0, 1), `Año ${y}`];
    if (period === "trimestre") {
      const q = Math.floor((m - 1) / 3);
      return [new Date(y, q * 3, 1), new Date(y, q * 3 + 3, 1), `Trimestre ${q + 1} de ${y}`];
    }
    return [new Date(y, m - 1, 1), new Date(y, m, 1), `${MONTHS[m - 1]} ${y}`];
  }

  function compute(start, end) {
    const s = iso(start), e = iso(end);
    const src = (state.stats && state.stats.assignments) || state.assignments;
    const rows = src.filter((a) => a.date >= s && a.date < e);
    const by = new Map(); // pid -> date -> [a]
    for (const a of rows) {
      if (!by.has(a.person_id)) by.set(a.person_id, new Map());
      const m = by.get(a.person_id);
      if (!m.has(a.date)) m.set(a.date, []);
      m.get(a.date).push(a);
    }
    const g = (a) => (shiftById(a.shift_id) || {}).shift_group || "";
    const works = (l) => !l.some((a) => SKIP.has(g(a))) && l.some((a) => { const sh = shiftById(a.shift_id); return sh && !sh.is_off && WORK.has(sh.shift_group); });
    const per = new Map();
    for (const p of state.people) {
      const days = by.get(p.id) || new Map();
      const o = { worked: 0, minutes: 0, nights: 0, weekend: 0, run: 0, away: 0, avail: 0, wd: [0, 0, 0, 0, 0, 0, 0], tasks: {} };
      for (const [d, l] of days) {
        if (!works(l)) continue;
        o.worked++;
        o.minutes += l.reduce((t, a) => t + (WORK.has(g(a)) ? durOf(a) : 0), 0);
        if (l.some((a) => g(a) === "noche")) o.nights++;
        const wd = (parse(d).getDay() + 6) % 7;
        o.wd[wd]++;
        if (wd >= 5) o.weekend++;
        // un día con dos asignaciones («CD/PR») suma en cada una, no crea una fila propia;
        // solo las de un turno de trabajo (en el asueto «task» dice si es nacional o institucional)
        for (const a of l) {
          if (!isTaskable(a)) continue;
          for (const t of new Set(taskParts(a.task))) o.tasks[t] = (o.tasks[t] || 0) + 1;
        }
      }
      let run = 0, total = 0;
      for (let d = new Date(start); d < end; d = addDays(d, 1)) {
        const l = days.get(iso(d));
        total++;
        if (l && l.some((a) => AWAY.has(g(a)))) o.away++;
        run = l && works(l) ? run + 1 : 0;
        o.run = Math.max(o.run, run);
      }
      o.avail = Math.max(0, total - o.away);
      o.swaps = (state.swaps || []).filter((sw) => (sw.person_a === p.id || sw.person_b === p.id) && sw.status !== "rechazado" &&
        String(sw.created_at || "").slice(0, 10) >= s && String(sw.created_at || "").slice(0, 10) < e).length;
      o.saldo = (state.balance || []).filter((b) => b.person_id === p.id && b.date >= s && b.date < e).reduce((t, b) => t + b.minutes, 0);
      per.set(p.id, o);
    }
    const active = state.people.filter((p) => per.get(p.id).worked > 0);
    // cobertura por día
    const cov = [];
    for (let d = new Date(start); d < end; d = addDays(d, 1)) {
      const key = iso(d), c = {};
      for (const p of state.people) {
        const l = (by.get(p.id) || new Map()).get(key);
        if (!l || l.some((a) => SKIP.has(g(a)))) continue;
        const w = l.map((a) => shiftById(a.shift_id)).find((sh) => sh && !sh.is_off && WORK.has(sh.shift_group));
        if (w) c[w.shift_group] = (c[w.shift_group] || 0) + 1;
      }
      cov.push([new Date(d), c]);
    }
    return { per, active, cov, by };
  }

  function dayCell(by, pid, key) {
    const l = (by.get(pid) || new Map()).get(key) || [];
    const shs = l.map((a) => shiftById(a.shift_id)).filter(Boolean);
    return shs.find((s) => WORK.has(s.shift_group) && !s.is_off) || shs.find((s) => s.shift_group !== "asueto") || shs[0] || null;
  }

  function fairness(vals) {
    if (vals.length < 2) return 100;
    const mean = vals.reduce((a, b) => a + b, 0) / vals.length;
    if (!mean) return 100;
    const sd = Math.sqrt(vals.reduce((t, v) => t + (v - mean) ** 2, 0) / vals.length);
    return Math.max(0, Math.min(100, Math.round(100 * (1 - sd / mean))));
  }

  function bars(rows) { // [label, mine, avg]
    const max = Math.max(1, ...rows.map((r) => Math.max(r[1], r[2])));
    return `<div class="v2-card">${rows.map(([l, v, a]) => `
      <div class="v2-bar-row"><span class="v2-bar-lbl">${esc(l)}</span>
        <span class="v2-bar"><i style="width:${(v / max) * 100}%"></i><b style="left:${(a / max) * 100}%"></b></span>
        <span class="v2-bar-val">${Math.round(v)}</span></div>`).join("")}
      <div class="muted v2-note">Barra: tú · línea: media del equipo</div></div>`;
  }

  window.renderStatsV2 = function () {
    const el = $("#statsContent");
    const p = personById(state.activePersonId) || state.people[0];
    const [start, end, label] = range();
    if (!p) { el.innerHTML = `<div class="empty-note">Sin personas</div>`; return; }
    const { per, active, cov, by } = compute(start, end);
    const me = per.get(p.id);
    const n = Math.max(1, active.length);
    const avg = (k) => active.reduce((t, q) => t + per.get(q.id)[k], 0) / n;
    const rank = (k) => { const xs = active.map((q) => per.get(q.id)[k]).sort((a, b) => b - a); const i = xs.indexOf(me[k]); return i < 0 ? 0 : i + 1; };
    const kpis = [
      ["Horas", "minutes", (v) => fmtHours(v)], ["Días trabajados", "worked", num],
      ["Noches", "nights", num], ["Fines de semana", "weekend", num],
      ["Racha máxima", "run", (v) => `${num(v)} d`], ["Cambios", "swaps", num],
    ];
    const kpiHtml = kpis.map(([l, k, f]) => {
      const a = avg(k), v = me[k], diff = a ? Math.round(((v - a) / a) * 100) : 0;
      const max = Math.max(0, ...active.map((q) => per.get(q.id)[k]));
      const cls = diff > 10 ? "up" : diff < -10 ? "down" : "";
      return `<div class="v2-kpi"><span class="lbl">${l}</span><span class="val">${f(v)}</span>
        <span class="cmp ${cls}">media ${f(a)} · ${diff === 0 ? "igual" : (diff > 0 ? "+" : "") + diff + "%"}</span>
        ${rank(k) ? `<span class="muted">puesto ${rank(k)} de ${active.length}</span>` : ""}
        <span class="v2-meter"><i style="width:${max ? (v / max) * 100 : 0}%"></i></span></div>`;
    }).join("");

    // mapa de días
    let heat = "";
    if (period === "año") {
      heat = `<div class="v2-year">${Array.from({ length: 12 }, (_, mo) => {
        const dim = new Date(start.getFullYear(), mo + 1, 0).getDate();
        return `<div class="v2-year-row"><span>${MONTHS[mo].slice(0, 3)}</span>${Array.from({ length: 31 }, (_, i) => {
          if (i >= dim) return `<i class="none"></i>`;
          const s = dayCell(by, p.id, iso(new Date(start.getFullYear(), mo, i + 1)));
          return `<i style="${s ? `background:${s.color}` : ""}" title="${i + 1}/${mo + 1}${s ? " " + esc(s.abbr) : ""}"></i>`;
        }).join("")}</div>`;
      }).join("")}</div>`;
    } else {
      const firstMon = state.settings.first_day !== "sunday";
      let cur = new Date(start);
      while (cur.getDay() !== (firstMon ? 1 : 0)) cur = addDays(cur, -1);
      const today = iso(new Date());
      let cells = "";
      for (; cur < end; cur = addDays(cur, 1)) {
        const inside = cur >= start;
        const key = iso(cur), s = inside ? dayCell(by, p.id, key) : null;
        cells += inside
          ? `<span class="v2-day${key === today ? " today" : ""}" style="${s ? `background:${s.color};color:${contrastColor(s.color)}` : ""}" title="${cur.getDate()}/${cur.getMonth() + 1}">${s ? esc(s.abbr) : cur.getDate()}</span>`
          : `<span class="v2-day none"></span>`;
      }
      heat = `<div class="v2-heat">${cells}</div>`;
    }

    const teamWd = [0, 1, 2, 3, 4, 5, 6].map((i) => active.reduce((t, q) => t + per.get(q.id).wd[i], 0) / n);
    const allTasks = {};
    for (const q of active) for (const [t, c] of Object.entries(per.get(q.id).tasks)) allTasks[t] = (allTasks[t] || 0) + c;
    // salen todas las asignaciones: las que se usan poco quedan abajo, pero salen
    const taskRows = Object.keys(allTasks).map((t) => [t, me.tasks[t] || 0, allTasks[t] / n])
      .sort((a, b) => b[1] + b[2] - a[1] - a[2]);

    const fm = { hours: ["Horas", "minutes"], nights: ["Noches", "nights"], weekend: ["Findes", "weekend"] };
    const fk = fm[fairMetric][1];
    // el reparto se mide por día disponible: las vacaciones, los permisos, los días no trabajados
    // y las incapacidades no cuentan (nadie los elige), así que no hacen parecer desigual al equipo
    const rateOf = (q) => { const o = per.get(q.id); return o.avail ? o[fk] / o.avail : 0; };
    const frates = active.map(rateOf);
    const score = fairness(frates);
    const fmax = Math.max(1e-9, ...frates), favg = frates.reduce((a, b) => a + b, 0) / Math.max(1, frates.length);
    const anyAway = active.some((q) => per.get(q.id).away > 0);
    const fairRows = active.map((q) => [q, rateOf(q)]).sort((a, b) => b[1] - a[1]).map(([q, r]) => {
      const o = per.get(q.id);
      const v = o[fk];
      return `
      <div class="v2-fair-row${q.id === p.id ? " me" : ""}" data-pid="${q.id}" title="${o.away ? `${o.away} día${o.away === 1 ? "" : "s"} fuera (vacación, permiso, no trabajado o incapacidad): no cuentan` : "Sin días fuera en el periodo"}">
        <span class="dot" style="background:${q.color}"></span><span class="name">${esc(displayName(q))}${o.away ? ` <span class="muted">· ${o.away} d fuera</span>` : ""}</span>
        <span class="v2-bar"><i style="width:${(r / fmax) * 100}%"></i></span>
        <span class="v2-bar-val${favg && r > favg * 1.15 ? " hi" : ""}">${fk === "minutes" ? fmtHours(v) : v}</span></div>`;
    }).join("");
    const scoreCls = score >= 85 ? "ok" : score >= 65 ? "mid" : "bad";

    const groups = [["mañana", "M"], ["tarde", "T"], ["noche", "N"]].filter(([gk]) => cov.some(([, c]) => c[gk]));
    const covRows = groups.map(([gk, ab]) => {
      const xs = cov.map(([, c]) => c[gk] || 0);
      const mn = Math.min(...xs);
      return `<tr><td>${ab} · ${gk[0].toUpperCase() + gk.slice(1)}</td><td class="${mn === 0 ? "bad" : ""}">${mn}</td><td>${(xs.reduce((a, b) => a + b, 0) / xs.length).toFixed(1)}</td><td>${Math.max(...xs)}</td></tr>`;
    }).join("");
    const thin = cov.slice().sort((a, b) => groups.reduce((t, [gk]) => t + (a[1][gk] || 0), 0) - groups.reduce((t, [gk]) => t + (b[1][gk] || 0), 0)).slice(0, 5)
      .map(([d, c]) => `<li>${WD[(d.getDay() + 6) % 7]} ${d.getDate()}/${d.getMonth() + 1}: ${groups.map(([gk, ab]) => `${ab} ${c[gk] || 0}`).join(" · ")}</li>`).join("");

    const today = new Date();
    const mine = new Map();
    for (const a of (state.stats && state.stats.assignments) || state.assignments) {
      if (a.person_id !== p.id) continue;
      if (!mine.has(a.date)) mine.set(a.date, []);
      mine.get(a.date).push(a);
    }
    const mineBy = new Map([[p.id, mine]]);
    const next = Array.from({ length: 14 }, (_, i) => {
      const d = addDays(today, i), s = dayCell(mineBy, p.id, iso(d));
      return `<div class="v2-next"><span class="muted">${WD[(d.getDay() + 6) % 7][0]}</span><span class="v2-day" style="${s ? `background:${s.color};color:${contrastColor(s.color)}` : ""}">${s ? esc(s.abbr) : ""}</span><span class="muted">${d.getDate()}</span></div>`;
    }).join("");

    el.innerHTML = `
      <div class="stats-head-row">
        <h3 class="stats-title">${esc(labelOf(p))} · ${label} <span class="v2-beta">BETA</span></h3>
        <div class="seg">${["mes", "trimestre", "año"].map((k) => `<button class="seg-btn ${period === k ? "on" : ""}" data-v2p="${k}">${k[0].toUpperCase() + k.slice(1)}</button>`).join("")}</div>
      </div>
      <div class="v2-kpis">${kpiHtml}</div>
      ${me.saldo ? `<p class="muted">Saldo de horas anotado en el periodo: ${me.saldo > 0 ? "+" : "−"}${Math.abs(me.saldo / 60).toFixed(1).replace(/\.0$/, "")} h</p>` : ""}
      <div class="v2-grid">
        <section><h4 class="stats-sub">Mapa de días</h4>${heat}</section>
        <section><h4 class="stats-sub">Próximos 14 días</h4><div class="v2-nexts">${next}</div>
          <h4 class="stats-sub">Por día de la semana</h4>${bars(WD.map((w, i) => [w, me.wd[i], teamWd[i]]))}</section>
        ${taskRows.length ? `<section><h4 class="stats-sub">Asignaciones (tú vs media)</h4>${bars(taskRows)}</section>` : ""}
        <section><h4 class="stats-sub">Equidad del equipo</h4>
          <div class="seg small">${Object.entries(fm).map(([k, [l]]) => `<button class="seg-btn ${fairMetric === k ? "on" : ""}" data-v2f="${k}">${l}</button>`).join("")}</div>
          <div class="v2-card"><div class="v2-score ${scoreCls}">Reparto <b>${score}/100</b> · ${score >= 85 ? "equilibrado" : score >= 65 ? "algo desigual" : "muy desigual"} entre ${active.length} personas</div>${fairRows}
          <div class="muted v2-note">Se compara por día disponible: las vacaciones, los permisos, los días no trabajados y las incapacidades no cuentan.${anyAway ? "" : " Nadie tuvo días fuera en el periodo."}</div></div></section>
        <section><h4 class="stats-sub">Cobertura por turno</h4>
          <div class="v2-card">${groups.length ? `<table class="stats-table v2-cov"><thead><tr><th></th><th>Mín</th><th>Media</th><th>Máx</th></tr></thead><tbody>${covRows}</tbody></table>
          <h5>Días con menos gente</h5><ul class="v2-thin">${thin}</ul>` : `<span class="muted">Sin turnos en el periodo.</span>`}</div></section>
      </div>`;
    el.querySelectorAll("[data-v2p]").forEach((b) => b.addEventListener("click", () => { period = b.dataset.v2p; renderStatsV2(); }));
    el.querySelectorAll("[data-v2f]").forEach((b) => b.addEventListener("click", () => { fairMetric = b.dataset.v2f; renderStatsV2(); }));
    el.querySelectorAll(".v2-fair-row").forEach((r) => r.addEventListener("click", () => { state.activePersonId = Number(r.dataset.pid); render(); }));
  };
})();
