// Finanzas: salario aproximado del día de pago (se activa en Opciones → Avanzado).
// El cálculo lo hace el servidor (finance.py); la app Android lo repite sin conexión (Finance.kt).
(function () {
  const MONTHS_L = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
  const RATES = [
    ["base", "Sueldo base general", 527.72, 0.01],
    ["alim", "Alimentación por día", 1.25, 0.01],
    ["transp", "Transporte por día", 2.0, 0.01],
    ["noche", "Nocturnidad: horas por noche", 4.75, 0.01],
    ["tarde", "Nocturnidad: horas por tarde", 1, 0.01],
    ["asueto", "Asueto: veces la hora", 2, 0.01],
    ["afp", "AFP %", 7.25, 0.01],
    ["isss", "ISSS %", 3, 0.01],
    ["isss_tope", "ISSS: tope del salario (0 = sin tope)", 1000, 1],
    ["fondo", "Fondo de protección %", 1.2, 0.01],
    ["retraso", "Meses de retraso de nocturnidad y asueto", 3, 1],
    ["prima", "Prima de junio %", 70, 1],
    ["q25", "Quincena 25 de enero %", 50, 1],
    ["q25_tope", "Quincena 25: salario máximo (0 = sin tope)", 1500, 1],
    ["bono31", "Bono del 31 de diciembre %", 50, 1],
  ];
  const money = (n) => `$${Number(n).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
  const ymOf = (y, m) => `${y}-${String(m).padStart(2, "0")}`;
  let view = null; // { personId, y, m, mode: "mes" | "anio" } de lo que se ve en la sección

  window.financeEnabled = () => state.settings.finance_enabled === "1";

  function cfg() {
    try {
      const c = JSON.parse(state.settings.finance || "{}");
      return c && typeof c === "object" && !Array.isArray(c) ? c : {};
    } catch (e) { return {}; }
  }

  async function saveCfg(c, msg) {
    try {
      await api("POST", "/api/settings", { finance: JSON.stringify(c) });
      await refresh(); // sin aviso: el desglose se recalcula a la vista
    } catch (e) { showMessage(e.message); }
  }

  async function fetchSalary(personId, ym) {
    return api("GET", `/api/finance/salary?person_id=${personId}${ym ? `&pay=${ym}` : ""}`);
  }

  async function fetchYear(personId, y) {
    return api("GET", `/api/finance/year?person_id=${personId}&year=${y}`);
  }

  function payLabel(r) {
    if (!r.pay_date) return r.label;
    const [y, m, d] = r.pay_date.split("-").map(Number);
    return `${WEEK_SHORT[new Date(y, m - 1, d).getDay()]} ${d} de ${MONTHS_L[m - 1]} ${y}`;
  }

  // Resumen: el neto aproximado y una línea con los totales (sin desglosar)
  function summaryHtml(r) {
    return `
      <div class="fin-head">
        <div class="fin-net-lbl">Te pagan aprox. el ${esc(payLabel(r))}</div>
        <div class="fin-net">${money(r.net)}</div>
        <div class="fin-sub">Cobras ${money(r.ingresos)} · descuentos ${money(r.descuentos)} · base ${money(r.base)}</div>
      </div>`;
  }

  // Desglose completo: lo que se cobra y lo que se descuenta, línea por línea (solo en Finanzas)
  function breakdownHtml(r) {
    const rows = r.lines.map((l) => `
      <tr class="${l.kind === "descuento" ? "fin-minus" : ""}${l.amount === 0 ? " fin-zero" : ""}">
        <td><div>${esc(l.label)}</div><div class="fin-detail">${esc(l.detail)}</div></td>
        <td class="fin-amt">${l.kind === "descuento" ? "−" : ""}${money(Math.abs(l.amount))}</td>
      </tr>`).join("");
    return `${summaryHtml(r)}
      <table class="fin-table"><tbody>${rows}
        <tr class="fin-total"><td>Neto estimado</td><td class="fin-amt">${money(r.net)}</td></tr>
      </tbody></table>
      ${r.notes.map((n) => `<p class="fin-note">${esc(n)}</p>`).join("")}`;
  }

  // Vista anual: cada concepto sumado en los doce pagos del año, y el neto de cada mes
  function yearHtml(r) {
    const rows = r.lines.map((l) => `
      <tr class="${l.kind === "descuento" ? "fin-minus" : ""}${l.amount === 0 ? " fin-zero" : ""}">
        <td><div>${esc(l.label)}</div><div class="fin-detail">${esc(l.detail)}</div></td>
        <td class="fin-amt">${l.kind === "descuento" ? "−" : ""}${money(Math.abs(l.amount))}</td>
      </tr>`).join("");
    const months = r.months.map((m) => `
      <tr class="fin-mrow" onclick="financeMonth(${m.month})" title="Ver el desglose de ${esc(m.label)}">
        <td><div>${esc(m.label)}</div><div class="fin-detail">cobras ${money(m.ingresos)} · descuentos ${money(m.descuentos)}</div></td>
        <td class="fin-amt">${money(m.net)}</td>
      </tr>`).join("");
    return `
      <div class="fin-head">
        <div class="fin-net-lbl">Los doce pagos de ${esc(String(r.year))}</div>
        <div class="fin-net">${money(r.net)}</div>
        <div class="fin-sub">Cobras ${money(r.ingresos)} · descuentos ${money(r.descuentos)}</div>
      </div>
      <table class="fin-table"><tbody>${rows}
        <tr class="fin-total"><td>Neto estimado del año</td><td class="fin-amt">${money(r.net)}</td></tr>
      </tbody></table>
      <h4 class="fin-h4">Mes por mes</h4>
      <table class="fin-table"><tbody>${months}</tbody></table>
      ${r.notes.map((n) => `<p class="fin-note">${esc(n)}</p>`).join("")}`;
  }

  // Ventana del botón «Pago»: solo el resumen; el desglose se ve en la pestaña Finanzas
  window.loadPaySalary = async function (el, ym) {
    if (!el) return;
    el.innerHTML = `<p class="muted">Calculando el salario…</p>`;
    try {
      const r = await fetchSalary(state.activePersonId, ym);
      const p = personById(state.activePersonId);
      el.innerHTML = `${summaryHtml(r)}
        <p class="fin-note">${esc(p ? p.name : "")} · estimado con el calendario.
          <a href="#" onclick="openFinanceFromPay(event, '${ymOf(r.year, r.month)}')">Ver el desglose en Finanzas</a></p>`;
      if (window.positionPayPop) positionPayPop();
    } catch (e) {
      el.innerHTML = `<p class="muted">${esc(e.message)}</p>`;
    }
  };

  window.openFinanceFromPay = function (ev, ym) {
    ev.preventDefault();
    closePayPop();
    view = { personId: state.activePersonId, y: Number(ym.slice(0, 4)), m: Number(ym.slice(5)), mode: "mes" };
    setSection("finance");
  };

  // Vista mensual: un pago antes o después
  window.financeShift = function (n) {
    const t = view.y * 12 + (view.m - 1) + n;
    view = { ...view, y: Math.floor(t / 12), m: (t % 12) + 1 };
    window.renderFinance();
  };

  // Vista anual: un año antes o después
  window.financeYear = function (n) {
    view = { ...view, y: view.y + n };
    window.renderFinance();
  };

  // Separador Mes / Año
  window.financeMode = function (mode) {
    if (view.mode === mode) return;
    view = { ...view, mode };
    window.renderFinance();
  };

  // Desde la vista anual: ver el desglose de ese mes
  window.financeMonth = function (m) {
    view = { ...view, m, mode: "mes" };
    window.renderFinance();
  };

  window.financeNext = function () {
    view = { personId: state.activePersonId, y: null, m: null, mode: "mes" };
    window.renderFinance();
  };

  function personBlock(pid) {
    const c = cfg();
    const pc = (c.people || {})[String(pid)] || {};
    const raises = Array.isArray(pc.raises) ? [...pc.raises].sort((a, b) => String(a.from).localeCompare(String(b.from))) : [];
    const general = Number(c.base ?? 527.72);
    // el bono del 31 de diciembre solo puede ser del 50 % o del 60 %
    const bonoPct = Number(pc.bono ?? c.bono31 ?? 50);
    let acc = pc.base !== undefined && pc.base !== "" ? Number(pc.base) : general;
    const rows = raises.map((r, i) => {
      acc += Number(r.amount) || 0;
      const [y, m] = String(r.from).split("-").map(Number);
      return `<tr><td>Desde ${MONTHS_L[(m || 1) - 1]} ${y || ""}</td><td class="fin-amt">${Number(r.amount) >= 0 ? "+" : "−"}${money(Math.abs(r.amount))}</td>
        <td class="fin-amt">${money(acc)}</td><td><button class="btn icon" title="Quitar" onclick="financeDelRaise(${pid}, ${i})">×</button></td></tr>`;
    }).join("");
    const now = new Date();
    return `
      <div class="v2-card">
        <h4 class="v2-title">Sueldo base de ${esc(personById(pid)?.name || "")}</h4>
        <div class="form">
        <div class="row fin-row">
          <label>Base propia (vacío = la general, ${money(general)})
            <input type="number" step="0.01" min="0" id="finOwnBase" value="${esc(pc.base ?? "")}">
          </label>
          <button class="btn" onclick="financeSaveBase(${pid})">Guardar base</button>
        </div>
        <table class="fin-table fin-raises"><tbody>
          ${rows || `<tr><td class="muted">Sin aumentos: cobra la base.</td></tr>`}
        </tbody></table>
        <div class="row fin-row">
          <label>En la empresa desde (para el aguinaldo y la Quincena 25)
            <input type="date" id="finSince" value="${esc(pc.since || "")}">
          </label>
          <button class="btn" onclick="financeSaveSince(${pid})">Guardar fecha</button>
        </div>
        <div class="row fin-row">
          <label>Bono del 31 de diciembre</label>
          <button class="btn${bonoPct === 50 ? " primary" : ""}" onclick="financeSaveBono(${pid}, 50)">50 %</button>
          <button class="btn${bonoPct === 60 ? " primary" : ""}" onclick="financeSaveBono(${pid}, 60)">60 %</button>
        </div>
        <div class="row fin-row">
          <label class="fin-check"><input type="checkbox" id="finInterino" ${pc.interino ? "checked" : ""}
            onchange="financeSaveInterino(${pid})"> Interina o interino</label>
        </div>
        <div class="row fin-row">
          <label>Aumento desde <input type="month" id="finRaiseFrom" value="${ymOf(now.getFullYear(), now.getMonth() + 1)}"></label>
          <label>Monto <input type="number" step="0.01" id="finRaiseAmt" placeholder="25.00"></label>
          <button class="btn primary" onclick="financeAddRaise(${pid})">Añadir aumento</button>
        </div>
        </div>
        <p class="fin-note">Sin fecha de entrada se da por hecho que lleva más de un año (aguinaldo de 15 días y Quincena 25 entera). A quien marques como interino se le cuenta desde su primer día pintado, así que le toca la parte proporcional.</p>
        <p class="fin-note">Cada aumento se suma a la base desde su mes. Así se calcula su sueldo, la hora de nocturnidad y el asueto.</p>
      </div>`;
  }

  function ratesBlock() {
    const c = cfg();
    return `
      <details class="v2-card fin-rates">
        <summary>Tarifas para todos</summary>
        <div class="form fin-rate-grid">
          ${RATES.map(([k, label, def, step]) => `<label>${esc(label)}<input type="number" step="${step}" data-rate="${k}" value="${esc(c[k] ?? def)}"></label>`).join("")}
        </div>
        <div class="btn-row">
          <button class="btn" onclick="financeResetRates()">Valores por defecto</button>
          <button class="btn primary" onclick="financeSaveRates()">Guardar tarifas</button>
        </div>
      </details>`;
  }

  window.financeSaveSince = function (pid) {
    const c = cfg();
    c.people = c.people || {};
    const pc = c.people[String(pid)] || {};
    const v = $("#finSince").value.trim();
    if (v === "") delete pc.since; else pc.since = v;
    c.people[String(pid)] = pc;
    saveCfg(c, "Fecha guardada");
  };

  window.financeSaveBono = function (pid, pct) {
    const c = cfg();
    c.people = c.people || {};
    const pc = c.people[String(pid)] || {};
    pc.bono = Number(pct);
    c.people[String(pid)] = pc;
    saveCfg(c, "Bono guardado");
  };

  window.financeSaveInterino = function (pid) {
    const c = cfg();
    c.people = c.people || {};
    const pc = c.people[String(pid)] || {};
    if ($("#finInterino").checked) pc.interino = true; else delete pc.interino;
    c.people[String(pid)] = pc;
    saveCfg(c, "Guardado");
  };

  window.financeSaveBase = function (pid) {
    const c = cfg();
    c.people = c.people || {};
    const pc = c.people[String(pid)] || {};
    const v = $("#finOwnBase").value.trim();
    if (v === "") delete pc.base; else pc.base = Math.round(Number(v) * 100) / 100;
    c.people[String(pid)] = pc;
    saveCfg(c, "Base guardada");
  };

  window.financeAddRaise = function (pid) {
    const from = $("#finRaiseFrom").value;
    const amount = Math.round(Number($("#finRaiseAmt").value) * 100) / 100;
    if (!/^\d{4}-\d{2}$/.test(from) || !amount) return showMessage("Pon el mes y el monto del aumento");
    const c = cfg();
    c.people = c.people || {};
    const pc = c.people[String(pid)] || {};
    pc.raises = [...(pc.raises || []), { from, amount }];
    c.people[String(pid)] = pc;
    saveCfg(c, "Aumento añadido");
  };

  window.financeDelRaise = function (pid, i) {
    const c = cfg();
    const pc = (c.people || {})[String(pid)];
    if (!pc || !pc.raises) return;
    pc.raises = [...pc.raises].sort((a, b) => String(a.from).localeCompare(String(b.from)));
    pc.raises.splice(i, 1);
    saveCfg(c, "Aumento quitado");
  };

  window.financeSaveRates = function () {
    const c = cfg();
    document.querySelectorAll("[data-rate]").forEach((el) => {
      const v = Number(el.value);
      if (el.value !== "" && Number.isFinite(v)) c[el.dataset.rate] = v;
    });
    saveCfg(c, "Tarifas guardadas");
  };

  window.financeResetRates = function () {
    const c = cfg();
    RATES.forEach(([k]) => delete c[k]);
    saveCfg(c, "Tarifas por defecto");
  };

  window.renderFinance = async function () {
    const el = $("#financeContent");
    const pid = state.activePersonId;
    if (!view || view.personId !== pid) view = { personId: pid, y: null, m: null, mode: "mes" };
    const anual = view.mode === "anio";
    const ym = view.y ? ymOf(view.y, view.m) : null;
    el.innerHTML = `<div class="v2-card"><p class="muted">Calculando…</p></div>`;
    let r;
    try {
      r = anual ? await fetchYear(pid, view.y || new Date().getFullYear()) : await fetchSalary(pid, ym);
    } catch (e) {
      el.innerHTML = `<div class="v2-card"><p class="muted">${esc(e.message)}</p></div>`;
      return;
    }
    if (state.section !== "finance" || state.activePersonId !== pid) return;
    view = anual
      ? { personId: pid, y: r.year, m: view.m || new Date().getMonth() + 1, mode: "anio" }
      : { personId: pid, y: r.year, m: r.month, mode: "mes" };
    const nav = anual
      ? `<button class="btn icon" title="Año anterior" onclick="financeYear(-1)">‹</button>
         <span class="fin-year">${r.year}</span>
         <button class="btn icon" title="Año siguiente" onclick="financeYear(1)">›</button>`
      : `<button class="btn icon" title="Pago anterior" onclick="financeShift(-1)">‹</button>
         <span class="fin-year">Pago de ${esc(MONTHS_L[r.month - 1])} ${r.year}</span>
         <button class="btn icon" title="Pago siguiente" onclick="financeShift(1)">›</button>
         <button class="btn" onclick="financeNext()">Próximo pago</button>`;
    el.innerHTML = `
      <div class="fin-bar">
        <h3>Finanzas · ${esc(personById(pid)?.name || "")}</h3>
        <div class="seg small">
          <button class="seg-btn ${anual ? "" : "on"}" onclick="financeMode('mes')">Mes</button>
          <button class="seg-btn ${anual ? "on" : ""}" onclick="financeMode('anio')">Año</button>
        </div>
      </div>
      <div class="fin-nav">${nav}</div>
      <div class="v2-card">${anual ? yearHtml(r) : breakdownHtml(r)}</div>
      ${personBlock(pid)}
      ${ratesBlock()}`;
  };
})();
