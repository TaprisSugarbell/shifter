package dev.shifter.mobile

/** Novedades de cada versión (las mismas de LEEME.txt). Se ven al tocar la versión en Más. */
data class Release(val version: String, val notes: List<String>)

val CHANGELOG = listOf(
    Release("1.21", listOf(
        "La imagen «como se ve en la app» lleva ahora la misma cabecera que la del diseño de la web: " +
            "el mes a la izquierda, el dueño del plan en el centro y, si estás comparando, «Buscar libres/turno con: …» debajo.",
        "Lo mismo en Resumen y en las tablas que se comparten: el mes o el año, de quién es y qué resumen es.",
        "Arreglado: con una vacación larga cerca, «Rellenar mes» dejaba días vacíos (el 3 y el 4 de " +
            "diciembre de Yami). El límite de 5 libres seguidos ahora mira solo la racha de ese día, " +
            "no cualquier racha de los 10 días de alrededor. Igual en la PC.",
        "Pintar con patrones: el móvil solo trae el mes y los de al lado, así que en un mes vacío no " +
            "salían tus bloques. Ahora se recuerdan los últimos que se sacaron de esa persona.",
    )),
    Release("1.20", listOf(
        "Un año por QR: el año entero de una persona cabe en un QR (se comprime con deflate, unos 180 bytes).",
        "Archivo del equipo: el año de todas las personas en un archivo de ~1 KB, que se abre con «Abrir un plan». " +
            "Va sin cifrar, al contrario que el plan .shifter.",
        "Al recibir un año o un equipo, la app dice a quién, cuántos días cambian y qué turnos no tiene este móvil, " +
            "y lo escribe todo de una vez en vez de día a día.",
    )),
    Release("1.19", listOf(
        "Compartir un mes por QR: en Más → Importar / exportar, «Un mes por QR». El otro móvil lo lee " +
            "con su cámara y Shifter le ofrece ponerlo; también se puede pegar el código a mano.",
        "Beta «Pintar con patrones» (Más → Funciones): una pestaña nueva en la barra de edición con los " +
            "bloques que más repites (N·D·L, M·M·L…), sacados de tu propio historial. Eliges uno y tocas el día en que empieza.",
    )),
    Release("1.18", listOf(
        "Arreglado el cuelgue al pintar asignaciones: la limpieza de la cola de cambios se hacía en cada toque " +
            "y con muchos cambios sin enviar dejaba la app sin responder. Ahora va en segundo plano.",
        "Lo que pintas se guarda al instante, antes de cualquier otra cosa: si la app se cierra, no se pierde.",
        "El widget se adapta al alto real que da el móvil, así que el 4x1 se ve bien también en Xiaomi/HyperOS.",
    )),
    Release("1.17", listOf(
        "Al tocar la versión, aquí abajo, salen las novedades de cada versión.",
        "Coincidencias: verde si los dos entran a la misma hora y amarillo si se cruzan en el relevo " +
            "(uno sale cuando el otro entra), contando también la noche que termina esa mañana.",
        "Finanzas: la vista de Año incluye el aguinaldo de diciembre.",
    )),
    Release("1.16", listOf(
        "Un día con Mañana y Tarde se dibuja como un solo bloque morado M/T; siguen siendo dos turnos. " +
            "Pintar Mañana encima deja las 8 horas de Tarde, y al revés.",
        "Finanzas: vuelve la vista de un mes y se añade un separador Mes / Año con todo el año sumado.",
        "Equidad del equipo: la vacación, el no trabajado, el permiso y la incapacidad ya no cuentan; " +
            "el reparto se mide por día disponible.",
    )),
    Release("1.15-1", listOf(
        "Atrás dentro de Asignaciones vuelve de una vez a elegir el turno.",
    )),
    Release("1.15", listOf(
        "Widget: empieza en hoy, con sábado y domingo en rojo.",
        "Al quitar una Noche se quita también el Descanso del día siguiente.",
        "Rellenar «No trabajado» o «Permiso» se detiene al encontrar otro igual o un turno.",
        "Asignaciones: CD despliega CE, H despliega HD y F despliega G y FG. Una asignación de otro " +
            "turno lo añade (REL en una Mañana deja el día Mañana/Tarde).",
        "El triángulo de jefe de turno es una insignia en la esquina del día.",
        "Asuetos nacionales (todos los años) e institucionales (solo ese año).",
        "Al compartir el plan van también los asuetos y los días de pago y reunión.",
        "Los cambios que se anulan solos ya no se mandan a la PC.",
    )),
    Release("1.14", listOf(
        "Seguridad: otra página del navegador ya no puede mandar cambios a la web.",
        "Los textos con comillas ya no pueden ejecutar código en la web.",
        "El token del bot ya no se envía a la web ni al móvil.",
        "La app solo abre planes que comparte otra app.",
    )),
    Release("1.13", listOf(
        "Turnos repetidos: ya no se puede guardar el mismo turno dos veces en un día.",
        "Al tocar el mes, cada mes se pinta como mapa de calor.",
        "Vista previa antes de compartir y menú Más reorganizado.",
    )),
    Release("1.12", listOf(
        "Finanzas: el neto aproximado del día de pago con su desglose, sin conexión.",
        "El plan (.shifter) va cifrado y lleva solo lo de su persona.",
    )),
    Release("1.11", listOf(
        "Saldo de horas con el botón Saldar, también sin PC.",
        "Reloj (UTC o el mío) y las nuevas estadísticas.",
    )),
)
