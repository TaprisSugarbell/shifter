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
