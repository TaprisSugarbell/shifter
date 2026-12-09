# Shifter móvil (Android)

App nativa (Kotlin + Jetpack Compose, Material 3) que hace lo mismo que la web de Shifter y se sincroniza con ella en los dos sentidos.

## Pestañas

- **Mes**
  - Calendario de la persona elegida: días del mes anterior y siguiente, columna de semanas con horas (en rojo si pasan del objetivo), pago `$` y reunión `⚑`, marcas de cambio por excepción `✎` y de cambio pendiente `⇄`.
  - Desliza para cambiar de mes, o toca el título para elegir mes y año.
  - **Comparar** con una o varias personas en modo Turnos o Libres: barra verde, amarilla o roja bajo cada día.
  - Botón compartir: exporta el mes como imagen PNG.
  - **Lápiz**: abre la barra de edición rápida. Eliges una herramienta y tocas días.
    - Turnos: Borrar, M, N, T…
    - Asignaciones: Jefe ▲, A, B, REL…
    - Más: Crear cambio, Cambio excepción, Secuencia, Rellenar mes, Borrar mes.
  - Toca un día sin herramienta para abrir su hoja:
    - turno, asignación y jefe;
    - mover el pago o la reunión a ese día;
    - cambio por excepción;
    - el equipo del día, para editar el turno, la asignación o el horario de cualquiera, o añadir a alguien.
- **Equipo**: quién trabaja cada día, agrupado por turno; reloj UTC; personas con días sin turno en el mes.
- **Resumen**: las estadísticas de la web, con los mismos cálculos (una Noche cuenta como 2 días trabajados, F y G se juntan en FG, CE/CD/HD se separan en letras…).
  - *Individual*: días trabajados, horas, asignaciones, media por día; desglose M/T/N, Mañana/Tarde, 24h, Libre, Asueto; turnos, asignaciones y combinaciones por mes, año y total.
  - *Todos*: tabla del equipo (máximo de noches y asueto resaltado), intervalo de fechas (por defecto el trimestre actual), personas por asignación, turnos por persona e intervalo/año/total, personas por combinación.
  - Las tablas se ordenan tocando la cabecera y cada una se exporta como PNG. Al tocar una fila se abre el detalle por persona.
- **Cambios**: aprobar, aprobar con excepción, rechazar o eliminar cambios de turno.
- **Más**: personas (ficha completa, color, fijados), turnos, opciones globales de la web, importar y exportar JSON/CSV/SQLite, conexión y tema.

El **selector de persona** (botón con la persona activa) tiene buscador sin acentos, recientes y fijados, y muestra el turno de hoy de cada uno.

## Sincronización (v1.2: base propia en el móvil)

- El móvil guarda **toda** la base (personas, turnos, ajustes y todas las asignaciones). Pintar, editar personas y turnos, rellenar o borrar el mes, secuencias, pago y reunión: todo se aplica **al instante en el móvil**, con o sin PC.
- Las reglas son las de la web, portadas a `Engine.kt`. `EngineParityTest` comprueba con 400 cambios aleatorios generados contra la API real (`shifter/tools/make_parity.py`) que el móvil decide lo mismo que la PC.
- Cada cambio queda en una cola. Se envía unos segundos después de editar, cada 30 s / 1 / 5 / 15 min (en Más → Conexión) y al cerrar la app. Si la PC está apagada, se reintenta después.
- **Gana el último cambio:** la PC anota cuándo cambió cada día de cada persona (y cada persona, turno y ajuste). Si otro dispositivo tocó lo mismo después, el cambio viejo se descarta y la app lo avisa.
- La base se descarga solo si cambió (ETag) y comprimida: unos 12 KB.
- Las estadísticas se calculan en el móvil con su base.
- Necesitan la PC encendida: crear, aprobar o rechazar cambios de turno con otra persona, importar y exportar archivos.

## Diferencias con la web

- El token del bot de Telegram solo se edita en la web.
- No están: atajos de teclado, ayuda y el registro de búsquedas de cambios.
- La letra tentativa de los cambios pendientes no se dibuja: el día se marca con `⇄` y borde amarillo.

## Requisitos y compilación

- Android 7.0 o superior. El APK release pesa unos 1,7 MB. La PC debe tener Shifter 1.2 (`/api/sync`).
- El móvil en la misma Wi-Fi que la PC donde corre `python app.py` (puerto 5050).

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
.\gradlew.bat testCompletaDebugUnitTest assembleCompletaRelease assembleReceptoraRelease
```

Hay dos sabores del mismo codigo: **completa** (la de siempre) y **receptora** (`dev.shifter.mobile.receptor`,
«Shifter Receptor»): sin edicion y sin las funciones experimentales, pero recibe e importa planes igual.
Lo decide `BuildConfig.SOLO_RECEPTOR` (ver `Variante.kt`).

Los APK quedan en `app/build/outputs/apk/completa/release/app-completa-release.apk` y
`app/build/outputs/apk/receptora/release/app-receptora-release.apk`. Sin `keystore.properties`, el release se firma con la clave debug.
