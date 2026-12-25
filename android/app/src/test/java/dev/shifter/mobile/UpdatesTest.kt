package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comparar versiones a ojo falla en cuanto se llega a la 1.10: aquí se fija el orden. */
class UpdatesTest {
    @Test fun `una version mayor gana`() {
        assertTrue(Updates.isNewer("1.51", "1.50"))
        assertTrue(Updates.isNewer("v1.51", "1.50")) // las etiquetas de git llevan v
        assertTrue(Updates.isNewer("2.0", "1.99"))
        assertTrue(Updates.isNewer("1.10", "1.9")) // 1.10 es posterior a 1.9, aunque "1.10" < "1.9" en letras
    }

    /** El enlace tiene que acertar con el nombre exacto del archivo publicado en la release. */
    @Test fun `cada movil se descarga la APK que le toca`() {
        assertEquals(
            "https://github.com/TaprisSugarbell/shifter/releases/download/v1.51/Shifter-1.51.apk",
            Updates.download("1.51", receptor = false),
        )
        assertEquals(
            "https://github.com/TaprisSugarbell/shifter/releases/download/v1.51/Shifter-Receptor-1.51.apk",
            Updates.download("v1.51", receptor = true), // da igual que la etiqueta venga con v
        )
    }

    @Test fun `la misma o anterior no avisa`() {
        assertFalse(Updates.isNewer("1.50", "1.50"))
        assertFalse(Updates.isNewer("1.49", "1.50"))
        assertFalse(Updates.isNewer("1.50", "1.50-receptora")) // la receptora lleva sufijo y cuenta igual
    }
}
