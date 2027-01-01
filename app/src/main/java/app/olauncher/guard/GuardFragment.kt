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
import app.olauncher.MainActivity
import app.olauncher.R
import kotlin.concurrent.thread

/** Menu do bloqueio, em texto simples como o restante do Olauncher. */
class GuardFragment : Fragment() {

    companion object {
        const val ARG_REELS = "reels"
        const val ARG_ROUTINE = "routine"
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
        val routine = arguments?.getBoolean(ARG_ROUTINE) == true
        row(if (routine) "Rotina" else if (reels) "Reels" else getString(R.string.guard_title), large = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            row("Este bloqueio precisa do Android 10 ou mais novo.")
            return
        }
        if (busy) {
            row("Aguarde, testando o filtro…")
            return
        }
        if (routine) {
            renderRoutine()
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
        panicRow()
        row(scheduleText()) { chooseSchedule() }
        row("Apps bloqueados: ${store.blockedApps.size}") { chooseBlockedApps(locked = false) }
        row("Filtro: ${store.dnsHost}") { chooseDns() }
        row("Apps de banco: ${store.trusted.size}") { chooseTrusted(needsCode = false) }
        row("Sites bloqueados por você: ${store.extraDomains.size}") { editDomains(locked = false) }
        impulseRows(locked = false)
        row("Estatísticas") { showStats() }
        row("Travar depuração USB: ${if (store.lockDebugging) "sim" else "não"}") {
            store.lockDebugging = !store.lockDebugging
            render()
        }
        row("Ligar bloqueio", large = true) { startActivation() }
        if (!Guard.panicking(store) && !Guard.night(store)) row("Remover o administrador deste app") {
            confirm("Remover o administrador? Para voltar a usar o bloqueio será preciso o computador.") {
                Guard.removeOwner(requireContext())
                render()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun panicRow() {
        if (Guard.panicking(store)) {
            val left = (store.panicUntil - System.currentTimeMillis()) / 60_000 + 1
            row("Emergência ligada: faltam $left min", large = true)
        } else row("Botão de emergência", large = true) {
            val options = listOf(15, 30, 60)
            AlertDialog.Builder(requireContext())
                .setItems(options.map { "Bloquear por $it min" }.toTypedArray()) { _, i ->
                    confirm(
                        "Fechar os navegadores e os apps bloqueados por ${options[i]} min? " +
                            "Não dá para cancelar, nem com o código."
                    ) {
                        Guard.startPanic(requireContext(), options[i])
                        render()
                    }
                }
                .let { dialogs.add(it.show()) }
        }
    }

    /** Pausa, palavras, feeds, busca segura, motivo e alternativas. Com [locked] só endurece. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun impulseRows(locked: Boolean) {
        row("Pausa antes de abrir: ${store.pauseApps.size} apps") { choosePauseApps(locked) }
        row("Palavras bloqueadas por você: ${store.ownWords.size}") {
            editList("+ Adicionar palavra", "Palavra ou expressão", store.ownWords, locked) { store.ownWords = it }
        }
        row("Feeds bloqueados no navegador: ${store.feeds.size}") { chooseFeeds(locked) }
        val safe = store.dnsHost != "family.cloudflare-dns.com"
        row("Busca segura e YouTube restrito: ${if (safe) "sim, pelo filtro" else "não neste filtro"}") {
            message(
                "Com o bloqueio ligado, os filtros CleanBrowsing e AdGuard forçam a busca segura e o modo " +
                    "restrito do YouTube em todos os apps. O da Cloudflare não faz isso."
            )
        }
        row("Meu motivo: ${store.motive.ifBlank { "escrever" }}") {
            input("Por que você ligou o bloqueio?") {
                store.motive = it.trim()
                Guard.enforce(requireContext())
                render()
            }
        }
        row("Fazer no lugar: ${store.alternatives.size} ideias") {
            editList("+ Adicionar ideia", "Ex.: caminhar 10 minutos", store.alternatives, false) { store.alternatives = it }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderRoutine() {
        val owner = Guard.isOwner(requireContext())
        if (owner) {
            val on = store.nightStart >= 0
            row(
                "Horário de dormir: " + if (on) {
                    "${GuardRules.clock(store.nightStart)} às ${GuardRules.clock(store.nightEnd)}"
                } else "desligado"
            ) { changeNight { chooseNight() } }
            row("Manhã sem celular (1 h depois): ${yes(store.morningFree)}") {
                changeNight { store.morningFree = !store.morningFree }
            }
            row("Tela cinza nesse horário: ${yes(store.nightGray)}") { changeNight { store.nightGray = !store.nightGray } }
            row("Liberados além de telefone, mensagens e relógio: ${store.nightApps.size}") {
                changeNight { chooseApps(store.nightApps) { store.nightApps = it } }
            }
        } else row("O horário de dormir precisa do administrador (preparo pelo computador).")
        row("Lembrete de pausa: ${if (store.breakMin > 0) "a cada ${store.breakMin} min" else "não"}") {
            val options = listOf(0, 20, 30, 45, 60, 90)
            AlertDialog.Builder(requireContext())
                .setItems(options.map { if (it == 0) "Não avisar" else "A cada $it min" }.toTypedArray()) { _, i ->
                    store.breakMin = options[i]
                    Guard.enforce(requireContext())
                    render()
                }
                .let { dialogs.add(it.show()) }
        }
        row("Tarefas na tela inicial: ${store.tasks.size} de 3") { editTasks() }
        row("Frases do dia: ${store.phrases.size}") {
            editList("+ Adicionar frase", "Aparece na tela inicial", store.phrases, false) { store.phrases = it }
        }
        row("Apps de hábito: ${store.habits.size}") { chooseApps(store.habits) { store.habits = it } }
        row("Resumo da semana, sequência e metas") { message(Progress.summary(requireContext(), store)) }
        row("Exportar ajustes") { (activity as? MainActivity)?.exportSettings() }
        row("Restaurar ajustes") { (activity as? MainActivity)?.importSettings() }
        row("Apps bloqueados e fechados à noite já ficam sem notificações.")
    }

    private fun yes(value: Boolean) = if (value) "sim" else "não"

    /** Durante o horário de dormir só muda com o código; sem Bloqueio Geral, só fora do horário. */
    private fun changeNight(change: () -> Unit) {
        val apply = {
            change()
            Guard.enforce(requireContext())
            render()
        }
        if (!Guard.night(store)) apply()
        else if (store.active) askCode(apply)
        else message("Durante o horário de dormir não dá para mudar.")
    }

    private fun chooseNight() {
        AlertDialog.Builder(requireContext())
            .setItems(arrayOf("Desligado", "Escolher início e fim")) { _, i ->
                if (i == 0) setNight(-1, -1)
                else pickTime("Definir início", 22 * 60) { start ->
                    pickTime("Definir fim", 7 * 60) { end ->
                        if ((end - start + 1440) % 1440 !in 1..(22 * 60)) message("Escolha um intervalo de até 22 horas.")
                        else confirm(
                            "Das ${GuardRules.clock(start)} às ${GuardRules.clock(end)} só ficam telefone, " +
                                "mensagens, relógio e os liberados. Durante o horário não dá para desligar."
                        ) { setNight(start, end) }
                    }
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun setNight(start: Int, end: Int) {
        store.nightStart = start
        store.nightEnd = end
        Guard.enforce(requireContext())
        render()
    }

    private fun chooseApps(before: Set<String>, save: (Set<String>) -> Unit) {
        val apps = launchableApps()
        val checked = BooleanArray(apps.size) { apps[it].first in before }
        AlertDialog.Builder(requireContext())
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                save(apps.indices.filter { checked[it] }.map { apps[it].first }.toSet())
                Guard.enforce(requireContext())
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    private fun editTasks() {
        val current = store.tasks
        val add = if (current.size < 3) listOf("+ Adicionar tarefa") else emptyList()
        AlertDialog.Builder(requireContext())
            .setItems((add + current).toTypedArray()) { _, i ->
                if (i < add.size) input("Tarefa de hoje") { typed ->
                    if (typed.isNotBlank()) store.tasks = current + typed.trim()
                    render()
                } else {
                    store.tasks = current - current[i - add.size]
                    render()
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun editList(add: String, hint: String, items: Set<String>, locked: Boolean, save: (Set<String>) -> Unit) {
        val current = items.sorted()
        AlertDialog.Builder(requireContext())
            .setItems((listOf(add) + current).toTypedArray()) { _, i ->
                if (i == 0) input(hint) { typed ->
                    if (typed.isNotBlank()) save(items + typed.trim())
                    render()
                } else if (locked) message("Para tirar, desligue o bloqueio primeiro.")
                else confirm("Tirar \"${current[i - 1]}\" da lista?") {
                    save(items - current[i - 1])
                    render()
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun chooseFeeds(locked: Boolean) {
        val names = GuardRules.FEEDS.keys.toList()
        val before = store.feeds
        val checked = BooleanArray(names.size) { names[it] in before }
        AlertDialog.Builder(requireContext())
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val chosen = names.filterIndexed { i, _ -> checked[i] }.toSet()
                val refused = locked && !chosen.containsAll(before)
                store.feeds = if (locked) before + chosen else chosen
                render()
                if (refused) message("Para tirar um feed, desligue o bloqueio primeiro.")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    private fun choosePauseApps(locked: Boolean) {
        val apps = launchableApps()
        val before = store.pauseApps
        val checked = BooleanArray(apps.size) { apps[it].first in before }
        AlertDialog.Builder(requireContext())
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val chosen = apps.indices.filter { checked[it] }.map { apps[it].first }.toSet()
                val refused = locked && !chosen.containsAll(before)
                store.pauseApps = if (locked) before + chosen else chosen
                Guard.enforce(requireContext())
                render()
                if (refused) message("Para tirar um app, desligue o bloqueio primeiro.")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderActive() {
        val c = requireContext()
        row(if (Guard.filtering(store)) "Ligado" else "Ligado, fora do horário")
        panicRow()
        row(scheduleText()) { askCode { chooseSchedule() } }
        if (!Guard.serviceEnabled(c)) row("Vigilância desligada: navegadores suspensos. Toque para religar.") {
            Guard.onLauncherResume(c)
            render()
        }
        row("Apps bloqueados: ${store.blockedApps.size}") { chooseBlockedApps(locked = true) }
        row("Filtro: ${store.dnsHost}") { askCode { chooseDns() } }
        row("Apps de banco: ${store.trusted.size}") { chooseTrusted(needsCode = true) }
        row("Sites bloqueados por você: ${store.extraDomains.size}") { editDomains(locked = true) }
        impulseRows(locked = true)
        row("Estatísticas") { showStats() }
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
        newCodeOnPaper { code ->
            inBackground("Não foi possível ligar. Confira a internet e tente de novo.") { c ->
                Guard.activate(c, code)
            }
        }
    }

    /** Mostra um código novo e só segue depois que ele for digitado de volta. */
    private fun newCodeOnPaper(onConfirmed: (String) -> Unit) {
        val code = GuardRules.newCode()
        secure(
            AlertDialog.Builder(requireContext())
                .setTitle("Anote este código em papel")
                .setMessage("$code\n\nÉ a única forma de desligar na hora. Não tire foto nem salve no celular.")
                .setPositiveButton("Anotei") { _, _ ->
                    input("Digite o código que você anotou") { typed ->
                        if (GuardRules.normalizeCode(typed) != GuardRules.normalizeCode(code)) {
                            message("O código não confere. Nada foi ligado.")
                        } else onConfirmed(code)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun chooseTrusted(needsCode: Boolean) {
        val c = requireContext()
        val browsers = Guard.browsers(c)
        // Navegadores nunca podem pausar a vigilância.
        val apps = launchableApps().filter { it.first !in browsers && it.first !in Guard.WATCHED_BROWSERS }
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

    /** Apps suspensos durante o bloqueio. Com ele ligado ([locked]) só dá para acrescentar. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun chooseBlockedApps(locked: Boolean) {
        val c = requireContext()
        val apps = launchableApps().filter { it.first != "com.android.settings" }
        val before = store.blockedApps
        val checked = BooleanArray(apps.size) { apps[it].first in before }
        AlertDialog.Builder(c)
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val chosen = apps.indices.filter { checked[it] }.map { apps[it].first }.toSet()
                val refused = locked && !chosen.containsAll(before)
                store.blockedApps = if (locked) before + chosen else chosen
                Guard.enforce(requireContext())
                render()
                if (refused) message("Para tirar um app, desligue o bloqueio primeiro.")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .let { dialogs.add(it.show()) }
    }

    /** Pares (pacote, nome) dos apps que aparecem na lista, sem este. */
    private fun launchableApps(): List<Pair<String, String>> {
        val c = requireContext()
        val pm = c.packageManager
        return pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL
        )
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != c.packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }

    private fun showStats() {
        val day = ReelsRules.day(System.currentTimeMillis())
        fun week(value: (Long) -> Int) = (0L..6L).sumOf { value(day - it) }
        message(
            "Sites bloqueados\nHoje: ${store.count("sites", day)} · 7 dias: ${week { store.count("sites", it) }}\n\n" +
                "Vídeos curtos interrompidos\nHoje: ${store.count("videos", day)} · 7 dias: ${week { store.count("videos", it) }}\n\n" +
                "Tempo em vídeos curtos\nHoje: ${store.usedOn(day) / 60} min · 7 dias: ${week { store.usedOn(it) } / 60} min"
        )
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

    private fun periodText(p: Period) =
        "${GuardRules.daysText(p.days)}, " +
            if (p.start == p.end) "o dia todo" else "${GuardRules.clock(p.start)} às ${GuardRules.clock(p.end)}"

    private fun scheduleText(): String {
        val periods = store.periods
        return when (periods.size) {
            0 -> "Horário: sempre"
            1 -> "Horário: ${periodText(periods[0])}"
            else -> "Horário: ${periods.size} períodos"
        }
    }

    private fun chooseSchedule() {
        val periods = store.periods
        val items = listOf("+ Adicionar período", "Sempre (apagar os períodos)") +
            periods.map { "Tirar: ${periodText(it)}" }
        AlertDialog.Builder(requireContext())
            .setItems(items.toTypedArray()) { _, i ->
                when (i) {
                    0 -> pickDays { days ->
                        pickTime("Definir início", 22 * 60) { start ->
                            pickTime("Definir fim", 7 * 60) { end -> setSchedule(store.periods + Period(days, start, end)) }
                        }
                    }

                    1 -> setSchedule(emptyList())
                    else -> setSchedule(periods - periods[i - 2])
                }
            }
            .let { dialogs.add(it.show()) }
    }

    private fun pickDays(onPick: (Int) -> Unit) {
        val names = arrayOf("Domingo", "Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado")
        val checked = BooleanArray(7) { true }
        AlertDialog.Builder(requireContext())
            .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val days = (0..6).filter { checked[it] }.sumOf { 1 shl it }
                if (days == 0) message("Escolha pelo menos um dia.") else onPick(days)
            }
            .setNegativeButton(android.R.string.cancel, null)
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

    private fun setSchedule(periods: List<Period>) {
        store.periods = periods
        Guard.enforce(requireContext())
        render()
    }

    /** Com o bloqueio ligado ou os Reels protegidos, afrouxar pede o código. */
    private fun guarded(change: () -> Unit) {
        val apply = {
            change()
            Guard.enforce(requireContext())
            render()
        }
        if (store.active || store.reelsLocked) askCode(apply) else apply()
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
        renderReelsLock()
        row("Estatísticas") { showStats() }
    }

    private fun renderReelsLock() {
        if (!store.reelsLocked) {
            row("Proteger com código: não") { lockReels() }
            return
        }
        row("Proteger com código: sim") { askCode { unlockReels() } }
        val remaining = GuardRules.remainingMs(store.reelsRemovalAt, System.currentTimeMillis())
        when {
            remaining < 0 -> row("Perdi o código (esperar 48 horas)") {
                confirm("Pedir para tirar a proteção dos Reels daqui a 48 horas?") {
                    store.reelsRemovalAt = System.currentTimeMillis()
                    render()
                }
            }

            remaining > 0 -> row("Liberação em ${remaining / 3_600_000} h ${remaining / 60_000 % 60} min. Toque para cancelar.") {
                store.reelsRemovalAt = 0
                render()
            }

            else -> row("A espera terminou. Tirar a proteção.") { unlockReels() }
        }
    }

    private fun unlockReels() {
        store.reelsLocked = false
        store.reelsRemovalAt = 0
        render()
    }

    private fun lockReels() {
        val protect = {
            store.reelsRemovalAt = 0
            store.reelsLocked = true
            render()
        }
        // Com o Bloqueio Geral ligado já existe um código no papel.
        if (store.active) protect() else newCodeOnPaper { code ->
            store.setCode(code)
            protect()
        }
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
