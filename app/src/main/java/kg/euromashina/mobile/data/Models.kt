package kg.euromashina.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime
import java.util.UUID

const val CONTRACTS_ENTITY = "Catalog_ДоговорыКонтрагентов"

const val EMPTY_REF = "00000000-0000-0000-0000-000000000000"

enum class CatalogKind(val entity: String, val title: String, val singular: String) {
    PRODUCTS("Catalog_Номенклатура", "Номенклатура", "Товар"),
    CUSTOMERS("Catalog_Контрагенты", "Контрагенты", "Контрагент"),
}

data class CatalogItem(
    val id: String,
    val name: String,
    val code: String = "",
    val parentId: String = "",
    val isFolder: Boolean = false,
    val attributesJson: String = "{}",
) {
    fun attribute(name: String): String = runCatching { JSONObject(attributesJson).optString(name).takeUnless { it == "null" }.orEmpty() }.getOrDefault("")
    val isService: Boolean get() = attribute("Услуга").equals("true", ignoreCase = true)
    val subtitle: String get() = listOf(
        attribute("Артикул").takeIf { it.isNotBlank() }?.let { "Арт. $it" },
        attribute("ИНН").takeIf { it.isNotBlank() }?.let { "ИНН $it" },
        code.takeIf { it.isNotBlank() }?.let { "Код $it" },
    ).filterNotNull().joinToString(" · ")

    companion object {
        fun fromOData(row: JSONObject): CatalogItem = CatalogItem(
            row.getString("Ref_Key"), row.optString("Description").ifBlank { row.optString("Code", "Без названия") },
            row.optString("Code"), row.optString("Parent_Key").takeUnless { it == EMPTY_REF || it == "null" }.orEmpty(),
            row.optBoolean("IsFolder"), row.toString(),
        )
    }
}

data class InvoiceLine(
    val item: CatalogItem,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val workDescription: String = "",
    val hourly: Boolean = false,
    val quote: PriceQuote? = null,
) {
    val total: BigDecimal get() = quantity.multiply(price).setScale(2, RoundingMode.HALF_UP)
}

enum class InvoiceStatus(val label: String) {
    DRAFT("Черновик"), SENDING("Отправляется"), SENT("Отправлен"),
    ERROR("Ошибка"), UNCERTAIN("Нужна сверка с 1С"),
}

data class Invoice(
    val id: String = UUID.randomUUID().toString(),
    val date: String = LocalDateTime.now().withNano(0).toString(),
    val customer: CatalogItem,
    val lines: List<InvoiceLine>,
    val comment: String = "",
    val status: InvoiceStatus = InvoiceStatus.DRAFT,
    val remoteId: String = "",
    val message: String = "",
    val services: List<InvoiceLine> = emptyList(),
    val contract: CatalogItem? = null,
    val vehiclePlate: String = "",
    val repairDescription: String = "",
    val accounting: InvoiceAccounting = InvoiceAccounting(),
    val remoteNumber: String = "",
    val exchangePayload: String = "",
) {
    val subtotal: BigDecimal get() = (lines + services).fold(BigDecimal.ZERO) { sum, line -> sum + line.total }

    val total: BigDecimal get() = if (status in setOf(InvoiceStatus.SENT,InvoiceStatus.SENDING,InvoiceStatus.UNCERTAIN) && exchangePayload.isNotBlank())
        runCatching { JSONObject(exchangePayload).get("СуммаДокумента").toString().toBigDecimal() }.getOrDefault(subtotal) else subtotal

    fun validate() {
        require(customer.id.isNotBlank() && !customer.isFolder) { "Выберите контрагента, а не папку" }
        require(contract == null || (!contract.isFolder && contract.id.isNotBlank() && contract.attribute("Owner_Key").equals(customer.id, ignoreCase = true))) {
            "Выберите договор выбранного контрагента"
        }
        require(lines.isNotEmpty() || services.isNotEmpty()) { "Добавьте деталь или услугу" }
        require(lines.none { it.item.isService } && services.all { it.item.isService }) { "Разделите детали и услуги по признаку из 1С" }
        require((lines + services).all { it.item.id.isNotBlank() && !it.item.isFolder && it.quantity > BigDecimal.ZERO && it.price >= BigDecimal.ZERO }) {
            "Укажите деталь или услугу, количество больше нуля и неотрицательную цену"
        }
    }
}

object InvoiceJson {
    private fun item(item: CatalogItem) = JSONObject().put("id", item.id).put("name", item.name).put("code", item.code)
        .put("parentId", item.parentId).put("isFolder", item.isFolder).put("attributesJson", item.attributesJson)
    private fun item(json: JSONObject) = CatalogItem(json.getString("id"), json.getString("name"), json.optString("code"),
        json.optString("parentId"), json.optBoolean("isFolder"), json.optString("attributesJson", "{}"))

