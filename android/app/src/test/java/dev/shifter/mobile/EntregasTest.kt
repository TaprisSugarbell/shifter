package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Los planes se cuentan por meses, no por días: el de cada mes se manda el mes anterior. */
class EntregasTest {
    private val dia25 = LocalDate.of(2026, 12, 25)
    private val dia24 = LocalDate.of(2026, 12, 24)
    private val enero = YearMonth.of(2027, 1)

    /** Uno normal: seis planes pagados que empiezan por el de enero. */
    private fun seis(enviados: Set<String> = emptySet()) = Entrega(1, "2027-01", "2027-06", enviados)

    @Test fun `febrero avisa el 24 y los demas el 25`() {
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2027, 2)))
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2028, 2))) // también en año bisiesto
        assertEquals(25, Entregas.diaAviso(YearMonth.of(2027, 1)))
        assertTrue(Entregas.tocaHoy(LocalDate.of(2027, 2, 24)))
        assertTrue(!Entregas.tocaHoy(LocalDate.of(2027, 2, 23)))
    }

    @Test fun `lo que ya tocaba mandar cambia el dia del aviso`() {
        assertEquals(YearMonth.of(2026, 12), Entregas.ultimoQueTocaba(dia24))
        assertEquals(enero, Entregas.ultimoQueTocaba(dia25))
    }

    /** Seis planes desde enero son enero…junio, no «hasta el 25 de junio». */
    @Test fun `seis planes llegan hasta junio`() {
        val e = Entrega(1, "2027-01")
        assertEquals("2027-06", Entregas.conPlanes(e, 6))
        assertEquals(6, Entregas.total(seis()))
        assertEquals(6, Entregas.meses(seis(), enero).size)
        assertEquals("", Entregas.conPlanes(e, 0)) // cero planes = sin fecha
    }

    @Test fun `quedan los que faltan por delante`() {
        assertEquals(5, Entregas.quedan(seis(), dia25)) // ya tocaba el de enero: quedan febrero…junio
        assertEquals(6, Entregas.quedan(seis(), dia24))
        assertEquals(0, Entregas.quedan(seis(), LocalDate.of(2027, 6, 25)))
        assertNull(Entregas.quedan(Entrega(1, "2027-01"), dia25)) // sin fecha no se acaba
    }

    @Test fun `avisa del que toca y no antes`() {
        assertEquals(emptyList<YearMonth>(), Entregas.pendientes(seis(), dia24))
        assertEquals(listOf(enero), Entregas.pendientes(seis(), dia25))
        assertEquals(emptyList<YearMonth>(), Entregas.pendientes(seis(setOf("2027-01")), dia25))
    }

    /** Quien también quiere los meses de atrás: se apuntan todos y se van marcando. */
    @Test fun `los meses anteriores tambien se deben`() {
        val conAtraso = Entrega(1, "2026-10", "2027-06")
        assertEquals(
            listOf("2026-10", "2026-11", "2026-12", "2027-01"),
            Entregas.pendientes(conAtraso, dia25).map { it.toString() },
        )
        val aMedias = conAtraso.copy(enviados = setOf("2026-10", "2026-11"))
        assertEquals(listOf("2026-12", "2027-01"), Entregas.pendientes(aMedias, dia25).map { it.toString() })
        assertEquals(9, Entregas.total(conAtraso)) // octubre…junio
    }

    @Test fun `sin fecha se le debe el de cada mes`() {
        val siempre = Entrega(1, "2026-12")
        assertEquals(listOf("2026-12", "2027-01"), Entregas.pendientes(siempre, dia25).map { it.toString() })
        assertEquals(0, Entregas.total(siempre))
    }

    @Test fun `la lista dice a quien se le debe algo`() {
        val lista = listOf(seis(setOf("2027-01")), Entrega(2, "2027-01", "2027-03"))
        assertEquals(listOf(2), Entregas.pendientes(lista, dia25).map { it.personId })
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(lista, dia24))
    }

    @Test fun `a quien se le acabaron los planes no se le avisa`() {
        val acabado = Entrega(1, "2026-10", "2026-12", setOf("2026-10", "2026-11", "2026-12"))
        assertEquals(emptyList<YearMonth>(), Entregas.pendientes(acabado, dia25))
    }

    @Test fun `cuenta los mandados por año y en total`() {
        val e = Entrega(1, "2027-01", "2027-06", setOf("2026-11", "2026-12", "2027-01"))
        assertEquals(1, Entregas.mandados(e, 2027))
        assertEquals(2, Entregas.mandados(e, 2026)) // los de años pasados también cuentan
        assertEquals(0, Entregas.mandados(e, 2025))
        assertEquals(3, Entregas.mandados(e))
        assertEquals(5, Entregas.mandados(listOf(e, Entrega(2, "2027-01", "", setOf("2027-01", "2027-02")))))
        // marcar un mes de hace años no crea deuda: solo cuenta lo que entra en lo pagado
        assertEquals(listOf("2027-01"), Entregas.pendientes(Entrega(1, "2027-01", "2027-06", setOf("2025-03")), dia25).map { it.toString() })
    }

    @Test fun `marcar un mes de fuera estira lo pagado hasta el`() {
        val e = Entrega(1, "2027-01", "2027-06")
        val atras = Entregas.marcar(e, YearMonth.of(2026, 12))
        assertEquals("2026-12", atras.desde) // el que se apunta pasa a ser el primero
        assertEquals("2027-06", atras.hasta)
        assertEquals(7, Entregas.total(atras))
        assertEquals(emptyList<YearMonth>(), Entregas.pendientes(atras, dia24)) // diciembre ya está mandado
        val alante = Entregas.marcar(e, YearMonth.of(2027, 8))
        assertEquals("2027-08", alante.hasta)
        assertEquals("2027-01", alante.desde)
        // sin fecha de fin no hay nada que estirar por delante, y desmarcar no mueve el rango
        assertEquals("", Entregas.marcar(Entrega(1, "2027-01"), YearMonth.of(2030, 5)).hasta)
        assertEquals(e, Entregas.marcar(Entregas.marcar(e, YearMonth.of(2027, 2)), YearMonth.of(2027, 2)))
    }

    @Test fun `cubre solo lo pagado`() {
        val e = Entrega(1, "2027-01", "2027-06")
        assertTrue(Entregas.cubre(e, YearMonth.of(2027, 1)))
        assertTrue(Entregas.cubre(e, YearMonth.of(2027, 6)))
        assertTrue(!Entregas.cubre(e, YearMonth.of(2026, 12)))
        assertTrue(!Entregas.cubre(e, YearMonth.of(2027, 7)))
        assertTrue(Entregas.cubre(Entrega(1, "2027-01"), YearMonth.of(2030, 5))) // sin fecha no se acaba
    }

    /** Lo que guardaban la 1.57 y la 1.58: sin el primer mes, que entonces no existía. */
    @Test fun `las fichas viejas se arreglan al leerlas`() {
        val viejo = Entregas.decode("""[{"i":3,"h":"2027-06","e":"2026-12"},{"i":4,"h":"","e":""}]""")
        assertEquals(listOf("", ""), viejo.map { it.desde }) // así vienen: sin primer mes
        val arreglado = Entregas.alDia(viejo, dia25)
        assertEquals("2026-12", arreglado[0].desde) // el primero que se le mandó
        assertEquals("2027-01", arreglado[1].desde) // sin nada apuntado, el plan que toca ahora
        assertEquals(7, Entregas.total(arreglado[0])) // diciembre…junio, ya contables
        assertEquals(setOf("2026-12"), arreglado[0].enviados)
        // a las que ya tienen primer mes no se les toca nada
        val nueva = listOf(Entrega(5, "2027-03", "2027-08"))
        assertEquals(nueva, Entregas.alDia(nueva, dia25))
    }

    @Test fun `la lista se guarda y se vuelve a leer igual`() {
        val lista = listOf(seis(setOf("2027-01", "2027-02")), Entrega(3, "2027-01"))
        assertEquals(lista, Entregas.decode(Entregas.encode(lista)))
        assertEquals(emptyList<Entrega>(), Entregas.decode(""))
    }
}
