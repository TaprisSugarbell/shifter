package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Interinatos (beta): rachas de días pintados, avisos de lo que falta y guardado en las opciones. */
class InterinatosTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(8, "Incapacidad", "I", 0xFF888888, null, null, false, "incapacidad", 8),
        Shift(9, "Vacación", "V", 0xFF888888, null, null, true, "vacacion", 9),
        Shift(5, "Asueto", "A", 0xFF888888, null, null, true, "asueto", 5),
        Shift(10, "No trabajado", "NT", 0xFF888888, null, null, true, "notrabajado", 10),
    )
    private var next = 1
    private fun a(pid: Int, date: String, shiftId: Int = 1) = Assignment(next++, pid, date, shiftId, "", null, null, false)

    private fun state(vararg extra: Assignment) = ShifterState(
        people = listOf(
            Person(1, "Yansy", "hermana", "", 0, false, false, 0),
            Person(2, "Angela", "", "", 0, true, false, 0),
            Person(3, "Chamba", "", "", 0, false, false, 0),
        ),
        shifts = shifts,
        // del 1 al 5 y del 8 al 10 de diciembre: dos rachas, porque los días 6 y 7 están sin pintar
        assignments = listOf(
            a(1, "2026-12-01"), a(1, "2026-12-02"), a(1, "2026-12-03"), a(1, "2026-12-04"), a(1, "2026-12-05"),
            a(1, "2026-12-08"), a(1, "2026-12-09"), a(1, "2026-12-10"),
        ) + extra,
        swaps = emptyList(),
        firstDayMonday = true,
    )

    @Test fun `las rachas de dias pintados son los interinatos que se proponen`() {
        assertEquals(listOf("2026-12-01" to "2026-12-05", "2026-12-08" to "2026-12-10"), Interinatos.runs(state(), 1))
    }

    @Test fun `una incapacidad en medio no corta la racha`() {
        val con = state(a(1, "2026-12-06", 8), a(1, "2026-12-07", 8))
        assertEquals(listOf("2026-12-01" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `los dias No trabajado cortan la racha y el asueto solo no cuenta`() {
        // el 6 y el 7 como «No trabajado» siguen cortando; el 11 solo con asueto no alarga nada
        val con = state(a(1, "2026-12-06", 10), a(1, "2026-12-07", 10), a(1, "2026-12-11", 5))
        assertEquals(listOf("2026-12-01" to "2026-12-05", "2026-12-08" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `un asueto en medio no corta la racha`() {
        // el 6 y el 7 solo con asueto (lo tiene todo el equipo): la racha pasa por encima
        val con = state(a(1, "2026-12-06", 5), a(1, "2026-12-07", 5))
        assertEquals(listOf("2026-12-01" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `un No trabajado dentro del interinato se avisa aparte`() {
        val con = state(a(1, "2026-12-06", 10), a(1, "2026-12-07", 10))
        val lista = listOf(Interinatos.Interinato("2026-12-01", "2026-12-10"))
        val avisos = Interinatos.issues(con, 1, lista)
        assertTrue(avisos.none { it is Interinatos.Issue.Falta })
        assertEquals(listOf("2026-12-06", "2026-12-07"), avisos.filterIsInstance<Interinatos.Issue.NoTrabajado>().single().days)
    }

    @Test fun `avisa de los dias que faltan por pintar y de los que quedan fuera`() {
        val lista = listOf(Interinatos.Interinato("2026-12-01", "2026-12-07"))
        val avisos = Interinatos.issues(state(), 1, lista)
        val falta = avisos.filterIsInstance<Interinatos.Issue.Falta>().single()
        assertEquals(listOf("2026-12-06", "2026-12-07"), falta.days)
        val fuera = avisos.filterIsInstance<Interinatos.Issue.Fuera>().single()
        assertEquals(listOf("2026-12-08", "2026-12-09", "2026-12-10"), fuera.days)
    }

    @Test fun `dos interinatos que se pisan se avisan`() {
        val lista = listOf(
            Interinatos.Interinato("2026-12-01", "2026-12-09"),
            Interinatos.Interinato("2026-12-05", "2026-12-10"),
        )
        assertTrue(Interinatos.issues(state(), 1, lista).any { it is Interinatos.Issue.Pisa })
    }

    @Test fun `se puede saber a quien se esta cubriendo`() {
        val con = state(a(2, "2026-12-02", 9), a(2, "2026-12-03", 9))
        val quienes = Interinatos.coverCandidates(con, 1, "2026-12-01", "2026-12-05")
        assertEquals(listOf(2), quienes.map { it.personId })
        assertEquals(2, quienes.first().days)
    }

    @Test fun `lo ya guardado no se vuelve a proponer`() {
        val lista = listOf(Interinatos.Interinato("2026-12-01", "2026-12-05"))
        assertEquals(listOf("2026-12-08" to "2026-12-10"), Interinatos.freeRuns(state(), 1, lista))
        // y un trozo ya ocupado parte la racha en lo que queda libre
        val medio = listOf(Interinatos.Interinato("2026-12-02", "2026-12-04"))
        assertEquals(
            listOf("2026-12-01" to "2026-12-01", "2026-12-05" to "2026-12-05", "2026-12-08" to "2026-12-10"),
            Interinatos.freeRuns(state(), 1, medio),
        )
    }

    @Test fun `un contrato no tiene fin y cubre lo que viene`() {
        val c = Interinatos.Interinato("2026-12-01", "", "contrato")
        assertTrue(Interinatos.covers(c, "2027-05-10"))
        assertEquals("indefinido", Interinatos.duration(c.start, c.end))
        assertTrue(Interinatos.freeRuns(state(), 1, listOf(c)).isEmpty())
        val raw = Interinatos.with(emptyMap(), 1, listOf(c))
        assertEquals(listOf(c), Interinatos.of(mapOf("interinatos" to raw), 1))
    }

    @Test fun `si tiene vacaciones se asume que no es interino`() {
        val con = state(a(1, "2026-12-03", 9))
        assertTrue(Interinatos.hasVacation(con, 1, "2026-12-01", "2026-12-05"))
        assertTrue(!Interinatos.hasVacation(con, 1, "2026-12-08", "2026-12-10"))
    }

    @Test fun `una racha sobre la vacacion de alguien se adivina como vacacion cubierta`() {
        val con = state(a(2, "2026-12-01", 9), a(2, "2026-12-02", 9), a(2, "2026-12-03", 9), a(2, "2026-12-04", 9))
        val g = Interinatos.guess(con, 1, "2026-12-01", "2026-12-05")
        assertEquals("vacacion", g.reason)
        assertEquals(2, g.coversId)
    }

    @Test fun `el recurso interno va primero aunque lleve menos dias`() {
        val settings = mapOf("interinatos" to Interinatos.with(
            Interinatos.with(
                mapOf("interinatos" to Interinatos.with(emptyMap(), 1, listOf(Interinatos.Interinato("2026-01-01", "2026-06-30")))),
                2, listOf(Interinatos.Interinato("2026-03-01", "2026-03-10")),
            ).let { mapOf("interinatos" to it) },
            3, listOf(Interinatos.Interinato("2026-02-01", "", "contrato")),
        ))
        val tabla = Interinatos.ranking(state(), settings, "2026-12-08")
        assertEquals(listOf(3, 1, 2), tabla.map { it.personId })
        assertTrue(tabla.first().internal)
        assertEquals(181, tabla[1].days) // Yansy, del 1 de enero al 30 de junio
        assertEquals(10, tabla[2].days)
    }

    @Test fun `a un interino no se le cubre`() {
        // Angela de vacación, pero con días «No trabajado»: es interina, así que no se propone
        val con = state(a(2, "2026-12-02", 9), a(2, "2026-12-03", 9), a(2, "2026-11-01", 10))
        assertEquals(emptyList<Int>(), Interinatos.coverCandidates(con, 1, "2026-12-01", "2026-12-05").map { it.personId })
        assertEquals(setOf(2), Interinatos.interinos(con))
        assertEquals(null, Interinatos.guess(con, 1, "2026-12-01", "2026-12-05").coversId)
    }

    @Test fun `los numeros del ano cuentan hasta hoy`() {
        val settings = mapOf("interinatos" to Interinatos.with(emptyMap(), 1, listOf(
            Interinatos.Interinato("2026-12-01", "2026-12-31"),
            Interinatos.Interinato("2025-11-01", "2025-11-10"),
        )))
        val r = Interinatos.summary(state(), settings, 1, "2026-01-01", "2026-12-31", "2026-12-08")
        assertEquals(8, r.dias)      // del 1 al 8, lo de mañana aún no ha pasado
        assertEquals(1, r.periodos)  // el de 2025 no sale en 2026
        assertEquals(8, r.pintados)  // los 8 días pintados de diciembre
        assertEquals(0, r.sinRegistrar)
        assertEquals(listOf(2026, 2025), Interinatos.years(state(), settings).filter { it >= 2025 })
    }

    @Test fun `el ranking se puede mirar solo de un ano`() {
        val settings = mapOf("interinatos" to Interinatos.with(emptyMap(), 1, listOf(
            Interinatos.Interinato("2025-01-01", "2025-12-31"),
            Interinatos.Interinato("2026-01-01", "2026-01-10"),
        )))
        assertEquals(10, Interinatos.ranking(state(), settings, "2026-12-08", "2026-01-01").single().days)
        assertEquals(375, Interinatos.ranking(state(), settings, "2026-12-08").single().days)
    }

    @Test fun `lo apuntado para el ano que viene se cuenta al mirar ese ano`() {
        val settings = mapOf("interinatos" to Interinatos.with(emptyMap(), 1, listOf(
            Interinatos.Interinato("2026-01-01", "2026-01-10"),
            Interinatos.Interinato("2027-01-01", "2027-03-31"),
        )))
        val hoy = "2026-12-08"
        assertEquals("2027-03-31", Interinatos.horizonte(settings, hoy))
        // mirando 2027: el tope es el último día registrado, así que los 90 días salen y hay ritmo
        val tope = minOf("2027-12-31", Interinatos.horizonte(settings, hoy))
        val eq = Interinatos.equidad(state(), settings, tope, "2027-01-01")
        assertEquals(90, eq.filas.single { it.personId == 1 }.days)
        assertTrue("el ritmo no puede salir en cero", eq.filas.single { it.personId == 1 }.rate > 0)
        // sin interinatos por delante, el tope sigue siendo hoy
        assertEquals(hoy, Interinatos.horizonte(mapOf("interinatos" to Interinatos.with(
            emptyMap(), 1, listOf(Interinatos.Interinato("2026-01-01", "2026-01-10")))), hoy))
    }

    @Test fun `la nota mezcla los dias con lo cobrado pero el ritmo no`() {
        // los dos hacen el mismo interinato, pero la 2 cobra el doble: mismo ritmo, y en la cola
        // le toca antes a la 1 porque la nota sí mira el dinero
        val uno = mapOf("interinatos" to Interinatos.with(
            emptyMap(), 1, listOf(Interinatos.Interinato("2026-06-01", "2026-08-31"))))
        val ints = Interinatos.with(uno, 2, listOf(Interinatos.Interinato("2026-06-01", "2026-08-31")))
        val fechas = Interinatos.days("2026-06-01", "2026-08-31")
        val st = ShifterState(
            people = listOf(Person(1, "Yansy", "", "", 0, false, false, 0), Person(2, "Angela", "", "", 0, true, false, 0)),
            shifts = shifts,
            assignments = fechas.flatMap { listOf(a(1, it), a(2, it)) },
            swaps = emptyList(),
            firstDayMonday = true,
            settings = mapOf("interinatos" to ints, "finance" to """{"people":{"1":{"base":500},"2":{"base":1000}}}"""),
        )
        val eq = Interinatos.equidad(st, st.settings, "2026-12-31", "2026-01-01")
        val f1 = eq.filas.single { it.personId == 1 }
        val f2 = eq.filas.single { it.personId == 2 }
        assertEquals("el mismo ritmo de días", f1.rate, f2.rate, 0.001)
        assertTrue("la 2 tiene que haber cobrado más", f2.pago > f1.pago)
        assertTrue("y por eso va por delante en la nota", eq.mezcla.getValue(1) < eq.mezcla.getValue(2))
        assertEquals(1, eq.siguiente)
    }

    @Test fun `los meses esperando con NT cuentan en el total pero no en un ano`() {
        // puso «No trabajado» en enero porque estuvo esperando y no le tocó: en el total ese mes
        // no se borra, pero al mirar 2026 se cuenta desde su primer interinato
        val settings = mapOf("interinatos" to Interinatos.with(
            emptyMap(), 1, listOf(Interinatos.Interinato("2026-07-01", "2026-07-30"))))
        val conNT = state(a(1, "2026-01-15", 10))
        val sin = Interinatos.ranking(state(), settings, "2026-12-31").single { it.personId == 1 }
        val con = Interinatos.ranking(conNT, settings, "2026-12-31").single { it.personId == 1 }
        assertEquals("los mismos días de interinato", sin.days, con.days)
        assertTrue("esperando desde enero son más meses", con.meses > sin.meses)
        assertTrue("y por eso el ritmo baja", con.rate < sin.rate)
        // mirando solo 2026 el NT de enero no alarga nada
        val anio = Interinatos.ranking(conNT, settings, "2026-12-31", "2026-01-01").single { it.personId == 1 }
        val anioSin = Interinatos.ranking(state(), settings, "2026-12-31", "2026-01-01").single { it.personId == 1 }
        assertEquals("en un año suelto el NT no cuenta", anioSin.rate, anio.rate, 0.001)
    }

    @Test fun `se guardan y se leen de las opciones`() {
        // guardado como «contrato» pero con fecha de fin: al leerlo es un interinato, que un
        // contrato no termina (así se arreglan solos los que se guardaron antes)
        val i = Interinatos.Interinato("2026-09-01", "2026-12-31", "contrato", "contrato", null, "", "4 meses")
        val raw = Interinatos.with(emptyMap(), 1, listOf(i))
        val leidos = Interinatos.of(mapOf("interinatos" to raw), 1)
        assertEquals(listOf(i.copy(kind = "interinato")), leidos)
        assertEquals("4 meses (122 días)", Interinatos.duration(i.start, i.end))
        // quitar todos borra a esa persona del JSON
        assertEquals("{}", Interinatos.with(mapOf("interinatos" to raw), 1, emptyList()))
    }
}
