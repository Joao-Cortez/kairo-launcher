package app.olauncher.guard

import android.app.TimePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import app.olauncher.R
import kotlin.concurrent.thread

/** Menu do bloqueio, em texto simples como o restante do Olauncher. */
class GuardFragment : Fragment() {

    companion object {
        const val ARG_REELS = "reels"
    }

    private lateinit var store: GuardStore
    private var list: LinearLayout? = null
    private var busy = false
    // O launcher volta à tela inicial quando a tela apaga; os diálogos saem junto.
    private val dialogs = mutableListOf<android.app.Dialog>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.fragment_guard, container, false) as ScrollView
        list = view.findViewById(R.id.guardList)
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = GuardStore(requireContext())
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroyView() {
        list = null
        dialogs.forEach { it.dismiss() }
        dialogs.clear()
        super.onDestroyView()
    }

    private fun row(text: String, large: Boolean = false, onClick: (() -> Unit)? = null) {
        val parent = list ?: return
        val pad = (10 * resources.displayMetrics.density).toInt()
        parent.addView(TextView(requireContext()).apply {
            setTextAppearance(if (large) R.style.TextLarge else R.style.TextSmall)
            this.text = text
            setPadding(pad, pad, pad, pad)
            if (onClick != null) setOnClickListener { onClick() }
        })
    }

    private fun render() {
        val parent = list ?: return
        val c = context ?: return
        parent.removeAllViews()
        val reels = arguments?.getBoolean(ARG_REELS) == true
        row(if (reels) "Reels" else getString(R.string.guard_title), large = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            row("Este bloqueio precisa do Android 10 ou mais novo.")
            return
        }
        if (busy) {
            row("Aguarde, testando o filtro…")
            return
        }
        if (reels) {
            if (Guard.canWriteSettings(c)) renderReels()
            else row("Falta preparar o celular pelo computador.")
            return
        }
        if (!Guard.isOwner(c) || !Guard.canWriteSettings(c)) {
            row("Falta preparar o celular pelo computador: tornar o Kairo Launcher administrador do aparelho.")
            return
        }
        if (store.active) renderActive() else renderInactive()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderInactive() {
        row("Desligado")
        row(scheduleText()) { chooseSchedule() }
        row("Filtro: ${store.dnsHost}") { chooseDns() }
        row("Apps de banco: ${store.trusted.size}") { chooseTrusted(needsCode = false) }
        row("Sites bloqueados por você: ${store.extraDomains.size}") { editDomains(locked = false) }
        row("Travar depuração USB: ${if (store.lockDebugging) "sim" else "não"}") {
            store.lockDebugging = !store.lockDebugging
            render()
        }
        row("Ligar bloqueio", large = true) { startActivation() }
        row("Remover o administrador deste app") {
            confirm("Remover o administrador? Para voltar a usar o bloqueio será preciso o computador.") {
                Guard.removeOwner(requireContext())
                render()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderActive() {
        val c = requireContext()
        row(if (Guard.filtering(store)) "Ligado" else "Ligado, fora do horário")
        row(scheduleText()) { askCode { chooseSchedule() } }
        if (!Guard.serviceEnabled(c)) row("Vigilância desligada: navegadores suspensos. Toque para religar.") {
            Guard.onLauncherResume(c)
            render()
        }
        row("Filtro: ${store.dnsHost}") { askCode { chooseDns() } }
        row("Apps de banco: ${store.trusted.size}") { chooseTrusted(needsCode = true) }
        row("Sites bloqueados por você: ${store.extraDomains.size}") { editDomains(locked = true) }
        row("Desligar com o código") {
            askCode {
                Guard.deactivate(requireContext())
                render()
            }
        }
        val remaining = GuardRules.remainingMs(store.removalRequestedAt, System.currentTimeMillis())
        when {
            remaining < 0 -> row("Perdi o código (esperar 48 horas)") {
                confirm("Pedir para desligar o bloqueio daqui a 48 horas?") {
                    store.removalRequestedAt = System.currentTimeMillis()
                    render()
                }
            }

            remaining > 0 -> row("Liberação em ${remaining / 3_600_000} h ${remaining / 60_000 % 60} min. Toque para cancelar.") {
                store.removalRequestedAt = 0
                render()
            }

            else -> {
                row("A espera terminou. Desligar agora.") {
                    Guard.deactivate(requireContext())
                    render()
                }
                row("Cancelar o pedido") {
                    store.removalRequestedAt = 0
                    render()
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun chooseDns() {
        val hosts = GuardStore.DNS_HOSTS.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setItems(hosts) { _, i ->
                if (!store.active) {
                    store.dnsHost = hosts[i]
                    render()
                } else inBackground("Esse filtro não respondeu. O anterior foi mantido.") { c ->
                    Guard.setDns(c, hosts[i])
                }
            }
            .let { dialogs.add(it.show()) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun inBackground(error: String, work: (android.content.Context) -> Boolean) {
        val c = requireContext().applicationContext
        busy = true
        render()
        thread {
            val ok = work(c)
            activity?.runOnUiThread {
                busy = false
                if (list == null) return@runOnUiThread
                render()
                if (!ok) message(error)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun startActivation() {
        val code = GuardRules.newCode()
        secure(
            AlertDialog.Builder(requireContext())
                .setTitle("Anote este código em papel")
                .setMessage("$code\n\nÉ a única forma de desligar na hora. Não tire foto nem salve no celular.")
                .setPositiveButton("Anotei") { _, _ ->
                    input("Digite o código que você anotou") { typed ->
                        if (GuardRules.normalizeCode(typed) != GuardRules.normalizeCode(code)) {
                            message("O código não confere. Nada foi ligado.")
                        } else inBackground("Não foi possível ligar. Confira a internet e tente de novo.") { c ->
                            Guard.activate(c, code)
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun chooseTrusted(needsCode: Boolean) {
        val c = requireContext()
        val pm = c.packageManager
        val browsers = Guard.browsers(c)
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL
        )
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            // Navegadores nunca podem pausar a vigilância.
            .filter { it.first != c.packageName && it.first !in browsers && it.first !in Guard.WATCHED_BROWSERS }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val before = store.trusted
        val checked = BooleanArray(apps.size) { apps[it].first in before }
        AlertDialog.Builder(c)
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val after = apps.indices.filter { checked[it] }.map { apps[it].first }.toSet()
                val save = {
                    store.trusted = after
                    render()
                }
                if (needsCode && (after - before).isNotEmpty()) askCode(save) else save()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    /** Com o bloqueio ligado ([locked]) só dá para acrescentar site, nunca tirar. */
    private fun editDomains(locked: Boolean) {
        val current = store.extraDomains.sorted()
        AlertDialog.Builder(requireContext())
            .setItems((listOf("+ Adicionar site") + current).toTypedArray()) { _, i ->
                if (i == 0) input("Endereço do site, por exemplo exemplo.com") { typed ->
                    val host = GuardRules.host(typed)
                    if (host == null) message("Endereço inválido.")
                    else {
                        store.extraDomains = store.extraDomains + host
                        render()
                    }
                } else if (locked) message("Para tirar um site, desligue o bloqueio primeiro.")
                else confirm("Tirar ${current[i - 1]} da lista?") {
                    store.extraDomains = store.extraDomains - current[i - 1]
                    render()
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun scheduleText(): String =
        if (store.scheduleStart < 0) "Horário: sempre"
        else "Horário: ${GuardRules.clock(store.scheduleStart)} às ${GuardRules.clock(store.scheduleEnd)}"

    private fun chooseSchedule() {
        AlertDialog.Builder(requireContext())
            .setItems(arrayOf("Sempre", "Escolher início e fim")) { _, i ->
                if (i == 0) setSchedule(-1, -1)
                else pickTime("Definir início", 22 * 60) { start ->
                    pickTime("Definir fim", 7 * 60) { end -> setSchedule(start, end) }
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun pickTime(title: String, initial: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(requireContext(), { _, h, m -> onPick(h * 60 + m) }, initial / 60, initial % 60, true).apply {
            // O seletor esconde o título: o botão diz qual horário está sendo escolhido.
            setButton(DialogInterface.BUTTON_POSITIVE, title, this)
            dialogs.add(this)
            show()
        }
    }

    private fun setSchedule(start: Int, end: Int) {
        store.scheduleStart = start
        store.scheduleEnd = end
        Guard.enforce(requireContext())
        render()
    }

    /** Com o bloqueio ligado, mudar os vídeos curtos pede o código. */
    private fun guarded(change: () -> Unit) {
        val apply = {
            change()
            Guard.enforce(requireContext())
            render()
        }
        if (store.active) askCode(apply) else apply()
    }

    private fun renderReels() {
        val modes = arrayOf("Desligado", "Bloquear tudo", "Limite por dia", "Por intervalo")
        row("Modo: ${modes[store.reelsMode.ordinal]}") {
            AlertDialog.Builder(requireContext())
                .setItems(modes) { _, i ->
                    val mode = ReelsMode.entries[i]
                    // Endurecer não pede código.
                    if (mode == ReelsMode.ALL) {
                        store.reelsMode = mode
                        store.reelsPauseUntil = 0
                        Guard.enforce(requireContext())
                        render()
                    } else guarded { store.reelsMode = mode }
                }
                .let { dialogs.add(it.show()) }
        }
        if (store.reelsMode == ReelsMode.LIMIT) {
            row("Limite: ${store.reelsLimitMin} min por dia") {
                minutes(listOf(5, 10, 15, 30, 45, 60, 90)) { guarded { store.reelsLimitMin = it } }
            }
        }
        if (store.reelsMode == ReelsMode.INTERVAL) {
            row("Pode assistir: ${store.reelsAllowMin} min") {
                minutes(listOf(1, 3, 5, 10, 15)) { guarded { store.reelsAllowMin = it } }
            }
            row("A cada: ${store.reelsEveryMin} min") {
                minutes(listOf(30, 60, 120, 180, 240)) { guarded { store.reelsEveryMin = it } }
            }
        }
        fun yes(value: Boolean) = if (value) "sim" else "não"
        row("Bloquear Stories também: ${yes(store.reelsStories)}") { guarded { store.reelsStories = !store.reelsStories } }
        row("Liberar vídeos recebidos no Instagram: ${yes(store.reelsDm)}") { guarded { store.reelsDm = !store.reelsDm } }
        row("Cronômetro na tela: ${yes(store.reelsTimer)}") {
            store.reelsTimer = !store.reelsTimer
            render()
        }
        if (store.reelsMode != ReelsMode.OFF) {
            val left = (store.reelsPauseUntil - System.currentTimeMillis()) / 1000
            if (left > 0) row("Em pausa por ${left / 60 + 1} min. Toque para retomar.") {
                store.reelsPauseUntil = 0
                render()
            } else row("Pausar 5 minutos") {
                guarded { store.reelsPauseUntil = System.currentTimeMillis() + 5 * 60_000 }
            }
        }
        val day = ReelsRules.day(System.currentTimeMillis())
        row("Hoje: ${store.usedOn(day) / 60} min · 7 dias: ${(0L..6L).sumOf { store.usedOn(day - it) } / 60} min")
    }

    private fun minutes(options: List<Int>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(requireContext())
            .setItems(options.map { "$it min" }.toTypedArray()) { _, i -> onPick(options[i]) }
            .let { dialogs.add(it.show()) }
    }

    private fun askCode(onOk: () -> Unit) = input("Código anotado no papel") { typed ->
        if (store.checkCode(typed)) onOk() else message("Código errado.")
    }

    private fun input(title: String, onOk: (String) -> Unit) {
        val field = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        secure(
            AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setView(field)
                .setPositiveButton(android.R.string.ok) { _, _ -> onOk(field.text.toString()) }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        )
    }

    // Impede captura de tela do código.
    private fun secure(dialog: AlertDialog) {
        dialog.window?.addFlags(
            WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        dialogs.add(dialog)
        dialog.show()
    }

    private fun confirm(text: String, onOk: () -> Unit) {
        AlertDialog.Builder(requireContext())
            .setMessage(text)
            .setPositiveButton(android.R.string.ok) { _, _ -> onOk() }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    private fun message(text: String) {
        dialogs.add(AlertDialog.Builder(requireContext()).setMessage(text).setPositiveButton(android.R.string.ok, null).show())
    }
}
