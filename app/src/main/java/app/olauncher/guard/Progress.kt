package app.olauncher.guard

import android.app.usage.UsageStatsManager
import android.content.Context
import java.util.Calendar

/** Sequência sem recaídas, metas, horários de risco e resumo da semana. */
object Progress {
    val GOALS = listOf(1, 3, 7, 14, 30, 60, 90, 180, 365)

    /** Dias inteiros desde [since]. */
    fun days(since: Long, now: Long): Int =
        if (since <= 0) 0 else (ReelsRules.day(now) - ReelsRules.day(since)).toInt().coerceAtLeast(0)

    fun nextGoal(days: Int): Int = GOALS.firstOrNull { it > days } ?: (days / 365 + 1) * 365

    /** As horas com mais tentativas, da maior para a menor. */
    fun riskHours(counts: List<Int>, top: Int = 3): List<Int> =
        counts.indices.filter { counts[it] > 0 }.sortedByDescending { counts[it] }.take(top)

    /** Minutos de tela em cada uma das duas últimas semanas (atual, anterior), ou null sem permissão. */
    private fun screenMinutes(c: Context): Pair<Long, Long>? {
        val manager = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day = 86_400_000L
        fun total(from: Long, to: Long) = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from, to)
            .orEmpty()
            // A consulta devolve também dias vizinhos: fica só o que começou dentro do período.
            .filter { it.packageName != c.packageName && it.firstTimeStamp >= from && it.firstTimeStamp < to }
            .sumOf { it.totalTimeInForeground } / 60_000
        val current = total(today - 6 * day, today + day)
        val previous = total(today - 13 * day, today - 6 * day)
        return if (current == 0L && previous == 0L) null else current to previous
    }

    fun summary(c: Context, store: GuardStore): String {
        val now = System.currentTimeMillis()
        val day = ReelsRules.day(now)
        fun week(offset: Long, value: (Long) -> Int) = (offset until offset + 7).sumOf { value(day - it) }
        fun line(title: String, value: (Long) -> Int) =
            "$title\nEsta semana: ${week(0, value)} · anterior: ${week(7, value)}"

        val days = days(store.cleanSince, now)
        val risk = riskHours((0..23).map(store::hourCount))
        val screen = screenMinutes(c)
        return listOf(
            "Sem recaída: $days dia(s) · recorde: ${maxOf(days, store.bestStreak)}\n" +
                "Próxima meta: ${nextGoal(days)} dias",
            if (risk.isEmpty()) "Horários de risco: ainda sem dados"
            else "Horários de risco: ${risk.joinToString(", ") { "${it}h" }}",
            line("Sites bloqueados") { store.count("sites", it) },
            line("Vídeos curtos interrompidos") { store.count("videos", it) },
            line("Minutos em vídeos curtos") { store.usedOn(it) / 60 },
            screen?.let { "Tempo de tela\nEsta semana: ${it.first / 60} h · anterior: ${it.second / 60} h" }
                ?: "Tempo de tela: sem permissão de uso ou sem dados",
        ).joinToString("\n\n")
    }
}
