package kg.euromashina.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ReferenceKey(val collection: String, val id: String)
data class DetailField(val key: String, val title: String, val value: String, val children: List<DetailField> = emptyList(), val reference: ReferenceKey? = null)

/** Produces a separate display tree; GUIDs in the original JSON are never replaced. */
object CatalogPresentation {
    private val titles = mapOf("Description" to "Наименование", "Code" to "Код", "DeletionMark" to "Пометка удаления",
        "IsFolder" to "Это группа", "Parent_Key" to "Группа", "LineNumber" to "Номер строки", "ЮрФизЛицо" to "Юридическое / физическое лицо",
        "КодПоОКПО" to "Код ОКПО", "ИНН" to "ИНН", "НаименованиеПолное" to "Полное наименование")

    fun outline(raw: JSONObject, collection: String, schema: ODataSchema): List<DetailField> {
        var nodes = 0
        fun title(key: String) = titles[key] ?: key.removeSuffix("_Key").replace(Regex("(?<=[а-яa-z])(?=[А-ЯA-Z])"), " ")
        fun fields(row: JSONObject, type: String, depth: Int): List<DetailField> {
            if (depth > 20) return listOf(DetailField("limit", "Вложенные данные", "Достигнут предел вложенности"))
            return row.keys().asSequence().filter { key ->
                key !in setOf("Ref_Key", "DataVersion", "Predefined", "PredefinedDataName") &&
                    !key.endsWith("_Type") && !key.endsWith("____Presentation") && !key.startsWith("odata.") && !key.contains('@') &&
                    (depth != 0 || key !in setOf("Description", "Code", "Parent_Key", "IsFolder"))
            }.take(300).map { key ->
                nodes++
                val value = row.opt(key)
                val propertyType = schema.propertyType(type, key)
                val children = when {
                    nodes > 2000 -> emptyList()
                    value is JSONObject -> fields(value, propertyType, depth + 1)
                    value is JSONArray -> (0 until minOf(value.length(), 200)).map { index ->
                        val child = value.opt(index)
                        if (child is JSONObject) DetailField("$key/$index", "Строка ${index + 1}", "", fields(child, propertyType, depth + 1))
                        else DetailField("$key/$index", "Строка ${index + 1}", scalar(child, propertyType))
                    }
                    else -> emptyList()
                }
                var reference: ReferenceKey? = null
                val text = if (value is String && ODataClient.GUID.matches(value) && value != EMPTY_REF &&
                    (key.endsWith("_Key") || row.has("${key}_Type"))) {
                    val name = key.removeSuffix("_Key")
                    val explicit = row.optString("${name}_Type").takeUnless { it.isBlank() || it == "null" }
                    val targetType = explicit?.let(schema::canonical) ?: schema.referenceType(type, key)
                    val set = targetType?.let(schema::collectionFor)
                    val presentation = row.optString("${name}____Presentation").takeUnless { it.isBlank() || it == "null" }
                    if (presentation != null) presentation else {
                        if (set != null) reference = ReferenceKey(set, value.lowercase(Locale.ROOT))
                        if (set == null) "Тип связанного объекта не опубликован" else "Название пока недоступно"
                    }
                } else if (value is JSONArray) "Строк: ${value.length()}" else if (value is JSONObject) "Реквизитов: ${children.size}"
                    else scalar(value, propertyType)
                DetailField(key, title(key), text, children, reference)
            }.toList()
        }
        return fields(raw, schema.sets[collection].orEmpty(), 0)
    }

    fun references(fields: List<DetailField>): Set<ReferenceKey> = buildSet {
        fun visit(rows: List<DetailField>) { rows.forEach { row -> row.reference?.let(::add); visit(row.children) } }
        visit(fields)
    }

    fun resolve(fields: List<DetailField>, labels: Map<ReferenceKey, String>): List<DetailField> = fields.map { field ->
        field.copy(value = field.reference?.let { labels[it] } ?: field.value, children = resolve(field.children, labels))
    }

    private fun scalar(value: Any?, type: String): String = when {
        value == null || value == JSONObject.NULL || value == "" || value == EMPTY_REF -> "Не указано"
        value is Boolean -> if (value) "Да" else "Нет"
        type == "Edm.DateTime" && value.toString().startsWith("0001-") -> "Не указано"
        type == "Edm.DateTime" -> runCatching {
            LocalDateTime.parse(value.toString().removeSuffix("Z")).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
        }.getOrDefault(value.toString())
        else -> value.toString().take(10_000)
    }
}
