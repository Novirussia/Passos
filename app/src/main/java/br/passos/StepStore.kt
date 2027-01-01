package br.passos

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.time.LocalDate
import java.time.ZoneId

/** Tudo do pedometro fica so neste celular. */
class StepStore(private val c: Context) {
    private val p = c.getSharedPreferences("passos", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = p.getBoolean("enabled", false)
        set(v) = p.edit().putBoolean("enabled", v).apply()
    var skipVehicle: Boolean
        get() = p.getBoolean("skipVehicle", true)
        set(v) = p.edit().putBoolean("skipVehicle", v).apply()
    var speak: Boolean
        get() = p.getBoolean("speak", false)
        set(v) = p.edit().putBoolean("speak", v).apply()
    var goal: Int
        get() = p.getInt("goal", 8000)
        set(v) = p.edit().putInt("goal", v).apply()
    var kg: Double
        get() = p.getString("kg", null)?.toDoubleOrNull() ?: 0.0
        set(v) = p.edit().putString("kg", v.toString()).apply()
    var cm: Int
        get() = p.getInt("cm", 0)
        set(v) = p.edit().putInt("cm", v).apply()
    var age: Int
        get() = p.getInt("age", 0)
        set(v) = p.edit().putInt("age", v).apply()
    var factor: Double
        get() = p.getString("factor", null)?.toDoubleOrNull() ?: 1.0
        set(v) = p.edit().putString("factor", v.toString()).apply()

    /** Passos da rodada de calibracao em andamento. */
    var calibrationTarget: Int
        get() = p.getInt("calTarget", 100)
        set(v) = p.edit().putInt("calTarget", v).apply()

    var cal: Cal
        get() {
            val rounds = p.getInt("calRounds", 0)
            if (rounds > 0) return Cal(p.getInt("calReal", 0), p.getLong("calMeasured", 0), rounds)
            // Calibracao feita numa versao anterior vale como uma rodada de 100.
            return if (factor == 1.0) Cal() else Cal(100, Math.round(100 / factor), 1)
        }
        set(v) {
            p.edit().putInt("calReal", v.real).putLong("calMeasured", v.measured).putInt("calRounds", v.rounds).apply()
            factor = v.factor
        }

    /** Soma bruta do sensor desde a instalacao; base da calibracao. */
    val rawSum: Long get() = p.getLong("rawSum", 0)
    var calibrationStart: Long
        get() = p.getLong("calStart", -1)
        set(v) = p.edit().putLong("calStart", v).apply()

    /** Passada medida pela pessoa, em metros; 0 = calcular pela altura. */
    var stride: Double
        get() = p.getString("stride", null)?.toDoubleOrNull() ?: 0.0
        set(v) = p.edit().putString("stride", v.toString()).apply()
    var strideStart: Long
        get() = p.getLong("strideStart", -1)
        set(v) = p.edit().putLong("strideStart", v).apply()
    var strideMeters: Int
        get() = p.getInt("strideMeters", 100)
        set(v) = p.edit().putInt("strideMeters", v).apply()

    /** Medindo algo agora: o sensor passa a entregar cada passo na hora. */
    val measuring: Boolean get() = calibrationStart >= 0 || strideStart >= 0

    /** Momento em que entrou em veiculo ou bicicleta; 0 = nao esta. */
    var vehicleSince: Long
        get() = p.getLong("vehicle", 0)
        set(v) = p.edit().putLong("vehicle", v).apply()

    val profile: Profile? get() = if (kg > 0 && cm > 0 && age > 0) Profile(kg, cm, age) else null

    /** Se o aviso de saida se perder, o bloqueio expira sozinho em 3 horas. */
    fun inVehicle(now: Long) = skipVehicle && vehicleSince > 0 && now - vehicleSince in 0..3 * 3_600_000L

    fun allowed() = Build.VERSION.SDK_INT < 29 ||
        c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    fun day(d: LocalDate): WalkDay = decodeDay(p.getString("d$d", null))

    /** Ao desligar, os passos dados com a contagem parada nao entram depois. */
    fun forgetReading() = p.edit().putLong("total", -1).apply()

    /** Ultima vez em que o contador foi visto funcionando, mesmo sem passos novos. */
    fun markAlive(now: Long) = p.edit().putLong("alive", now).apply()

    /** Ritmo de agora, ja calibrado; null se nao houve passo nos ultimos segundos. */
    fun cadenceNow(now: Long): Double? =
        if (now - p.getLong("at", 0) !in 0..6_000L) null
        else p.getString("cadence", null)?.toDoubleOrNull()?.let { it * factor }

    /**
     * Recebe o total acumulado do sensor e soma so a diferenca ao dia certo.
     * [startedAt] vem preenchido na primeira leitura depois de o servico (re)comecar: os passos
     * desse buraco sao repartidos entre a ultima vez que o contador funcionou e esse momento.
     */
    fun record(total: Long, boot: Int, at: Long, startedAt: Long? = null, bootAt: Long = 0) {
        val user = profile ?: return
        val last = Reading(
            p.getLong("total", -1), p.getInt("boot", 0), p.getLong("at", 0),
            p.getString("cadence", null)?.toDoubleOrNull() ?: USUAL_CADENCE
        )
        val elapsed = at - last.at
        val n = plausible(newSteps(last, total, boot), elapsed)
        val cadence = nextCadence(last.cadence, n, elapsed)
        val e = p.edit().putLong("total", total).putInt("boot", boot).putLong("at", at)
            .putString("cadence", cadence.toString())
        if (n > 0) {
            e.putLong("rawSum", rawSum + n)
            val zone = ZoneId.systemDefault()
            val slots = if (startedAt != null && n >= 20) {
                val alive = maxOf(last.at, p.getLong("alive", 0))
                splitByHour(n, if (boot != last.boot) maxOf(alive, bootAt) else alive, minOf(at, startedAt), zone)
            } else splitByHour(n, at, at, zone)
            val riding = inVehicle(at)
            val length = if (stride > 0) stride else strideByHeight(user)
            for ((date, parts) in slots.groupBy { it.date }) {
                var d = day(date)
                for (s in parts) d = if (riding) d.copy(ignored = d.ignored + s.steps.toInt())
                else addSteps(d, s.hour, s.steps, cadence, user, factor, length)
                e.putString("d$date", encodeDay(d))
            }
        }
        e.apply()
    }
}
