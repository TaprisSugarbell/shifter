package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** El aviso de mandar los planes: el 25 de cada mes, y el 24 en febrero. */
class EntregasTest {
    private val maria = Entrega("María", hasta = "2027-06-30", nota = "\$15 el semestre")
    private val ana = Entrega("Ana", hasta = "2027-12-31")

    @Test fun `febrero avisa el 24 y los demas el 25`() {
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2027, 2)))
        assertEquals(25, Entregas.diaAviso(YearMonth.of(2027, 1)))
        assertEquals(25, Entregas.diaAviso(YearMonth.of(2028, 2).minusMonths(1)))
        assertEquals(24, Entregas.diaAviso(YearMonth.of(2028, 2))) // también en año bisiesto
    }

    @Test fun `antes del dia no avisa y desde ese dia si`() {
        val lista = listOf(maria, ana)
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(lista, LocalDate.of(2027, 1, 24)))
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2027, 1, 25)).size)
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2027, 1, 31)).size) // sigue hasta fin de mes
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(lista, LocalDate.of(2027, 2, 23)))
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2027, 2, 24)).size)
    }

    @Test fun `quien ya tiene el suyo mandado no vuelve a salir ese mes`() {
        val lista = listOf(maria.copy(enviado = "2027-01"), ana)
        val quedan = Entregas.pendientes(lista, LocalDate.of(2027, 1, 25))
        assertEquals(listOf("Ana"), quedan.map { it.nombre })
        // y al mes siguiente vuelve a tocar
        assertEquals(2, Entregas.pendientes(lista, LocalDate.of(2027, 2, 24)).size)
    }

    @Test fun `a quien se le acabo lo pagado ya no se le avisa`() {
        val vieja = Entrega("Luis", hasta = "2026-12-31")
        assertEquals(emptyList<Entrega>(), Entregas.pendientes(listOf(vieja), LocalDate.of(2027, 1, 25)))
        // sin fecha se avisa siempre
        assertEquals(1, Entregas.pendientes(listOf(Entrega("Sin fecha")), LocalDate.of(2027, 1, 25)).size)
    }

    @Test fun `la lista se guarda y se vuelve a leer igual`() {
        val lista = listOf(maria.copy(enviado = "2027-01"), ana)
        assertEquals(lista, Entregas.decode(Entregas.encode(lista)))
        assertEquals(emptyList<Entrega>(), Entregas.decode("")) // la primera vez no hay nada guardado
    }
}
