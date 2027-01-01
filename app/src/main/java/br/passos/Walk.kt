package br.passos

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

// Contas do pedometro, sem Android, cobertas pelos testes.

data class Profile(val kg: Double, val cm: Int, val age: Int)

/** Totais de um dia. [ignored] sao passos descartados por estar em veiculo ou bicicleta. */
data class WalkDay(
    val steps: Double = 0.0,
    val kcal: Double = 0.0,
    val meters: Double = 0.0,
    val seconds: Double = 0.0,
    val ignored: Int = 0,
    val hours: List<Double> = List(24) { 0.0 },
    /** Segundos andando em ritmo rapido ([BRISK_CADENCE] ou mais). */
    val brisk: Double = 0.0,
)

/** Ultima leitura do contador do aparelho, que soma desde que o celular ligou. */
data class Reading(val total: Long = -1, val boot: Int = 0, val at: Long = 0, val cadence: Double = USUAL_CADENCE)

const val USUAL_CADENCE = 90.0

/** Marca pratica de esforco moderado em adultos (revisao no BJSM, 2018, PMID 29858465). */
const val BRISK_CADENCE = 100.0
const val BRISK_WEEK_MINUTES = 150
private const val MIN_CADENCE = 60.0
private const val MAX_CADENCE = 170.0

/** Passos desde a ultima leitura; depois de reiniciar o celular, o contador volta do zero. */
fun newSteps(last: Reading, total: Long, boot: Int): Long = when {
    last.total < 0 -> 0
    boot != last.boot || total < last.total -> total
    else -> total - last.total
}

/** Ninguem da mais de 4 passos por segundo: corta saltos absurdos do sensor. */
fun plausible(steps: Long, elapsedMs: Long): Long =
    if (elapsedMs <= 0) min(steps, 20) else min(steps, elapsedMs * 4 / 1000 + 20)

/** Ritmo suavizado em passos por minuto. Uma pausa longa recomeca do ritmo comum. */
fun nextCadence(previous: Double, steps: Long, elapsedMs: Long): Double {
    if (steps <= 0 || elapsedMs <= 0) return previous
    val raw = steps * 60_000.0 / elapsedMs
    // Poucos passos ou um buraco longo: o ritmo real nao da para saber, vale o comum.
    // Um bloco com varios passos em pouco tempo e caminhada lenta de verdade.
    if (elapsedMs > 10_000 && raw < MIN_CADENCE && (steps < 8 || elapsedMs !in 15_000L..75_000L)) return USUAL_CADENCE
    val weight = min(1.0, elapsedMs / 8000.0)
    return previous + weight * (raw.coerceIn(MIN_CADENCE, MAX_CADENCE) - previous)
}

/**
 * Consumo de oxigenio (mL/kg/min) pelo ritmo, idade, altura e IMC.
 * Equacao "Full-ht" de Moore et al., 2021 (PMC7896743), adultos de 21 a 84 anos.
 * Acima de 120 passos/min e uma extrapolacao.
 */
fun vo2(cadence: Double, p: Profile): Double {
    val c = cadence.coerceIn(MIN_CADENCE, MAX_CADENCE)
    val age = p.age.coerceIn(21, 84).toDouble()
    val m = p.cm / 100.0
    val bmi = (p.kg / (m * m)).coerceIn(15.0, 45.0)
    return -0.4367 + 1.430e-3 * c * c - 1.455e-3 * age * c - 9.012e-6 * bmi * c * c + 8.086e-4 * age * p.cm
}

/** Calorias por minuto acima do repouso (1 MET = 3,5 mL/kg/min; 5 kcal por litro de O2). */
fun activeKcalPerMinute(cadence: Double, p: Profile): Double = max(0.0, vo2(cadence, p) - 3.5) * p.kg * 5 / 1000

/** Passada media em metros quando a pessoa nao mediu a propria. */
fun strideByHeight(p: Profile): Double = p.cm / 100.0 * 0.414

/** Passada a partir de uma distancia conhecida; null se o resultado nao for possivel. */
fun measuredStride(meters: Double, rawSteps: Long, factor: Double): Double? =
    if (rawSteps <= 0) null else (meters / (rawSteps * factor)).takeIf { it in 0.3..1.3 }

