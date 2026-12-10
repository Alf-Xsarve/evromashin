package kg.euromashina.mobile.data

import java.util.Locale

data class CatalogPage(val items: List<CatalogItem>, val total: Int) {
    fun hasMore(shown: Int) = shown < total
}

/** All cached rows are indexed once; a search includes every folder, not just visible pages. */
class CatalogIndex(items: List<CatalogItem>) {
    private val sorted = items.distinctBy { it.id }.sortedWith(compareByDescending<CatalogItem> { it.isFolder }
        .thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    private val byId = sorted.associateBy { it.id }
    private val parents = sorted.associate { row ->
        row.id to row.parentId.takeIf { it != row.id && byId[it]?.isFolder == true }.orEmpty()
    }.toMutableMap()
    private val search = sorted.associate { row ->
        row.id to listOf(row.name, row.code, row.attribute("Артикул"), row.attribute("ИНН"),
            row.attribute("НаименованиеПолное"), row.attribute("КодПоОКПО")).joinToString(" ").lowercase(Locale.ROOT)
    }
    private val children: Map<String, List<CatalogItem>>
    val count: Int = sorted.count { !it.isFolder }

    init {
        // An inaccessible parent is shown at the root; break corrupt cycles deterministically.
        val visited = mutableSetOf<String>()
        for (row in sorted) {
            val path = linkedSetOf<String>()
            var id = row.id
            while (id.isNotBlank() && id !in visited && id !in path) {
                path += id
                id = parents[id].orEmpty()
            }
            if (id in path) {
                val cycle = path.toList().dropWhile { it != id }
                parents[cycle.min()] = ""
            }
            visited += path
        }
        children = sorted.groupBy { parents[it.id].orEmpty() }
    }

    fun path(folderId: String): List<CatalogItem> {
        val path = mutableListOf<CatalogItem>()
        val seen = mutableSetOf<String>()
        var id = folderId
        while (id.isNotBlank() && seen.add(id)) {
            val item = byId[id]?.takeIf { it.isFolder } ?: break
            path += item
            id = parents[id].orEmpty()
        }
        return path.asReversed()
    }

    fun page(folderId: String = "", query: String = "", limit: Int = 50): CatalogPage {
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        val rows = if (words.isEmpty()) children[folderId].orEmpty()
            else sorted.filter { row -> words.all { search.getValue(row.id).contains(it) } }
        return CatalogPage(rows.take(limit.coerceAtLeast(0)), rows.size)
    }
}