    fun encode(invoice: Invoice): String = JSONObject().apply {
        put("exchangePayload", invoice.exchangePayload)
        put("id", invoice.id); put("date", invoice.date); put("customer", item(invoice.customer))
        put("vehiclePlate", invoice.vehiclePlate); put("repairDescription", invoice.repairDescription)
        put("accounting", invoice.accounting.json()); put("remoteNumber", invoice.remoteNumber)
        put("comment", invoice.comment); put("status", invoice.status.name)
        invoice.contract?.let { put("contract", item(it)) }
        put("remoteId", invoice.remoteId); put("message", invoice.message)
        fun rows(values: List<InvoiceLine>) = JSONArray().apply {
            values.forEach { line ->
                put(JSONObject().put("item", item(line.item))
                    .put("quantity", line.quantity.toPlainString()).put("price", line.price.toPlainString())
                    .put("workDescription", line.workDescription).put("hourly", line.hourly).put("quote", line.quote?.json()))
            }
        }
        put("lines", rows(invoice.lines))
        put("services", rows(invoice.services))
    }.toString()

    fun decode(text: String): Invoice = JSONObject(text).let { json ->
        fun rows(name: String): List<InvoiceLine> {
            val values = json.optJSONArray(name) ?: JSONArray()
            return (0 until values.length()).map { index ->
                val row = values.getJSONObject(index)
                InvoiceLine(item(row.getJSONObject("item")), row.getString("quantity").toBigDecimal(), row.getString("price").toBigDecimal(),
                    row.optString("workDescription"), row.optBoolean("hourly"), row.optJSONObject("quote")?.let(PriceQuote::fromJson))
            }
        }
        val oldLines = rows("lines")
        val invoice = Invoice(
            id = json.getString("id"), date = json.getString("date"), customer = item(json.getJSONObject("customer")),
            lines = oldLines.filterNot { it.item.isService },
            services = rows("services") + oldLines.filter { it.item.isService },
            comment = json.optString("comment"), status = InvoiceStatus.valueOf(json.getString("status")),
            remoteId = json.optString("remoteId"), message = json.optString("message"),
            contract = json.optJSONObject("contract")?.let { item(it) },
            vehiclePlate = json.optString("vehiclePlate"), repairDescription = json.optString("repairDescription"),
            accounting = InvoiceAccounting.fromJson(json.optJSONObject("accounting") ?: JSONObject()),
            remoteNumber = json.optString("remoteNumber"),
            exchangePayload = json.optString("exchangePayload"),
        )
        if (!json.has("exchangePayload") && invoice.status in setOf(InvoiceStatus.SENT,InvoiceStatus.SENDING,InvoiceStatus.UNCERTAIN))
            invoice.copy(exchangePayload = legacyPayloadForMigration(invoice)) else invoice
    }
}

data class ConnectionSettings(val url: String = "", val username: String = "")

fun parseDecimal(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()
fun BigDecimal.money(): String = setScale(2, RoundingMode.HALF_UP).toPlainString()

/** Keep only matching entries and their ancestors, so service selection has no empty goods groups. */
fun invoiceCatalog(entries: List<CatalogItem>, services: Boolean): List<CatalogItem> {
    val byId = entries.associateBy { it.id }
    val keep = mutableSetOf<String>()
    entries.filter { !it.isFolder && it.isService == services }.forEach { item ->
        keep += item.id
        var parent = item.parentId
        val visited = mutableSetOf<String>()
        while (parent.isNotBlank() && visited.add(parent)) {
            val folder = byId[parent]?.takeIf { it.isFolder } ?: break
            keep += folder.id
            parent = folder.parentId
        }
    }
    return entries.filter { it.id in keep }
}

/** Buyers and all descendants; unrelated and orphaned records never enter the picker. */
fun buyersCatalog(entries: List<CatalogItem>): List<CatalogItem> = folderCatalog(entries, "Покупатели")

fun folderCatalog(entries: List<CatalogItem>, folderName: String): List<CatalogItem> {
    val children = entries.groupBy { it.parentId }
    val queue = java.util.ArrayDeque<String>()
    entries.filter { it.isFolder && it.name.trim().equals(folderName, ignoreCase = true) }.forEach { queue.add(it.id) }
    val included = mutableSetOf<String>()
    while (queue.isNotEmpty()) {
        val id = queue.removeFirst()
        if (!included.add(id)) continue
        children[id].orEmpty().forEach { queue.add(it.id) }
    }
    return entries.filter { it.id in included }.map { if (it.parentId !in included) it.copy(parentId = "") else it }
}
