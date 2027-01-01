package br.passos

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalTime

fun duration(m: Int): String = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60}h"
    else -> "${m / 60}h${"%02d".format(m % 60)}"
}

/** Tela unica: anel da meta, graficos, dados da pessoa e ajustes. */
@SuppressLint("SetTextI18n", "UseSwitchCompatOrMaterialCode")
class MainActivity : Activity() {
    private val ink = Color.parseColor("#F7F2E9")
    private val soft = Color.parseColor("#AEB8CA")
    private val card = Color.parseColor("#1A2333")
    private val line = Color.parseColor("#2C384E")
    private val dark = Color.parseColor("#0E1420")
    private val amber = Color.parseColor("#FFB454")

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var steps: StepStore
    private var ring: RingView? = null
    private var walkText: TextView? = null

    private val tick = object : Runnable {
        override fun run() {
            updateSteps()
            main.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        steps = StepStore(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        StepService.ensure(this)
        StepService.setLive(true)
        render()
        main.postDelayed(tick, 1000L)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        StepService.setLive(false)
        super.onPause()
    }

    private fun render() {
        root.removeAllViews()
        ring = null
        walkText = null
        renderSteps()
    }

    private fun renderSteps() {
        root.addView(text("Passos", 26f, ink))
        if (StepService.sensor(this) == null) {
            root.addView(text("Este celular não tem o sensor de passos.", 16f, soft), spaced(12))
            return
        }
        val ready = steps.profile != null
        if (steps.enabled && !steps.allowed()) {
            root.addView(text("Falta a permissão de Atividade física. Toque para liberar.", 15f, amber).apply {
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { askSteps() }
            }, spaced(8))
        }
        if (steps.enabled && !batteryFree()) {
            root.addView(text("A economia de bateria pode parar a contagem em segundo plano. Toque para liberar.", 15f, amber).apply {
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { freeBattery() }
            }, spaced(8))
        }
        if (steps.enabled && ready) showWalk()
        else root.addView(text("Informe seus dados para calcular as calorias. Eles ficam só neste celular.", 15f, soft), spaced(8))

        card(16) { box ->
            box.addView(row("Peso", if (steps.kg > 0) "${number(steps.kg)} kg" else "Informar") {
                askNumber("Peso em kg", 20.0, 300.0) { steps.kg = it; render() }
            })
            divider(box)
            box.addView(row("Altura", if (steps.cm > 0) "${steps.cm} cm" else "Informar") {
                askNumber("Altura em centímetros", 100.0, 230.0) { steps.cm = it.toInt(); render() }
            })
            divider(box)
            box.addView(row("Idade", if (steps.age > 0) "${steps.age} anos" else "Informar") {
                askNumber("Idade", 10.0, 110.0) { steps.age = it.toInt(); render() }
            })
        }
        if (!steps.enabled) {
            root.addView(button("Começar a contar") {
                if (ready) askSteps() else toast("Preencha peso, altura e idade")
            }, spaced(12))
            return
        }

        card(12) { box ->
            box.addView(row("Meta diária", "${thousands(steps.goal)} passos") {
                askNumber("Passos por dia", 500.0, 50000.0) { steps.goal = it.toInt(); render() }
            })
            divider(box)
            box.addView(switchRow("Ignorar em carro e bicicleta", steps.skipVehicle, 17f) {
                steps.skipVehicle = it
                if (it) Motion.start(this) else Motion.stop(this)
            })
            divider(box)
            if (steps.calibrationStart >= 0) box.addView(row("Calibrando", "Já dei ${steps.calibrationTarget} passos") { endCalibration() })
            else {
                val c = steps.cal
                val value = if (c.rounds == 0) "Fazer" else "${percent(c.factor)} (${c.rounds} ${if (c.rounds == 1) "rodada" else "rodadas"})"
                box.addView(row("Calibrar", value) { startCalibration() })
            }
            divider(box)
            if (steps.strideStart >= 0) box.addView(row("Medindo passada", "Já andei ${steps.strideMeters} m") { endStride() })
            else {
                val auto = steps.profile?.let { strideByHeight(it) } ?: 0.0
                val value = if (steps.stride > 0) "${centimeters(steps.stride)} (medida)" else "${centimeters(auto)} (pela altura)"
                box.addView(row("Passada", value) { chooseStride() })
            }
        }
        card(12) { box ->
            box.addView(row("Segundo plano", if (batteryFree()) "Ver dicas" else "Liberar") {
                if (batteryFree()) showTip() else freeBattery()
            })
        }
        root.addView(button("Parar de contar") {
            steps.enabled = false
            StepService.stop(this)
            render()
        }, spaced(12))
        root.addView(text(
            "As calorias são só as gastas andando, sem o gasto do corpo em repouso. Calorias e distância são estimativas. " +
                "O celular precisa estar com você, de preferência no bolso. A contagem segue com o app fechado.", 14f, soft
        ), spaced(14))
    }

    private fun showWalk() {
        val today = LocalDate.now()
        ring = RingView(this).also {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230)).apply { topMargin = dp(12) })
        }
        walkText = text("", 16f, ink).apply { gravity = Gravity.CENTER }.also { root.addView(it, spaced(10)) }
        updateSteps()

