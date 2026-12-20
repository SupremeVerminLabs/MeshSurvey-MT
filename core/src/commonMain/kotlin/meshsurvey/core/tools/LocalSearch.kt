package meshsurvey.core.tools

/**
 * One search across the things you named yourself (Astra 07, PR 2): site nicknames, node names and ids, saved sites and spots,
 * routes, survey days, equipment profiles, workspaces and incident bookmarks. Runs on the device only; nothing is sent. Every
 * hit carries the kind and id of the exact record it came from, so opening it goes back to that record.
 */
object LocalSearch {
    enum class Kind(val label: String) {
        ALIAS("Nickname"), NODE("Node"), SITE("Saved site"), SPOT("Spot"), ROUTE("Route"), DAY("Survey day"),
        EQUIPMENT("Equipment"), WORKSPACE("Workspace"), BOOKMARK("Incident bookmark"),
    }

    /** One searchable record. [terms] are the texts it can be found by (name, alias, id, notes...). */
    data class Item(val kind: Kind, val id: String, val title: String, val terms: List<String>, val subtitle: String? = null)

    data class Hit(val item: Item, val score: Int, val matched: String)

    private fun norm(s: String) = buildString {
        for (c in s.lowercase()) append(when (c) {
            'á', 'à', 'â', 'ä', 'ã', 'å' -> 'a'; 'é', 'è', 'ê', 'ë' -> 'e'; 'í', 'ì', 'î', 'ï' -> 'i'
            'ó', 'ò', 'ô', 'ö', 'õ' -> 'o'; 'ú', 'ù', 'û', 'ü' -> 'u'; 'ñ' -> 'n'; 'ç' -> 'c'
            else -> c
        })
    }

    /**
     * Items where every word of [query] appears in one of its terms. A term that starts with the word scores higher than one that
     * only contains it, and a whole-term match highest. Empty query: nothing.
     */
    fun search(items: List<Item>, query: String, limit: Int = 30): List<Hit> {
        val words = norm(query).split(' ', '\t', ',').map { it.trim().trimStart('!') }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return items.mapNotNull { item ->
            val terms = (item.terms + item.title).filter { it.isNotBlank() }.map { it to norm(it).trimStart('!') }
            var score = 0; var matched: String? = null
            for (w in words) {
                val best = terms.mapNotNull { (raw, t) ->
                    when {
                        t == w -> 3 to raw
                        t.startsWith(w) || t.split(' ', '-', '_', '·').any { it.startsWith(w) } -> 2 to raw
                        w in t -> 1 to raw
                        else -> null
                    }
                }.maxByOrNull { it.first } ?: return@mapNotNull null
                score += best.first; if (matched == null) matched = best.second
            }
            Hit(item, score, matched ?: item.title)
        }.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.item.kind.ordinal }.thenBy { it.item.title.lowercase() }).take(limit)
    }
}
