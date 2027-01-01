package br.passos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class WalkTest {
    private val p = Profile(70.0, 175, 30)

    @Test fun contadorSobreviveAReinicio() {
        val r = Reading(total = 5000, boot = 3)
        assertEquals(0, newSteps(Reading(), 9000, 3))
        assertEquals(40, newSteps(r, 5040, 3))
        assertEquals(120, newSteps(r, 120, 4))
        assertEquals(6000, newSteps(r, 6000, 4))
        assertEquals(24, plausible(5000, 1000))
        assertEquals(100, plausible(100, 60_000))
    }

    @Test fun caloriasPeloRitmo() {
        // Caminhada a 100 passos/min fica perto de 3 METs, como nos estudos CADENCE-Adults.
        assertTrue(vo2(100.0, p) / 3.5 in 2.8..3.8)
        assertTrue(vo2(130.0, p) / 3.5 in 4.8..6.6)
        assertTrue(vo2(100.0, p.copy(age = 70)) / 3.5 in 2.6..3.8)
        val slow = activeKcalPerMinute(70.0, p)
        val fast = activeKcalPerMinute(120.0, p)
        assertTrue(slow in 0.3..2.0 && fast > slow * 2)
        assertTrue(activeKcalPerMinute(100.0, p.copy(kg = 95.0)) > activeKcalPerMinute(100.0, p))
        for (kg in listOf(40.0, 70.0, 140.0)) for (cm in listOf(150, 175, 200)) for (age in listOf(12, 30, 90))
            for (c in 60..170 step 10) assertTrue(activeKcalPerMinute(c.toDouble(), Profile(kg, cm, age)) in 0.0..30.0)
    }

    @Test fun dezMilPassosDaoNumerosPossiveis() {
        val d = addSteps(WalkDay(), 8, 10_000, 100.0, p, 1.0)
        assertEquals(10_000.0, d.steps, 0.01)
        assertTrue(d.kcal in 200.0..400.0)
        assertTrue(d.meters in 6500.0..8000.0)
        assertEquals(6000.0, d.seconds, 0.1)
        assertEquals(10_000.0, d.hours[8], 0.01)
        val back = decodeDay(encodeDay(d.copy(ignored = 7)))
        assertEquals(d.kcal, back.kcal, 0.01)
        assertEquals(7, back.ignored)
        assertEquals(WalkDay(), decodeDay("lixo"))
    }

    @Test fun ritmoAcompanhaESeRecuperaDePausa() {
        var c = USUAL_CADENCE
        repeat(60) { c = nextCadence(c, 1, 500) }
        assertEquals(120.0, c, 1.0)
        assertEquals(USUAL_CADENCE, nextCadence(c, 1, 600_000), 0.0)
        assertEquals(110.0, nextCadence(90.0, 110, 60_000), 0.01)
    }

    @Test fun caminhadaLentaEmBlocosNaoViraRitmoComum() {
        var c = USUAL_CADENCE
        repeat(10) { c = nextCadence(c, 17, 20_000) }
        assertEquals(60.0, c, 0.1)
        assertEquals(USUAL_CADENCE, nextCadence(c, 2000, 3_600_000), 0.0)
    }

    @Test fun calibracaoFazMediaDasRodadas() {
        var c = addRound(Cal(), 100, 90)!!
        c = addRound(c, 500, 500)!!
        assertEquals(600.0 / 590, c.factor, 0.0001)
        assertEquals(2, c.rounds)
        assertNull(addRound(c, 200, 50))
        assertEquals(1.0, Cal().factor, 0.0)
    }

    @Test fun calibracaoESequencia() {
        assertEquals(100.0 / 95, calibration(100, 95)!!, 0.0001)
        assertNull(calibration(100, 40))
        assertNull(calibration(100, 0))
        assertEquals(2, streak(listOf(100.0, 9000.0, 8000.0, 10.0, 9000.0), 8000))
        assertEquals(1, streak(listOf(8000.0, 0.0), 8000))
        assertEquals(0, streak(emptyList(), 8000))
    }

    @Test fun calibracaoCorrigeORitmoDasCalorias() {
        // Dez minutos a 100 passos/min de verdade, com um sensor que conta 5% a mais.
        val real = addSteps(WalkDay(), 8, 1000, 100.0, p, 1.0)
        val fixed = addSteps(WalkDay(), 8, 1050, 105.0, p, 1000.0 / 1050)
        assertEquals(real.steps, fixed.steps, 0.01)
        assertEquals(real.kcal, fixed.kcal, 0.01)
        assertEquals(real.seconds, fixed.seconds, 0.01)
    }

    @Test fun passadaMedida() {
        assertEquals(0.8, measuredStride(100.0, 125, 1.0)!!, 0.0001)
        assertEquals(0.84, measuredStride(100.0, 125, 100.0 / 105)!!, 0.0001)
        assertNull(measuredStride(100.0, 20, 1.0))
        assertNull(measuredStride(100.0, 0, 1.0))
        assertEquals(800.0, addSteps(WalkDay(), 8, 1000, 100.0, p, 1.0, 0.8).meters, 0.01)
    }

    @Test fun loteDeUmMinutoLentoNaoViraRitmoComum() {
        var c = USUAL_CADENCE
        repeat(3) { c = nextCadence(c, 50, 61_000) }
        assertEquals(60.0, c, 0.1)
    }

    @Test fun minutosRapidosSoNoRitmoCerto() {
        val fast = addSteps(WalkDay(), 8, 1100, 110.0, p, 1.0)
        assertEquals(600.0, fast.brisk, 0.01)
        assertEquals(0.0, addSteps(WalkDay(), 8, 900, 90.0, p, 1.0).brisk, 0.0)
        // Sensor que conta a mais ve 103, mas o ritmo real e 98.
        assertEquals(0.0, addSteps(WalkDay(), 8, 1030, 103.0, p, 0.95).brisk, 0.0)
        assertEquals(fast, decodeDay(encodeDay(fast)).copy(kcal = fast.kcal, meters = fast.meters))
    }

    @Test fun historicoDaVersaoAnteriorContinuaValendo() {
        val old = encodeDay(addSteps(WalkDay(), 8, 1000, 110.0, p, 1.0)).substringBeforeLast(",")
        assertEquals(29, old.split(",").size)
        assertEquals(1000.0, decodeDay(old).steps, 0.01)
        assertEquals(1000.0, decodeDay(old).hours[8], 0.01)
        assertEquals(0.0, decodeDay(old).brisk, 0.0)
    }

    @Test fun passosRecuperadosFicamNoDiaCerto() {
        val z = ZoneId.of("America/Sao_Paulo")
        fun ms(s: String) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
        val d31 = LocalDate.parse("2026-12-31")
        val parts = splitByHour(1000, ms("2026-12-31T23:45:00"), ms("2027-01-01T00:05:00"), z)
        assertEquals(listOf(Slot(d31, 23, 750), Slot(d31.plusDays(1), 0, 250)), parts)
        for (n in listOf(1L, 20L, 777L)) for (h in listOf(1L, 7L, 30L))
            assertEquals(n, splitByHour(n, ms("2026-12-31T20:13:00"), ms("2026-12-31T20:13:00") + h * 3_600_000, z).sumOf { it.steps })
        // Leitura comum e buraco grande demais: tudo na hora atual.
        assertEquals(listOf(Slot(d31, 20, 5)), splitByHour(5, ms("2026-12-31T20:13:00"), ms("2026-12-31T20:13:00"), z))
        assertEquals(1, splitByHour(500, 0, ms("2026-12-31T20:13:00"), z).size)
    }

    @Test fun cadaMarcaRecebeASuaDica() {
        val generic = backgroundTip("motorola", "motorola")
        assertEquals(generic, backgroundTip("Google", "google"))
        val brands = listOf("Xiaomi" to "POCO", "samsung" to "samsung", "HUAWEI" to "HONOR", "realme" to "realme", "vivo" to "iQOO")
        val tips = brands.map { backgroundTip(it.first, it.second) }
        assertEquals(5, (tips.toSet() - generic).size)
        assertTrue("suspensos" in tips[1])
    }
}
