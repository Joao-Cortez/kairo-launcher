package app.olauncher.guard

import org.json.JSONArray
import org.json.JSONObject

/**
 * Exportar e restaurar ajustes. O arquivo nunca leva o código, o estado do bloqueio nem os apps
 * de banco, e restaurar só acrescenta às listas: não serve para afrouxar nada.
 */
object Backup {
    private const val VERSION = 1

    fun export(store: GuardStore): String = JSONObject().apply {
        put("kairo", VERSION)
        put("sites", JSONArray(store.extraDomains))
        put("apps", JSONArray(store.blockedApps))
        put("pausa", JSONArray(store.pauseApps))
        put("palavras", JSONArray(store.ownWords))
        put("feeds", JSONArray(store.feeds))
        put("motivo", store.motive)
        put("alternativas", JSONArray(store.alternatives))
        put("frases", JSONArray(store.phrases))
        put("tarefas", JSONArray(store.tasks))
        put("habitos", JSONArray(store.habits))
        put("horarios", GuardRules.encodePeriods(store.periods))
    }.toString(2)

    /**
     * Falso se o arquivo não é deste app. [free] é verdadeiro com o Bloqueio Geral desligado: só
     * então o horário do arquivo substitui o atual.
     */
    fun restore(store: GuardStore, text: String, free: Boolean): Boolean {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return false
        if (json.optInt("kairo") != VERSION) return false
        fun list(name: String): Set<String> {
            val array = json.optJSONArray(name) ?: return emptySet()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }.toSet()
        }
        store.extraDomains = store.extraDomains + list("sites").mapNotNull(GuardRules::host)
        store.blockedApps = store.blockedApps + list("apps")
        store.pauseApps = store.pauseApps + list("pausa")
        store.ownWords = store.ownWords + list("palavras")
        store.feeds = store.feeds + list("feeds").filter { it in GuardRules.FEEDS }
        store.alternatives = store.alternatives + list("alternativas")
        store.phrases = store.phrases + list("frases")
        store.habits = store.habits + list("habitos")
        store.tasks = (store.tasks + list("tarefas")).distinct().take(3)
        if (store.motive.isBlank()) store.motive = json.optString("motivo")
        if (free && json.has("horarios")) store.periods = GuardRules.decodePeriods(json.optString("horarios"))
        return true
    }
}