/**
 * Soma passos ao dia. [factor] vem da calibracao e corrige tambem o ritmo: se o sensor conta
 * passos a mais, ele enxerga um ritmo mais rapido que o real. O tempo andando nao muda.
 */
fun addSteps(
    d: WalkDay, hour: Int, raw: Long, sensorCadence: Double, p: Profile, factor: Double,
    stride: Double = strideByHeight(p),
): WalkDay {
    val n = raw * factor
    val minutes = raw / sensorCadence
    val cadence = sensorCadence * factor
    return d.copy(
        steps = d.steps + n,
        kcal = d.kcal + minutes * activeKcalPerMinute(cadence, p),
        meters = d.meters + n * stride,
        seconds = d.seconds + minutes * 60,
        brisk = d.brisk + if (cadence >= BRISK_CADENCE) minutes * 60 else 0.0,
        hours = d.hours.mapIndexed { i, v -> if (i == hour) v + n else v },
    )
}

/** Fator de correcao; null quando a diferenca e grande demais para ser so erro do sensor. */
fun calibration(realSteps: Int, measured: Long): Double? =
    if (measured <= 0) null else (realSteps.toDouble() / measured).takeIf { it in 0.8..1.25 }

/** Soma das rodadas de calibracao: as maiores pesam mais na media. */
data class Cal(val real: Int = 0, val measured: Long = 0, val rounds: Int = 0) {
    val factor: Double get() = if (measured <= 0) 1.0 else real.toDouble() / measured
}

/** Junta uma rodada; null quando ela esta muito longe do esperado e nao deve contar. */
fun addRound(c: Cal, real: Int, measured: Long): Cal? =
    calibration(real, measured)?.let { Cal(c.real + real, c.measured + measured, c.rounds + 1) }

/** Parte dos passos que cabe a uma hora de um dia. */
data class Slot(val date: LocalDate, val hour: Int, val steps: Long)

/**
 * Passos recuperados depois de o sistema parar o app: reparte pelo tempo entre [from] e [to],
 * para que os de antes da meia-noite fiquem no dia certo. A soma e sempre igual a [steps].
 */
fun splitByHour(steps: Long, from: Long, to: Long, zone: ZoneId): List<Slot> {
    val end = Instant.ofEpochMilli(to).atZone(zone)
    if (from >= to || to - from > 3 * 86_400_000L) return listOf(Slot(end.toLocalDate(), end.hour, steps))
    val out = mutableListOf<Slot>()
    var given = 0L
    var t = Instant.ofEpochMilli(from).atZone(zone)
    while (true) {
        val next = t.truncatedTo(ChronoUnit.HOURS).plusHours(1)
        val stop = min(next.toInstant().toEpochMilli(), to)
        val upTo = if (stop >= to) steps else Math.round(steps * ((stop - from).toDouble() / (to - from)))
        if (upTo > given) out += Slot(t.toLocalDate(), t.hour, upTo - given)
        given = upTo
        if (stop >= to) return out
        t = next
    }
}

/** Dias seguidos batendo a meta. Hoje so entra depois de batida, mas nao quebra a sequencia. */
fun streak(stepsNewestFirst: List<Double>, goal: Int): Int {
    if (stepsNewestFirst.isEmpty()) return 0
    val past = stepsNewestFirst.drop(1).takeWhile { it >= goal }.size
    return past + if (stepsNewestFirst[0] >= goal) 1 else 0
}

fun encodeDay(d: WalkDay): String =
    (listOf(d.steps, d.kcal, d.meters, d.seconds, d.ignored.toDouble()) + d.hours + d.brisk).joinToString(",") { "%.2f".format(java.util.Locale.US, it) }

fun decodeDay(s: String?): WalkDay {
    val n = s.orEmpty().split(",").mapNotNull { it.toDoubleOrNull() }
    // Ate a 1.3 eram 29 campos, sem os minutos rapidos.
    return if (n.size !in 29..30) WalkDay()
    else WalkDay(n[0], n[1], n[2], n[3], n[4].toInt(), n.subList(5, 29), n.getOrElse(29) { 0.0 })
}
