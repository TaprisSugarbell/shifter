package dev.shifter.mobile

/**
 * Novedades de cada versión (las mismas de LEEME.txt). Se ven al tocar la versión en Más.
 *
 * [beta] son las de las funciones experimentales (interinatos, nuevas estadísticas, patrones,
 * finanzas): la APK receptora no las trae, así que tampoco las cuenta.
 */
data class Release(
    val version: String,
    val notes: List<String>,
    val beta: List<String> = emptyList(),
    /** Lo que solo pasa en la app completa (el lápiz, los cambios, la PC, compartir, exportar). */
    val base: List<String> = emptyList(),
) {
    /** Lo que se enseña en esta APK. */
    val visibles: List<String> get() = when {
        !SOLO_RECEPTOR -> notes + base + beta
        // la de solo mirar nació en la 1.50: las versiones de antes nunca corrieron en ese móvil
        Updates.isNewer("1.50", version) -> emptyList()
        else -> notes
    }
}

val CHANGELOG = listOf(
    Release("1.64", listOf(
        "Las coincidencias cuentan «No trabajado» como libre: si ese día no trabajas, sales libre con quien tiene Libre.",
    ), base = listOf(
        "En los planes entregados, marcar un mes de fuera estira lo pagado hasta él, vuelven los botones de sumar planes y «Quitar» está junto a «Listo».",
    )),
    Release("1.63", listOf(
        "El Resumen tiene «Total»: todo el plan de una vez, no solo el mes, el trimestre o el año.",
    ), base = listOf(
        "En el equipo del día, a quien está de permiso se le pone una «P» aunque lleve turno pintado, como ya pasaba con la incapacidad.",
    )),
    // en la receptora el Resumen es el nuevo: la pestaña de la 1.62 es solo de la completa
    Release("1.62", emptyList(), base = listOf(
        "El Resumen tiene una pestaña «Total»: todo el plan año por año, con sus récords y los del equipo.",
    )),
    Release("1.58", listOf(
        "La versión nueva se baja dentro de la app, con el porcentaje a la vista, y al terminar se abre el instalador: ya no hace falta pasar por el navegador ni buscar el archivo.",
    )),
    Release("1.57", listOf(
        "Más termina en un apartado «Esta versión»: qué versión llevas, buscar una más nueva y las novedades, cada cosa en su fila.",
        "Al buscar versión nueva, cuando no hay ninguna te dice la que llevas puesta.",
    )),
    Release("1.55", listOf(
        "«Buscar versión nueva» al final de Más: pregunta a GitHub en el momento y dice si hay una más nueva o si ya tienes la última.",
        "En Más se pueden tener varias secciones abiertas a la vez.",
    )),
    Release("1.54", listOf(
        "Más arreglos por dentro.",
    )),
    Release("1.53", listOf(
        "Arreglos por dentro, nada que se vea.",
    )),
    Release("1.52", listOf(
        "Equipo → Día vuelve a enseñar la asignación de cada persona (A, B, CD…). Se quita en Más → Apariencia y compartir.",
        "Al cambiar de persona se puede esconder la pastilla «Hoy M» con el turno de cada una: mismo sitio, Más → Apariencia y compartir.",
        "En la app de solo mirar, el Resumen nuevo (comparación con el equipo, equidad, cobertura y mapa del año) deja de ser una prueba: es el que trae de serie.",
    )),
    Release("1.51", listOf(
        "La versión de solo mirar y la completa son ya la misma app: la de solo mirar se instala encima como una actualización normal, sin perder el plan.",
        "El aviso de versión nueva descarga la que le toca a cada móvil: al que está en solo mirar le baja la de solo mirar, y al resto la completa.",
        "Un móvil en solo mirar que instale la completa a mano sigue sin lápiz: el candado del plan se queda puesto.",
    )),
    Release("1.50", listOf(
        "Un móvil que ha recibido un plan «solo mirar» se queda sin pestaña de Cambios, sin Contratos y sin exportar ni compartir, también si luego vuelve a editar. Seguir recibiendo planes y códigos, sí.",
        "Aviso de versión nueva: la app mira una vez al día las etiquetas del repositorio en GitHub (unos 2 KB, sin mandar nada del móvil). Si hay una más nueva lo dice al abrir la app y queda el enlace de descarga al final de Más.",
        "Recibir un plan ya no borra los meses que no trae: manda en los días que vienen dentro y lo de antes y lo de después se queda. Un plan de un solo mes, o uno viejo, ya no se lleva por delante el historial.",
    ), base = listOf(
        "Con la PC encendida los cambios ya no se cuentan ni se avisan: van solos en segundo plano y abajo solo dice «Guardando en la PC…».",
        "Si la PC lleva tres días apagada, el móvil se declara el original: deja de avisar en ámbar y dice «Este móvil es el original». Los cambios siguen en la cola y se envían cuando la enciendas.",
        "Añadir el plan de alguien ya no obliga a desactivar la PC: sus días entran como cambios normales y viajan a la PC.",
        "Al compartir el calendario sale de serie «como se ve en la app». Se cambia en Más → Apariencia y compartir.",
        "Al compartir un plan viene puesta la casilla «Solo mirar» (se puede quitar): el móvil que lo abra se queda sin lápiz, aunque tuviera la app completa. Se le devuelve mandándole otro plan sin la casilla; desde ese móvil no se puede quitar.",
    )),
    Release("1.49", listOf(
        "Abrir y cerrar el lápiz va más suave: el calendario se dibujaba dos veces en cada fotograma (la segunda solo por si compartías la imagen, que ahora se graba únicamente al tocar Compartir) y el mes entero se volvía a componer al abrir o cerrar la barra. El peor tirón al abrirla baja de 300 ms a unos 100.",
        "«X cambios por enviar a la PC» ahora se toca: enseña uno por uno qué espera (qué se puso, a quién y qué día), tiene «Enviar ahora» y deja quitar de la cola el que no querías.",
        "Barra de edición: «Borrar» pasa al final de la fila de turnos y en rojo —estaba la primera, justo donde cae el pulgar—, la pestaña se llama «Asignar» y la línea de ayuda va en una banda de color mientras hay herramienta elegida.",
        "Un fallo (una regla que no deja, la PC que no responde) se queda en rojo cuatro segundos en vez de irse en uno y medio como si nada hubiera pasado.",
        "Atrás en «Mes» ya no pide dos toques: sale de la app con la animación de Android.",
        "Con la letra del sistema muy grande, «Resumen» ya no se cortaba en «Resumer».",
        "Hoja del día: el aviso de la PC ocupa una línea en vez de dos y las letras que faltan dicen que son asignaciones.",
        "El número del día del calendario se lee mejor y, con lector de pantalla, cada día se dice entero («lunes 28 de diciembre, Mañana, asignación A»).",
    )),
    Release("1.48", listOf(
        "Más rápida al pintar: cada toque hacía una cuenta de 20 ms para saber qué días cambiaron (ahora es casi instantánea) y, sin PC, guardaba el plan entero en cada toque; ahora guarda una sola vez al soltar y el widget se refresca al final, no en cada día.",
        "Barra de edición: los tres botones de «Más» se reparten el ancho (ya no hay que desplazarla para ver «Borrar mes») y la barra ya no cambia de alto al pasar de una pestaña a otra.",
        "Al abrir «Turnos» queda elegida la Mañana, que es lo que más se pinta.",
        "Equipo → Día: al tocar a alguien se pinta su turno de ese día (su ficha sigue en «Personas»), el Descanso sale arriba del todo —también al tocar un día en el calendario— y la asignación (A, B, CD…) ya no se enseña. Para volver a verla: Más → Equipo → «Esconder la asignación del día».",
    ), beta = listOf(
        "Patrones: primero los que empiezan de día, juntos, y los de noche al final.",
    )),
    Release("1.47", listOf(
        "Fuera «Marcar día ✎» y «Secuencia…» de la barra de edición, y el interruptor de marcar día de la hoja del día. La marca ✎ que ya esté puesta se sigue viendo y sigue llegando de la web.",
    )),
    Release("1.46", listOf(
        "Cambios: la app se cerraba al elegir «2. Con: <persona>» sin haber tocado antes ningún turno tuyo en el calendario. Ahora sus turnos cercanos salen en cuanto tocas el primero.",
    )),
    Release("1.45", listOf(
        "La barra de abajo estrena iconos propios: Finanzas tenía un «$» escrito y Cambios la flecha de recargar, que era la de otra cosa. Las etiquetas se leen un poco más grandes.",
    ), beta = listOf(
        "Interinatos → Equipo: la tarjeta de arriba pasa de seis números a cuatro (los dos que sobraban ya los decía la frase de debajo) y la explicación de la equidad cabe en una línea.",
    )),
    Release("1.44", emptyList(), beta = listOf(
        "Interinatos → Equipo: orden nuevo por «Ganancias». Ordenando así, cada fila enseña lo que cobró por esos interinatos en vez de los días.",
    )),
    Release("1.43", emptyList(), beta = listOf(
        "Equidad de interinatos: la nota y la cola vuelven a contar lo cobrado, mezclado a partes iguales con los días por mes. El ritmo de la lista sigue siendo solo días: el dinero no mueve la barra.",
    )),
    Release("1.42", listOf(
        "Finanzas: «En la empresa desde» ahora se llama «Fecha de entrada», que también manda en los meses que lleva esperando plaza.",
    ), beta = listOf(
        "Equidad de interinatos: los meses esperando con «No trabajado» cuentan en «Todo», no al mirar un año suelto. Un año enseña el reparto de ese año; el total, lo que lleva cada quien desde que espera plaza.",
    )),
    Release("1.41", emptyList(), beta = listOf(
        "Equidad de interinatos: los meses esperando cuentan. El ritmo se mide desde el primer interinato o el primer «No trabajado», lo que sea antes, así que los meses en los que alguien esperó sin que le tocara ya no desaparecen. A quien entró después no se le cuentan: para eso manda su «Fecha de entrada» de Finanzas, que antes se llamaba «En la empresa desde».",
    )),
    Release("1.40", emptyList(), beta = listOf(
        "Interinatos: lo apuntado para más adelante ya cuenta. Al mirar 2027, la equidad y el ritmo salían en cero porque todo se contaba solo hasta hoy; ahora se cuenta hasta el último día registrado, sin pasar del año que se está viendo.",
    )),
    Release("1.39", listOf(
        "Al abrir un día ya no salen las personas que ese mes solo tienen asuetos pintados: el asueto lo lleva todo el equipo y llenaban la lista de gente que no está.",
    ), beta = listOf(
        "Finanzas: el bono del 31 de diciembre ahora se llama «Bono al empleado». Lo cobra quien estuvo en diciembre y no tenga «No trabajado» el 31; un diciembre con solo asuetos pintados no cuenta.",
    )),
    Release("1.38", emptyList(), beta = listOf(
        "Finanzas: el bono del 31 de diciembre se elige con dos botones, 50 % o 60 %, en vez de escribir el número. De serie es el 50 %.",
        "Finanzas: el bono del 31 de diciembre lo cobra todo el mundo menos quien ese día tenga «No trabajado». Antes hacía falta tener turno ese 31, y con el asueto de fin de año casi nadie lo tiene.",
    )),
    Release("1.37", listOf(
        "Botón «Buscar la PC en esta red» en Más → Conexión con la PC: prueba las direcciones de la red en la que está el móvil y guarda la de la PC sola. Hace falta al compartir datos desde el teléfono, porque ahí la PC cae en un tramo distinto cada vez y la dirección guardada deja de valer.",
    )),
    Release("1.36", listOf(
        "Sin PC puesta, la app ya no mira el reloj de sincronizar cada minuto: ese reloj solo corre si hay una PC a la que enviar.",
    ), beta = listOf(
        "Nuevas estadísticas: «Asignaciones» enseña todas las que hay, no solo las diez más repetidas. Las que salen poco (REL, MT, HD, CE…) se veían fuera de la lista. La CAP sigue sin contar y la F y la G siguen juntas.",
    )),
    Release("1.35", listOf(
        "Abrir y cerrar la app ya no habla con la PC, ni para enviar ni para recibir. Se sincroniza cada tanto mientras la app está abierta, y para hacerlo en el momento están «deslizar para refrescar» y el botón de Más → Conexión con la PC. La única excepción es un móvil recién conectado, sin nada guardado todavía.",
        "Al volver de otra app (WhatsApp, por ejemplo) ya no se vuelve al mes de hoy: el sistema mata la app en cuanto se va al fondo y al abrirla otra vez se sigue en el mes que se estaba viendo.",
        "Mientras se cargan los datos al volver se ve el fondo de la app y no una pantalla gris, que parecía que se había colgado.",
    ), beta = listOf(
        "Finanzas: bono del 31 de diciembre, que se paga el 8 de enero y solo a quien trabajó esa noche. Es un porcentaje del sueldo base (50 % de serie, en Tarifas para todos) y cada persona puede tener el suyo (60 %, por ejemplo) en su ficha. No lleva renta, ISSS ni AFP, igual que la Quincena 25.",
    )),
    Release("1.34", emptyList(), beta = listOf(
        "La equidad de interinatos lleva una pastilla con el color de a quien le tocaría el siguiente interinato. Al tocarla se abre la cola entera, en orden y con el ritmo de cada quien; se toca a alguien y se abre esa persona.",
    )),
    Release("1.32", listOf(
        "Menos texto por todas partes: las explicaciones largas de Contratos, Saldo, Patrones, Compartir y las estadísticas se quedaron en una línea.",
        "Un asueto suelto, sin ningún turno ese día, ya no cuenta en las estadísticas: no sale como día libre en el resumen del mes ni como turno en las tablas, porque no hubo asignación.",
        "Equipo pierde el apartado de Interinatos: ese reparto vive en Contratos y aquí estorbaba.",
        "Todas las barras del recurso se ven igual que la de Mes: la pastilla con el color de la persona.",
        "La barra del recurso está también en Equipo y en Finanzas, la misma de Mes y Resumen: se elige una vez y queda elegido en toda la app.",
        "Al rellenar, el asueto (y la incapacidad y el permiso) se queda y lo nuevo se pinta encima, en vez de borrar el día entero.",
        "La PC ya acepta el pintado de varios días: la operación nueva no estaba en su lista de permitidas y la descartaba sin avisar, así que el «no trabajado» de un mes entero se perdía al sincronizar. Hace falta reiniciar la web una vez.",
        "«Rellenar mes» ahora mira la racha más larga de días sin turno de verdad, contando los Libres y Descansos que puso el propio rellenado: así se puede decir «no trabajó» en un mes que ya quedó lleno de Libres. Un mes normal no encadena más de tres, así que no pregunta de más.",
    ), beta = listOf(
        "Contratos: a quien está marcado a mano como recurso interno ya no se le lee «Recurso interno desde el…», que hacía creer que ese día tomó la plaza. Ahora dice «Recurso interno. Desde el…»: esa fecha es la de su entrada, no la de su plaza.",
        "Contratos: botón «Sé desde cuándo» para cuando sí se sabe el mes en que alguien tomó su plaza y dejó de ser interino. Se guarda como contrato.",
        "La equidad de interinatos se mide solo entre quienes esperan plaza, y cada quien pesa los meses que lleva: dos meses ya no valen lo que un año.",
    )),
    Release("1.31", listOf(
        "Turno nuevo «Promoción» (PM): para cuando alguien se va a otra plaza. Se pinta como la Vacación o el Permiso y, al rellenar el mes, se extiende solo hasta el siguiente turno, igual que el «No trabajado». Sus días no cuentan como trabajados ni para la equidad. Hace falta reiniciar la web una vez para que aparezca.",
        "Un Libre al lado de una vacación ya no se rechaza: la vacación no es un libre, así que no cuenta para la regla de los cinco seguidos (el 5 de mayo de Amílcar). Igual en la web.",
        "Rellenar un mes entero con «No trabajado» ya no cierra la app: los días se ponen de una vez y no uno a uno, que eran treinta copias del plan y se quedaba sin memoria.",
        "Al rellenar el mes, si quedan más de 10 días sin pintar pregunta qué pasó: vacación, promoción, no trabajado, incapacidad o permiso. Lo elegido se pone en todos los huecos (el mes entero si está entero vacío, y si hay días pintados solo en lo que queda a su lado). La vacación pregunta desde qué día y pone 21 días seguidos.",
    ), beta = listOf(
        "Contratos lleva la misma barra de Mes y Resumen para elegir el recurso, así que quien elijas ahí queda elegido en toda la app.",
        "Nueva «Equidad de interinatos», en Contratos → Equipo y en Equipo → Interinatos: se mide el ritmo (días de interinato por mes desde que cada quien empezó), con el total al lado, la nota de 0 a 100 y a quién le tocaría el siguiente. Así quien entró en octubre no sale perdiendo por llevar menos tiempo. No reparte tiempo: los contratos no se parten y pueden alargarse (los de septiembre se dieron por dos meses y fueron cuatro).",
        "Contratos → Equipo se puede filtrar (todos, sin plaza, internos) y ordenar (plaza, ritmo, días, nombre, entrada).",
        "Números nuevos de interinatos: cuántos son, cuánto duran de media y cuál fue el más largo y el más corto, en los del equipo y en los de cada quien.",
        "En «Cubre a» ya no se propone a quien tiene su ausencia cubierta: si alguien registró un interinato cubriendo esa vacación, esa persona deja de salir (menos en el interinato que ya la tiene puesta).",
        "Se puede marcar a alguien como recurso interno aunque no se sepa la fecha de su plaza, con su prioridad a mano (1 = primero). No le quita ni un día de interinato: solo le da la prioridad de los internos.",
        "Una promoción cuenta como ausencia: sale en «Cubre a» y las sugerencias la ponen de motivo.",
    )),
    Release("1.30-2", listOf(
        "Equipo ya no se vuelve loco al cambiar de mes: si el mes que miras no es el de hoy, abre en el día 1 de ese mes (antes se peleaban el mes elegido y el día de hoy y volvía a diciembre).",
        "Al tocar «Mañana» en la barra de asignaciones ya queda elegida la A, como la Noche deja puesta la J.",
        "En un día de un cambio, la letra se escribe en el turno que quedó en vez de añadir otro turno: una A sobre la Tarde ya no deja el día en «A/REL», y tocarla otra vez la quita. Igual en la web.",
        "Al cambiar el turno de un día con un ajuste propio ya no se pierde su letra: dice de qué iba ese turno. Igual en la web.",
        "El aviso de abajo (rellenar el mes, pintar…) dura menos y, con la barra de edición abierta, sale por encima de ella en vez de taparla.",
    )),
    Release("1.30-1", listOf(
        "Equipo se divide en «Día», «Pendientes» y «Personas», y ya no se le olvida el mes que estabas viendo: las fichas de las personas se mudaron aquí desde Ajustes.",
        "Tocar a alguien (en Equipo o en las barras del reparto) enseña su ficha y ya no cambia el plan que estás mirando.",
        "En Resumen, tocar «Noches» o «Fines de semana» dice qué días fueron, y los demás datos enseñan el top del equipo. Las horas y los días trabajados no abren nada.",
        "Los ajustes propios ya no cuentan como cambios de turno: eso lo mueve la jefa, no es un cambio con nadie.",
        "La CAP no sale en las estadísticas.",
        "Hay una segunda APK, «Shifter Receptor», para quien solo mira el plan: no deja editar nada ni trae las funciones de prueba, pero recibe e importa planes igual que esta. Se pueden tener las dos en el mismo móvil.",
    ), beta = listOf(
        "Interinatos: las fechas se ponen con día, mes y año, ya no escribiendo «2026-05-01».",
        "Un contrato ya no lleva fecha de fin: desde ese día la persona es recurso interno. El nombramiento era lo mismo que el interinato, así que se quedó solo «Interinato», y «Contrato propio» ahora se llama «Planilla». Nuevo motivo: «Promoción».",
        "Las sugerencias descuentan lo que ya registraste y no proponen las rachas con vacaciones: un interino no tiene, así que se asume que es de planilla. Al usar una sugerencia ya viene puesto a quién cubre y por qué.",
        "Nueva tabla «Quién lleva más días»: para repartir una plaza. Quien ya es recurso interno va primero, por su fecha de entrada.",
        "La pestaña se divide en tres: «Los suyos», «Sugerencias» y «Equipo», con un filtro por año, así que ya no hay que bajar hasta el final para añadir uno.",
        "Los números del año: días, periodos, días pintados y cuántos quedan sin registrar, con el reparto por motivo.",
        "En «Cubre a» ya no se proponen interinos: quien tiene días «No trabajado» no es de planilla, así que no se le cubre.",
        "En las nuevas estadísticas, la F y la G van juntas.",
        "Nuevo «Quién recibe a quién»: con lo que ya está pintado saca de quién tomaste el turno y quién lo tomó de ti (la noche I releva a la mañana CD, la K a la H y la J a la B).",
        "Las nuevas estadísticas traen también los turnos por persona y las combinaciones, con la media del equipo y el top al tocarlos.",
    )),
    Release("1.29", emptyList(), beta = listOf(
        "Interinatos (beta): se enciende en Más → Funciones y añade la pestaña «Contratos», entre Resumen y Cambios. de cuándo a cuándo estuvo contratada cada persona, qué es (interinato, contrato o nombramiento), a quién cubre y por qué. Se propone solo cada racha de días seguidos con turno (los «No trabajado» la cortan y el asueto no cuenta), y avisa si dentro del interinato faltan días por pintar. No cambia el calendario ni las cuentas de Finanzas.",
        "Los interinatos viajan también a la app de finanzas (cashew): actualizar_shifter.bat los lee y dice hasta cuándo hay contrato.",
    )),
    Release("1.28", listOf(
        "Los asuetos nacionales se ponen solos en todos los años: al abrir un año cualquiera ya están puestos, sin tener que pasar mes por mes. Y en Más → Opciones hay una lista para ver, añadir y quitar los días que se repiten cada año (en la web, en Opciones → Fechas especiales).",
        "La letra en un día de un cambio hecho con otra persona vuelve a ser solo una nota: antes pintaba el turno entero (el 7 de Brenda, que se cambió por el 8 de Reynaldo, se ponía de Mañana). Igual en la web.",
        "El asueto solo se ve como «A»: si es nacional o institucional es cosa de la PC, para repetirlo o no cada año, y ya no sale escrito en el día. Tampoco cuenta como asignación en las estadísticas nuevas (salían filas «NAC» e «INST»). Igual en la web y en la imagen que se comparte.",
    )),
    Release("1.27", listOf(
        "Las asignaciones juntas se escriben con barra, igual que el bloque: «MT/REL». Y una asignación escrita con espacio («CD PR») también se ve así, «CD/PR», en el calendario y en la imagen que se comparte.",
        "En un día de un cambio la asignación se escribe en el turno que se dio, el de abajo, no en el Libre que quedó arriba: así se ve de qué iba ese turno (el 4 de diciembre). Sigue siendo solo una nota: no cuenta en las estadísticas.",
        "«Todos» en Estadísticas ya no se queda pensando: la primera tabla sale enseguida y las demás van apareciendo, y las cuentas que se repetían (cada letra, por persona y por periodo) se hacen una sola vez. Igual en la PC.",
    )),
    Release("1.26", listOf(
        "Las dos asignaciones de un día que se pinta de un solo bloque (M/T o 24) se ven juntas en ese bloque. La web también junta ya Mañana y Noche en un bloque «24», como la app.",
        "Un permiso o una incapacidad mandan en el día también en las tablas: el turno y las asignaciones que tapan dejan de contar en «Turnos de» y «Asignaciones de» (el permiso y la incapacidad sí se cuentan, para saber cuántos días fueron).",
        "El día que deja de ser Descanso porque la Noche se fue en un cambio ahora lo dice: arriba el Libre de ahora, debajo el Descanso de antes y el ⇄ azul (el 27 de octubre, por la Noche del 26 que se cambió con Torres). La web ya lo hacía.",
    )),
    Release("1.25", listOf(
        "El tope de turnos seguidos ahora deja hacer los 6 (antes se quedaba en 5 aunque dijera 6): el 17 de Brenda por el 9 de Liz ya se puede, y vuelve a salir al buscar cambios.",
        "Al elegir a mano los turnos de la otra persona ya no salen sus días de permiso, incapacidad, vacación ni los no trabajados; tampoco los tuyos, que avisan de por qué no se pueden cambiar.",
    )),
    Release("1.24", listOf(
        "Un permiso o una incapacidad ya no tachan el turno que cubren: se ve normal, debajo. Y sus horas no cuentan, que no se trabajan: ni en el total del mes ni en la columna de la semana (la incapacidad de Karla en octubre dejaba 48 h de más).",
        "Al añadir a alguien ya viene con un color de la paleta que no tenga nadie, elegido al azar, en vez de salir siempre el mismo azul. En la web igual, y si un cambio no trae color, la PC también le pone uno libre.",
        "Al crear un cambio ya se ven los últimos días del mes: el hueco que queda bajo el calendario se mide según lo que ocupa el panel, que en «Modo pasado» y «Solo yo» es mucho más alto y tapaba la última fila (el 30 de septiembre de Angela, por ejemplo).",
    )),
    Release("1.23", listOf(
        "Las letras vuelven a pintar el día cuando está vacío (un mes recién empezado se llena igual " +
            "que antes). En los días de un cambio siguen siendo solo una nota: ahí no devuelven el " +
            "turno que se dio.",
        "La lista de Cambios sale con los últimos arriba, también los hechos sin PC (antes caían al final).",
        "Las imágenes que se comparten llevan el nombre de verdad: sin apodo y sin emojis.",
        "Finanzas: sin fecha de entrada se da por hecho que la persona lleva más de un año (aguinaldo de 15 días y Quincena 25 entera). Hay una casilla «Interina o interino» para quien no la lleva: a esa se le cuenta desde su primer día pintado y le toca la parte proporcional.",
        "Se acabó el aviso «Datos de la PC no válidos» que saltaba de vez en cuando: salía al dejar la app mientras sincronizaba, que no es ningún fallo. Si de verdad algo va mal, ahora el aviso dice qué pasó y no se repite cada minuto.",
        "El botón Atrás ya no cierra la app cuando se está creando un cambio: va deshaciendo el último paso y al final vuelve a la barra de edición. Igual en Más, donde cierra la sección abierta.",
        "Al buscar cambios se miran 15 días a cada lado del día elegido, en vez de 7, y un cambio puede juntar dos días separados hasta 15 días (el 17 de Brenda con el 9 de Liz ya se ofrece).",
    )),
    Release("1.22", listOf(
        "Las asignaciones (A, B, K…) ya no inventan turno: van sobre el turno que tenga el día, así que " +
            "sirven para decir de qué iba esa persona. En un día sin turno la app avisa en vez de poner una Noche.",
        "Un permiso o una incapacidad mandan en el día: ocupan la celda y debajo, tachado, queda el turno " +
            "que cubren (el permiso de Liz del 24 al 31 ya se entiende de un vistazo).",
        "Mañana y Noche el mismo día se pintan como un solo bloque «24», igual que M/T. Siguen siendo dos " +
            "turnos: al quitar uno, el otro se queda.",
        "Los días de un cambio ya aplicado llevan el ⇄ azul en el calendario, como los pendientes el naranja.",
        "Finanzas: la Quincena 25 de enero (50 % del sueldo base para quien gana hasta $1,500, sin renta, " +
            "ISSS ni AFP, y proporcional con menos de un año). Se puede cambiar el porcentaje y el tope.",
        "Un día con dos asignaciones («CD/PR», «CD PR») cuenta en cada una en las estadísticas, " +
            "en vez de salir como una asignación nueva llamada «CD PR». Igual en la PC.",
        "Arreglado: los avisos de la app (el del código pegado, el de la asignación sin turno…) " +
            "se borraban antes de verse y no aparecía nada.",
        "Cambios: los días de permiso, incapacidad, vacación o no trabajado ya no se ofrecen al " +
            "buscar cambios ni se aceptan: ese día esa persona no está, así que no puede dar ni " +
            "recibir turnos. Igual en la PC.",
        "El tope de turnos seguidos en un cambio pasa de 5 a 6 (la noche sigue contando como 2), y " +
            "los días de permiso o incapacidad ya no cuentan como turnos en esa racha: por eso se " +
            "caían cambios que no tenían nada que ver con esos días.",
    )),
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
