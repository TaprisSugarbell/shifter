package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Los planes se cuentan por meses, no por días: el de cada mes se manda el mes anterior. */
class EntregasTest {
    private val diciembre = YearMonth.of(2026, 12)

    @Test fun `febrero avisa el 24 y los demas el 25`() {
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2027, 2)))
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2028, 2))) // también en año bisiesto
        assertEquals(25, Entregas.diaAviso(YearMonth.of(2027, 1)))
        assertTrue(Entregas.tocaHoy(LocalDate.of(2027, 2, 24)))
        assertTrue(!Entregas.tocaHoy(LocalDate.of(2027, 2, 23)))
    }

    /** Seis planes comprados en diciembre son enero…junio, no «hasta el 25 de junio». */
    @Test fun `seis planes llegan hasta junio`() {
        val nueva = Entrega(1)
        val hasta = Entregas.alargar(nueva, diciembre, 6)
        assertEquals("2027-06", hasta)
        assertEquals(6, Entregas.quedan(Entrega(1, hasta), diciembre))
    }

    @Test fun `quedan los que faltan, y cero cuando ya recibio el ultimo`() {
        val e = Entrega(1, "2027-06")
        assertEquals(6, Entregas.quedan(e, diciembre))
        assertEquals(5, Entregas.quedan(e, YearMonth.of(2027, 1)))
        assertEquals(1, Entregas.quedan(e, YearMonth.of(2027, 5))) // en mayo se manda el de junio
        assertEquals(0, Entregas.quedan(e, YearMonth.of(2027, 6))) // el de julio ya no lo tiene pagado
        assertEquals(0, Entregas.quedan(e, YearMonth.of(2027, 9)))
        assertNull(Entregas.quedan(Entrega(1), diciembre)) // sin fecha no se acaba
    }

    @Test fun `renovar encadena con lo que ya tenia pagado`() {
        assertEquals("2027-12", Entregas.alargar(Entrega(1, "2027-06"), diciembre, 6))
        // a quien se le acabó hace meses se le cuenta desde el plan que toca ahora
        assertEquals("2027-06", Entregas.alargar(Entrega(1, "2026-10"), diciembre, 6))
        assertEquals("2027-01", Entregas.alargar(Entrega(1), diciembre, 1))
    }

    @Test fun `avisa desde el dia 25 y deja de avisar a quien ya se le mando`() {
        val lista = listOf(Entrega(1, "2027-06"), Entrega(2, "2027-02"))
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(lista, LocalDate.of(2026, 12, 24)))
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2026, 12, 25)).size)
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2026, 12, 31)).size)
        val unoHecho = listOf(lista[0].copy(enviado = "2026-12"), lista[1])
        assertEquals(listOf(2), Entregas.pendientes(unoHecho, LocalDate.of(2026, 12, 25)).map { it.personId })
    }

    @Test fun `a quien se le acabaron los planes no se le avisa`() {
        val acabado = listOf(Entrega(1, "2026-12")) // el último fue el de diciembre, mandado en noviembre
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(acabado, LocalDate.of(2026, 12, 25)))
        assertEquals(1, Entregas.pendientes(listOf(Entrega(1)), LocalDate.of(2026, 12, 25)).size)
    }

    @Test fun `la lista se guarda y se vuelve a leer igual`() {
        val lista = listOf(Entrega(9, "2027-06", "2026-12"), Entrega(3))
        assertEquals(lista, Entregas.decode(Entregas.encode(lista)))
        assertEquals(emptyList<Entrega>(), Entregas.decode(""))
    }
}
