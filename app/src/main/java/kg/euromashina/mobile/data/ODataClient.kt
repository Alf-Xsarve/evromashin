package kg.euromashina.mobile.data

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class ODataResponse(val status: Int, val body: String)

fun interface ODataTransport {
    fun get(target: URI, authorization: String?, accept: String): ODataResponse
    fun post(target: URI, authorization: String, body: String): ODataResponse = error("POST не поддерживается этим транспортом")
}

class UrlConnectionTransport : ODataTransport {
    override fun get(target: URI, authorization: String?, accept: String): ODataResponse = request(target, authorization, accept, null)
    override fun post(target: URI, authorization: String, body: String): ODataResponse = request(target, authorization, "application/json", body)
    private fun request(target: URI, authorization: String?, accept: String, payload: String?): ODataResponse {
        val connection = target.toURL().openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = if (payload == null) "GET" else "POST"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Cache-Control", "no-store")
            authorization?.let { connection.setRequestProperty("Authorization", it) }
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = payload.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = if (stream != null) stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder()
                val chunk = CharArray(8192)
                while (true) {
                    val count = reader.read(chunk)
                    if (count < 0) break
                    text.append(chunk, 0, count)
                    check(text.length <= 20_000_000) { "Ответ сервера превышает допустимый размер" }
                }
                text.toString()
            } else ""
            ODataResponse(status, body)
        } finally { connection.disconnect() }
    }
}

class ODataException(val status: Int, detail: String = "") : IOException((when (status) {
    401 -> "1С отклонила логин или пароль. Введите учётные данные заново"
    403 -> "У пользователя нет доступа к запрошенным данным OData"
    404 -> "OData или объект не найден. Проверьте публикацию"
    409 -> "Конфликт 1С. Проверьте совпадение версий сервера 1С и веб-модуля Apache"
    in 300..399 -> "Сервер перенаправляет запрос. Укажите конечный адрес публикации"
    else -> "Ошибка ответа 1С: HTTP $status"
}) + if (detail.isBlank()) "" else ": ${detail.take(600)}")

