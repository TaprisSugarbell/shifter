package dev.shifter.mobile

/**
 * Hay dos APK del mismo código:
 *
 *  - la **completa**, la de siempre: se pinta, se cambia y se encienden las funciones de prueba;
 *  - la **receptora**, para quien solo mira el plan: no deja editar nada (ni turnos, ni personas,
 *    ni opciones) y no trae las funciones experimentales. Sí recibe e importa planes, como la otra.
 *
 * Se decide al compilar (el sabor «receptora» de build.gradle.kts), no en los ajustes.
 */
val SOLO_RECEPTOR: Boolean = BuildConfig.SOLO_RECEPTOR

/**
 * true en un móvil receptor (la APK receptora, o uno al que un plan «solo mirar» dejó así): no
 * exporta ni comparte nada. Lo reparte MainActivity para no pasarlo pantalla por pantalla.
 */
val LocalReceptor = androidx.compose.runtime.compositionLocalOf { false }

/** false = al cambiar de persona no sale la pastilla «Hoy M» (Más → Apariencia y compartir). */
val LocalTurnoHoy = androidx.compose.runtime.compositionLocalOf { true }
