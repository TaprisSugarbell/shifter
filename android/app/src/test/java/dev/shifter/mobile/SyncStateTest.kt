package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cuándo deja el móvil de avisar de la PC (1.50). Es lo que decide el color y el texto de abajo,
 * así que si se equivoca el usuario cree que ha perdido cambios o que ya están enviados.
 */
class SyncStateTest {
    private val dia = 24 * 60 * 60 * 1000L
    private fun ui(conn: Conn, hace: Long?, url: String = "http://pc:5050") =
        UiState(serverUrl = url, conn = conn, syncedAt = hace?.let { System.currentTimeMillis() - it }, pending = 5)

    @Test fun `a los tres dias sin PC el movil es el original`() {
        assertTrue(ui(Conn.Offline, 4 * dia).phoneIsMaster)
        assertEquals(4, ui(Conn.Offline, 4 * dia).daysOffline)
    }

    @Test fun `antes de tres dias sigue avisando`() {
        assertFalse(ui(Conn.Offline, 2 * dia).phoneIsMaster)
    }

    @Test fun `con la PC contestando nunca es el original`() {
        assertFalse(ui(Conn.Online, 9 * dia).phoneIsMaster)
        assertFalse(ui(Conn.Syncing, 9 * dia).phoneIsMaster)
    }

    @Test fun `sin PC puesta no aplica, y sin haber sincronizado nunca tampoco`() {
        assertFalse(ui(Conn.Offline, 9 * dia, url = "").phoneIsMaster)
        assertFalse(ui(Conn.Offline, null).phoneIsMaster) // recién instalada: no es el original de nada
    }
}