        card(16) { box ->
            // Semana de segunda a domingo.
            val week = (0 until today.dayOfWeek.value).sumOf { steps.day(today.minusDays(it.toLong())).brisk } / 60
            val now = steps.day(today).brisk / 60
            box.addView(text("Minutos rápidos", 15f, soft).apply { setPadding(0, dp(14), 0, dp(6)) })
            box.addView(text("Hoje ${now.toInt()} min   ·   Semana ${week.toInt()} de $BRISK_WEEK_MINUTES min", 16f, ink))
            box.addView(ProgressView(this, (week / BRISK_WEEK_MINUTES).toFloat()),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10) })
            box.addView(text("Contam a partir de ${BRISK_CADENCE.toInt()} passos por minuto.", 14f, soft)
                .apply { setPadding(0, dp(10), 0, dp(14)) })
        }
        card(12) { box ->
            box.addView(text("Hoje, por hora", 15f, soft).apply { setPadding(0, dp(14), 0, dp(8)) })
            chart(box, BarsView(this, steps.day(today).hours, List(24) { if (it % 6 == 0) "$it" else "" }, LocalTime.now().hour))
        }
        card(12) { box ->
            val dates = (13 downTo 0).map { today.minusDays(it.toLong()) }
            val values = dates.map { steps.day(it).steps }
            val run = streak(values.reversed(), steps.goal)
            val label = if (run > 1) "Últimos 14 dias. Meta batida $run dias seguidos" else "Últimos 14 dias"
            box.addView(text(label, 15f, soft).apply { setPadding(0, dp(14), 0, dp(8)) })
            chart(box, BarsView(this, values, dates.map { "${it.dayOfMonth}" }, 13))
        }
    }

    private fun chart(box: LinearLayout, v: View) = box.addView(
        v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110)).apply { bottomMargin = dp(14) }
    )

    private fun updateSteps() {
        val view = ring ?: return
        val d = steps.day(LocalDate.now())
        view.show(d.steps.toInt(), steps.goal)
        val main = "${d.kcal.toInt()} kcal   ·   ${number(d.meters / 1000)} km   ·   ${duration((d.seconds / 60).toInt())}"
        val pace = steps.cadenceNow(System.currentTimeMillis())
            ?.let { "\nRitmo agora: ${Math.round(it)} passos/min" + if (it >= BRISK_CADENCE) ", rápido" else "" } ?: ""
        val riding = if (steps.inVehicle(System.currentTimeMillis())) "\nEm veículo ou bicicleta: passos não contam" else ""
        val skipped = if (d.ignored > 0) "\n${thousands(d.ignored)} passos falsos ignorados" else ""
        walkText?.text = main + pace + riding + skipped
    }

    private fun number(v: Double) = "%.1f".format(java.util.Locale("pt", "BR"), v)

    private fun percent(f: Double) = "%+.0f%%".format((f - 1) * 100)

    /** Pede a permissao (Android 10 ou mais novo) e liga a contagem. */
    private fun askSteps() {
        if (steps.allowed()) startSteps()
        else requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 5)
    }

    private fun startSteps() {
        steps.enabled = true
        StepService.ensure(this)
        render()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code != 5) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startSteps()
        else {
            toast("Em Permissões, libere Atividade física")
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun startCalibration() {
        val sizes = intArrayOf(100, 200, 500)
        val items = sizes.map { "Rodada de $it passos" } +
            (if (steps.cal.rounds > 0) listOf("Apagar calibração") else emptyList())
        AlertDialog.Builder(this).setTitle("Calibrar")
            .setItems(items.toTypedArray()) { _, i ->
                if (i < sizes.size) explainRound(sizes[i])
                else {
                    steps.cal = Cal()
                    render()
                }
            }.show()
    }

    private fun explainRound(target: Int) {
        AlertDialog.Builder(this).setTitle("Rodada de $target passos")
            .setMessage("Fique parado, toque em Começar e coloque o celular onde costuma levar. " +
                "Ande no seu ritmo normal contando exatamente $target passos, pare, espere 10 segundos e volte aqui.")
            .setPositiveButton("Começar") { _, _ ->
                steps.calibrationTarget = target
                steps.calibrationStart = steps.rawSum
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun endCalibration() {
        val target = steps.calibrationTarget
        val measured = steps.rawSum - steps.calibrationStart
        val new = addRound(steps.cal, target, measured)
        steps.calibrationStart = -1
        if (new != null) {
            steps.cal = new
            toast("O sensor contou $measured de $target. Ajuste médio: ${percent(new.factor)}")
        } else toast("O sensor contou $measured, muito longe de $target. Essa rodada não entrou")
        render()
    }

    private fun centimeters(m: Double) = "${Math.round(m * 100)} cm"

    private fun chooseStride() {
        val items = listOf("Medir andando") + (if (steps.stride > 0) listOf("Voltar ao cálculo pela altura") else emptyList())
        AlertDialog.Builder(this).setTitle("Tamanho da passada")
            .setItems(items.toTypedArray()) { _, i ->
                if (i == 0) askNumber("Quantos metros você vai andar?", 50.0, 5000.0) { explainStride(it.toInt()) }
                else {
                    steps.stride = 0.0
                    render()
                }
            }.show()
    }

    private fun explainStride(meters: Int) {
        AlertDialog.Builder(this).setTitle("Medir em $meters metros")
            .setMessage("Use um trecho que você sabe que tem $meters metros, como uma pista ou uma medida no mapa. " +
                "Fique no início, toque em Começar, guarde o celular e ande no seu ritmo normal. " +
                "No fim, pare, espere 10 segundos e volte aqui. Não precisa contar os passos.")
            .setPositiveButton("Começar") { _, _ ->
                steps.strideMeters = meters
                steps.strideStart = steps.rawSum
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun endStride() {
        val raw = steps.rawSum - steps.strideStart
        val s = measuredStride(steps.strideMeters.toDouble(), raw, steps.factor)
        steps.strideStart = -1
        if (s != null) {
            steps.stride = s
            toast("${Math.round(raw * steps.factor)} passos em ${steps.strideMeters} m: passada de ${centimeters(s)}")
        } else toast("O sensor contou $raw passos em ${steps.strideMeters} m, não parece certo. Tente de novo")
        render()
    }

    private fun askNumber(title: String, min: Double, max: Double, ok: (Double) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "${min.toInt()} a ${max.toInt()}"
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().replace(',', '.').toDoubleOrNull()
                if (n != null && n in min..max) ok(n) else toast("Use um número de ${min.toInt()} a ${max.toInt()}")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showTip() {
        AlertDialog.Builder(this).setTitle("Para não parar de contar")
            .setMessage("Nos ajustes do app, abra Bateria e escolha a opção sem restrições. " +
                "Se aparecer início automático ou atividade em segundo plano, deixe ligado. " +
                "Se o celular tiver uma lista de apps suspensos, tire o Passos dela." +
                "\n\nOs nomes mudam de um celular para outro. Não use \"Forçar parada\": " +
                "a contagem só volta quando você abrir o app.")
            .setPositiveButton("Ajustes do app") { _, _ ->
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun batteryFree() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun freeBattery() =
        open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (e: RuntimeException) {
            toast("Abra pelos ajustes do celular")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // --- pecas da tela ---

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun spaced(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    private fun card(top: Int, fill: (LinearLayout) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(card, 20)
            setPadding(dp(18), 0, dp(18), 0)
        }
        fill(box)
        root.addView(box, spaced(top))
    }

    private fun divider(box: LinearLayout) = box.addView(
        View(this).apply { background = shape(line, 0) },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    )

    /** Nome a esquerda, valor atual a direita; tocar abre a escolha. */
    private fun row(label: String, value: String, strong: Boolean = true, click: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        addView(text(label, 17f, ink))
        addView(text(value, 17f, if (strong) amber else soft).apply {
            gravity = Gravity.END
            setPadding(dp(16), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        setOnClickListener { click() }
    }

    private fun switchRow(label: String, on: Boolean, size: Float = 19f, change: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        textSize = size
        setTextColor(ink)
        minHeight = dp(58)
        isChecked = on
        setOnCheckedChangeListener { _, v -> change(v) }
    }

    private fun button(label: String, click: () -> Unit) = text(label, 17f, ink).apply {
        gravity = Gravity.CENTER
        minHeight = dp(54)
        background = shape(line, 27)
        setOnClickListener { click() }
    }
}