/** Session credentials are kept in memory. No automatic document POST retries. */
class ODataClient(
    settings: ConnectionSettings,
    password: String,
    allowDevelopmentHttp: Boolean = false,
    private val transport: ODataTransport = UrlConnectionTransport(),
) {
    val identity = AccountIdentity.create(settings, allowDevelopmentHttp)
    private val base = URI(identity.publication)
    private val authorization = "Basic " + Base64.getEncoder().encodeToString(
        "${identity.username}:$password".toByteArray(StandardCharsets.UTF_8),
    )
    private var cachedSchema: ODataSchema? = null

    fun metadata(refresh: Boolean = false): ODataSchema {
        if (!refresh) cachedSchema?.let { return it }
        return ODataSchema.parse(get("\$metadata", "application/xml")).also { cachedSchema = it }
    }

    fun authenticate(): ODataSchema {
        val schema = metadata(refresh = true)
        val entity = "Catalog_Номенклатура"
        require(entity in schema.fields) { "В OData не опубликована номенклатура. Настройте состав интерфейса" }
        val probe = "${encode(entity)}?\$format=json&\$top=0"
        // Public metadata alone does not prove that 1C checked this user's credentials.
        val anonymous = transport.get(target(probe), null, "application/json")
        if (anonymous.status in 200..299) error("Публикация разрешает доступ без проверки пользователя. Отключите вход с фиксированной учётной записью в настройках публикации 1С")
        if (anonymous.status != 401 && anonymous.status != 403) throw ODataException(anonymous.status)
        JSONObject(get(probe)).getJSONArray("value")
        return schema
    }

    fun catalog(entity: String, schema: ODataSchema, extraFilter: String = "", onProgress: (Int) -> Unit = {}): List<CatalogItem> {
        val fields = schema.fields[entity] ?: error("В OData не опубликован $entity")
        require(fields.containsAll(listOf("Ref_Key", "Description", "Code"))) { "Не подтверждены поля справочника $entity" }
        val filters = buildList {
            if (extraFilter.isNotBlank()) add("($extraFilter)")
            if ("DeletionMark" in fields) add("DeletionMark eq false")
        }
        val select = listOf("Ref_Key", "Description", "Code", "Parent_Key", "IsFolder", "Артикул", "ИНН", "НаименованиеПолное", "КодПоОКПО", "Услуга", "Owner_Key", "НомерДоговора", "ДатаДоговора", "Организация_Key", "ТипЦен_Key", "СтавкаНДС_Key", "СтавкаНСПТовары_Key", "СтавкаНСПУслуги_Key", "СуммаВключаетНалоги").filter { it in fields }
        val order = if ("IsFolder" in fields) "IsFolder desc,Description,Ref_Key" else "Description,Ref_Key"
        val result = linkedMapOf<String, CatalogItem>()
        var skip = 0
        var next: String? = null
        val visited = mutableSetOf<URI>()
        while (true) {
            val query = "\$format=json&\$select=${encode(select.joinToString(","))}&\$orderby=${encode(order)}&\$top=200&\$skip=$skip" +
                if (filters.isEmpty()) "" else "&\$filter=" + encode(filters.joinToString(" and "))
            val path = next ?: "${encode(entity)}?$query"
            check(visited.add(target(path))) { "Сервер повторяет страницу справочника" }
            val json = JSONObject(get(path))
            val rows = json.getJSONArray("value")
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val item = CatalogItem.fromOData(row)
                result[item.id] = item
            }
            onProgress(result.size)
            check(result.size <= 100_000) { "Справочник слишком большой для первой версии приложения" }
            next = listOf("odata.nextLink", "@odata.nextLink").firstNotNullOfOrNull { key ->
                if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
            }
            if (next == null && rows.length() < 200) break
            skip += rows.length()
            check(skip <= 100_000) { "Превышен предел загрузки справочника" }
        }
        return result.values.toList()
    }

    fun buyers(schema: ODataSchema, onProgress: (Int) -> Unit = {}): List<CatalogItem> = folderTree(CatalogKind.CUSTOMERS.entity, "Покупатели", schema, onProgress)

    fun folderTree(entity: String, folderName: String, schema: ODataSchema, onProgress: (Int) -> Unit = {}): List<CatalogItem> {
        require(schema.fields[entity].orEmpty().containsAll(listOf("Parent_Key", "IsFolder"))) {
            "Для загрузки покупателей опубликуйте Parent_Key и IsFolder контрагентов"
        }
        val roots = catalog(entity, schema, "IsFolder eq true and Description eq '${folderName.replace("'", "''")}'")
            .filter { it.isFolder && it.name.trim().equals(folderName, ignoreCase = true) }
        check(roots.isNotEmpty()) { "Папка «$folderName» не найдена или недоступна. Прежние справочники сохранены" }
        val result = roots.associateByTo(linkedMapOf()) { it.id }
        val visited = mutableSetOf<String>()
        var pending = roots.map { it.id }
        while (pending.isNotEmpty()) {
            val folders = pending.filter { visited.add(it) }
            pending = emptyList()
            folders.chunked(20).forEach { batch ->
                require(batch.all { GUID.matches(it) }) { "Некорректная ссылка на папку покупателей" }
                val filter = batch.joinToString(" or ") { "Parent_Key eq guid'$it'" }
                val rows = catalog(entity, schema, filter)
                check(rows.all { it.parentId in batch }) { "Сервер вернул контрагентов вне выбранной папки" }
                rows.forEach { result[it.id] = it }
                pending = pending + rows.filter { it.isFolder && it.id !in visited }.map { it.id }
                check(result.size <= 100_000) { "Слишком много покупателей" }
                onProgress(result.size)
            }
        }
        return folderCatalog(result.values.toList(), folderName)
    }

    fun contracts(customerId: String, schema: ODataSchema = metadata()): List<CatalogItem> {
        require(GUID.matches(customerId)) { "Некорректная ссылка на контрагента" }
        require("Owner_Key" in schema.fields[CONTRACTS_ENTITY].orEmpty()) {
            "Для выбора договора опубликуйте справочник договоров контрагентов и поле Owner_Key"
        }
        val rows = catalog(CONTRACTS_ENTITY, schema, "Owner_Key eq guid'$customerId'")
        check(rows.all { it.attribute("Owner_Key").equals(customerId, ignoreCase = true) }) {
            "Сервер вернул договор другого контрагента"
        }
        return rows.filter { !it.isFolder && !it.attribute("DeletionMark").equals("true", ignoreCase = true) }
    }

    fun references(entity: String, schema: ODataSchema = metadata()): List<CatalogItem> {
        require(entity in EXCHANGE_CATALOGS && entity in schema.fields) { "В OData не опубликован $entity" }
        val fields = schema.fields.getValue(entity)
        val select = listOf("Ref_Key","Description","Code","IsFolder","DeletionMark","Owner","Owner_Type","Owner_Key","PredefinedDataName","ВалютаЦены_Key","ЦенаВключаетНалоги").filter { it in fields }
        val rows = pagedRows(entity, select, if ("DeletionMark" in fields) "DeletionMark eq false" else "", "Description,Ref_Key")
        return rows.map(CatalogItem::fromOData).filter { !it.isFolder }
    }

    fun priceRows(schema: ODataSchema = metadata()): List<JSONObject> {
        require(PRICES_ENTITY in schema.fields) { "Опубликуйте регистр ЦеныНоменклатуры в OData" }
        val fields = listOf("Period","Организация_Key","ТипЦен_Key","Номенклатура_Key","Валюта_Key","Цена")
        require(schema.fields.getValue(PRICES_ENTITY).containsAll(fields)) { "Неполная схема регистра цен" }
        return pagedRows(PRICES_ENTITY,fields,"", "Period desc,Организация_Key,ТипЦен_Key,Номенклатура_Key")
    }

    private fun pagedRows(entity: String, select: List<String>, filter: String, order: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        var skip = 0
        var next: String? = null
        val visited = mutableSetOf<URI>()
        while (true) {
            val parameters = mapOf("\$format" to "json", "\$select" to select.joinToString(","), "\$filter" to filter, "\$orderby" to order, "\$top" to "200", "\$skip" to skip.toString()).filterValues { it.isNotBlank() }
            val query = parameters.entries.joinToString("&") { "${it.key}=${encode(it.value)}" }
            val path = next ?: "${encode(entity)}?$query"
            check(visited.add(target(path))) { "Сервер повторяет страницу $entity" }
            val page = JSONObject(get(path))
            val rows = page.getJSONArray("value")
            for (i in 0 until rows.length()) result += rows.getJSONObject(i)
            check(result.size <= 100_000) { "Слишком много записей $entity" }
            next = listOf("odata.nextLink","@odata.nextLink").firstNotNullOfOrNull { page.optString(it).takeUnless { value -> value.isBlank() || value == "null" } }
            if (next == null && rows.length() < 200) return result
            skip += rows.length()
        }
    }

    fun priceQuote(item: String, organization: String, priceType: String, date: String, currency: String): PriceQuote {
        require(listOf(item, organization, priceType, currency).all { GUID.matches(it) }) { "Выберите организацию, договор с типом цен и валюту" }
        val schema = metadata()
        require(PRICES_ENTITY in schema.fields) { "Опубликуйте ЦеныНоменклатуры в OData" }
        val day = java.time.LocalDate.parse(date.take(10)).toString()
        val rows = readRows(PRICES_ENTITY, mapOf("\$filter" to "Организация_Key eq guid'$organization' and ТипЦен_Key eq guid'$priceType' and Номенклатура_Key eq guid'$item' and Period le datetime'${day}T23:59:59'",
            "\$orderby" to "Period desc", "\$top" to "1"))
        check(rows.length() != 0) { "В регистре ЦеныНоменклатуры нет цены для этой организации, типа цен и даты" }
        val row = rows.getJSONObject(0)
        check(row.getString("Организация_Key").equals(organization,true) && row.getString("ТипЦен_Key").equals(priceType,true) && row.getString("Номенклатура_Key").equals(item,true) && row.getString("Period").take(10) <= day) { "1С вернула другую цену" }
        val sourceCurrency = row.getString("Валюта_Key")
        var rate = java.math.BigDecimal.ONE
        var multiple = java.math.BigDecimal.ONE
        if (!sourceCurrency.equals(currency,true)) {
            val currencies = references("Catalog_Валюты",schema)
            require(currencies.any { it.id.equals(currency,true) && it.code == "417" }) { "Пересчёт поддерживается только в KGS" }
            val rates = "InformationRegister_КурсыВалют"
            require(rates in schema.fields) { "Цена в другой валюте. Опубликуйте регистр КурсыВалют для пересчёта в сомы" }
            val values = readRows(rates,mapOf("\$filter" to "Валюта_Key eq guid'$sourceCurrency' and Period le datetime'${day}T23:59:59'", "\$orderby" to "Period desc", "\$top" to "1"))
            check(values.length() > 0) { "В 1С не задан курс валюты цены на дату счёта" }
            val exchange = values.getJSONObject(0)
            check(exchange.getString("Валюта_Key").equals(sourceCurrency,true) && exchange.getString("Period").take(10) <= day) { "1С вернула курс другой валюты или даты" }
            rate = exchange.get("Курс").toString().toBigDecimal()
            multiple = values.getJSONObject(0).get("Кратность").toString().toBigDecimal()
            require(rate > java.math.BigDecimal.ZERO && multiple > java.math.BigDecimal.ZERO)
        }
        val source = row.get("Цена").toString().toBigDecimal()
        require(source >= java.math.BigDecimal.ZERO) { "Отрицательная цена в регистре" }
        return PriceQuote(item,organization,priceType,row.getString("Period"),sourceCurrency,currency,source,
            source.multiply(rate).divide(multiple,2,java.math.RoundingMode.HALF_UP),rate,multiple,day)
    }

    fun findInvoice(marker: String): List<JSONObject> {
        require(Regex("^EMID-[0-9a-fA-F-]{36}$").matches(marker))
        val rows = readRows(INVOICE_ENTITY,mapOf("\$filter" to "substringof('$marker',Комментарий) eq true", "\$top" to "2"))
        return (0 until rows.length()).map { rows.getJSONObject(it) }.also { values ->
            check(values.all { it.optString("Комментарий").contains(marker) }) { "1С вернула неточное совпадение идентификатора счёта" }
        }
    }

    fun createInvoice(payload: JSONObject): JSONObject {
        val response = transport.post(target("${encode(INVOICE_ENTITY)}?\$format=json"), authorization, payload.toString())
        if (response.status !in 200..299) {
            val detail = runCatching { JSONObject(response.body).optJSONObject("odata.error")?.optJSONObject("message")?.optString("value").orEmpty() }.getOrDefault("")
            throw ODataException(response.status,detail)
        }
        return JSONObject(response.body)
    }

    fun record(collection: String, id: String, schema: ODataSchema = metadata()): JSONObject {
        require(collection in schema.fields && GUID.matches(id)) { "Некорректная ссылка на элемент" }
        val rows = readRows(collection, mapOf("\$top" to "1", "\$filter" to "Ref_Key eq guid'$id'"))
        if (rows.length() == 0) error("Элемент удалён или недоступен текущему пользователю")
        check(rows.getJSONObject(0).optString("Ref_Key").equals(id, ignoreCase = true)) { "Сервер вернул другой элемент справочника" }
        return rows.getJSONObject(0)
    }

    fun labels(collection: String, ids: List<String>, schema: ODataSchema = metadata()): Map<String, String> {
        require(collection in schema.fields && ids.size <= 20 && ids.all { GUID.matches(it) }) { "Некорректные ссылки" }
        if (ids.isEmpty()) return emptyMap()
        val select = listOf("Ref_Key", "Description", "Наименование", "НаименованиеПолное", "Presentation", "Number", "Date", "Code").filter { it in schema.fields.getValue(collection) }
        val rows = readRows(collection, mapOf("\$top" to ids.size.toString(), "\$select" to select.joinToString(","),
            "\$filter" to ids.joinToString(" or ") { "Ref_Key eq guid'$it'" }))
        return buildMap {
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val label = listOf("Description", "Наименование", "НаименованиеПолное", "Presentation").firstNotNullOfOrNull {
                    row.optString(it).takeIf { value -> !row.isNull(it) && value.isNotBlank() }
                } ?: row.optString("Number").takeIf { it.isNotBlank() }?.let { "№ $it · ${row.optString("Date").take(10)}" }
                    ?: row.optString("Code").takeIf { it.isNotBlank() }?.let { "Код $it" }
                if (label != null) put(row.getString("Ref_Key"), label)
            }
        }
    }

    private fun readRows(collection: String, parameters: Map<String, String>): org.json.JSONArray {
        val query = (mapOf("\$format" to "json") + parameters).entries.joinToString("&") { "${it.key}=${encode(it.value)}" }
        return JSONObject(get("${encode(collection)}?$query")).getJSONArray("value")
    }

    private fun target(path: String): URI = base.resolve(path).normalize().also { target ->
        require(target.scheme == base.scheme && target.host == base.host && target.port == base.port &&
            target.rawPath.startsWith(base.rawPath) && target.path.startsWith(base.path) &&
            !target.path.contains("..") && target.userInfo == null && target.fragment == null) {
            "Сервер вернул ссылку за пределами публикации OData"
        }
    }

    private fun get(path: String, accept: String = "application/json"): String {
        val response = transport.get(target(path), authorization, accept)
        if (response.status !in 200..299) throw ODataException(response.status)
        return response.body
    }

    companion object {
        val GUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        fun normalizeUrl(text: String, allowDevelopmentHttp: Boolean = false): URI {
            val input = URI(text.trim().trimEnd('/').removeSuffix("/\$metadata"))
            val developmentHttp = allowDevelopmentHttp && input.scheme == "http" &&
                input.host in setOf("10.11.12.138", "rdp.it-help.kg") && input.port == 85 &&
                input.path in listOf("/EM", "/EM/odata/standard.odata")
            require((input.scheme == "https" || developmentHttp) && !input.host.isNullOrBlank() && input.userInfo == null &&
                input.query == null && input.fragment == null) {
                "Укажите HTTPS-адрес без логина, пароля и параметров. В тестовой сборке также доступен локальный сервер Евромашин"
            }
            require(!input.path.orEmpty().contains("..")) { "Некорректный путь публикации" }
            val url = URI(input.scheme, null, input.host.lowercase(java.util.Locale.ROOT),
                if (input.scheme == "https" && input.port == 443) -1 else input.port, input.path, null, null).toASCIIString()
            return URI(if (input.path.endsWith("/odata/standard.odata")) "$url/" else "$url/odata/standard.odata/")
        }
        private fun encode(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }
}
