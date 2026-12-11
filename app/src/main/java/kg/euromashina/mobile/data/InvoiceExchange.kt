package kg.euromashina.mobile.data

import org.json.JSONObject
import org.json.JSONArray
import java.math.BigDecimal

const val INVOICE_ENTITY = "Document_СчетНаОплатуПокупателю"
const val PRICES_ENTITY = "InformationRegister_ЦеныНоменклатуры"
val EXCHANGE_CATALOGS = listOf("Catalog_Организации", "Catalog_Склады", "Catalog_БанковскиеСчета", "Catalog_Валюты", "Catalog_ТипыЦенНоменклатуры")

data class InvoiceAccounting(
    val organization: String = "", val warehouse: String = "", val bank: String = "", val currency: String = "",
    val priceType: String = "", val vat: String = "", val goodsTax: String = "", val serviceTax: String = "",
    val vatPercent: String = "", val goodsPercent: String = "", val servicePercent: String = "",
    val pricesIncludeTax: Boolean = false, val cashless: Boolean = true,
) {
    fun json() = JSONObject().put("organization", organization).put("warehouse", warehouse).put("bank", bank).put("currency", currency)
        .put("priceType", priceType).put("vat", vat).put("goodsTax", goodsTax).put("serviceTax", serviceTax)
        .put("vatPercent", vatPercent).put("goodsPercent", goodsPercent).put("servicePercent", servicePercent)
        .put("pricesIncludeTax", pricesIncludeTax).put("cashless", cashless)
    companion object { fun fromJson(j: JSONObject) = InvoiceAccounting(j.optString("organization"), j.optString("warehouse"), j.optString("bank"), j.optString("currency"),
        j.optString("priceType"), j.optString("vat"), j.optString("goodsTax"), j.optString("serviceTax"), j.optString("vatPercent"), j.optString("goodsPercent"), j.optString("servicePercent"), j.optBoolean("pricesIncludeTax"), j.optBoolean("cashless", true)) }
}

data class PriceQuote(val item: String, val organization: String, val priceType: String, val period: String,
    val sourceCurrency: String, val documentCurrency: String, val sourcePrice: BigDecimal, val price: BigDecimal,
    val rate: BigDecimal = BigDecimal.ONE, val multiplicity: BigDecimal = BigDecimal.ONE, val asOfDate: String = period.take(10)) {
    fun json() = JSONObject().put("item",item).put("organization",organization).put("priceType",priceType).put("period",period)
        .put("sourceCurrency",sourceCurrency).put("documentCurrency",documentCurrency).put("sourcePrice",sourcePrice.toPlainString())
        .put("price",price.toPlainString()).put("rate",rate.toPlainString()).put("multiplicity",multiplicity.toPlainString()).put("asOfDate",asOfDate)
    companion object { fun fromJson(j: JSONObject) = PriceQuote(j.getString("item"),j.getString("organization"),j.getString("priceType"),j.getString("period"),
        j.getString("sourceCurrency"),j.getString("documentCurrency"),j.getString("sourcePrice").toBigDecimal(),j.getString("price").toBigDecimal(),
        j.optString("rate","1").toBigDecimal(),j.optString("multiplicity","1").toBigDecimal(),j.optString("asOfDate",j.getString("period").take(10))) }
}

fun invoiceMarker(invoice: Invoice) = "EMID-${invoice.id}"
fun validateForSending(invoice: Invoice) {
    invoice.validate()
    java.time.LocalDateTime.parse(invoice.date)
    require(ODataClient.GUID.matches(invoice.id)) { "Некорректный идентификатор счёта" }
    require(invoice.contract != null && ODataClient.GUID.matches(invoice.contract.id)) { "Выберите договор" }
    require(invoice.vehiclePlate.isNotBlank() && invoice.repairDescription.isNotBlank()) { "Заполните госномер и описание ремонта" }
    val a = invoice.accounting
    fun ref(value: String, label: String) { require(ODataClient.GUID.matches(value) && value != EMPTY_REF) { "Выберите: $label" } }
    ref(invoice.customer.id,"контрагент"); ref(a.organization,"организация"); ref(a.currency,"валюта KGS"); ref(a.bank,"банковский счёт"); ref(a.priceType,"тип цен из договора")
    if (invoice.lines.isNotEmpty()) ref(a.warehouse,"склад")
    require(invoice.contract.attribute("Организация_Key").equals(a.organization,true) && invoice.contract.attribute("ТипЦен_Key").equals(a.priceType,true)) { "Организация и тип цен должны соответствовать договору" }
    (invoice.lines + invoice.services).forEach { line ->
        ref(line.item.id,"номенклатура")
        val q = line.quote
        require(q != null && q.item.equals(line.item.id,true) && q.organization.equals(a.organization,true) && q.priceType.equals(a.priceType,true)
            && q.documentCurrency.equals(a.currency,true) && q.price.compareTo(line.price) == 0 && q.period.take(10) <= invoice.date.take(10) && q.asOfDate == invoice.date.take(10)) { "Обновите цену позиции «${line.item.name}» из регистра 1С" }
        require(line.quantity.scale() <= 3 && line.price.scale() <= 2) { "Количество: до 3 знаков, цена: до 2 знаков после запятой" }
    }
}
fun invoicePayload(invoice: Invoice): JSONObject {
    validateForSending(invoice)
    return buildInvoicePayload(invoice)
}

private fun buildInvoicePayload(invoice: Invoice): JSONObject {
    val a = invoice.accounting
    fun rows(lines: List<InvoiceLine>, service: Boolean) = JSONArray().apply {
        lines.forEachIndexed { index, line ->
            put(JSONObject().put("LineNumber",index+1).put("Номенклатура_Key",line.item.id).put("Количество",line.quantity).put("Цена",line.price)
                .put("Сумма",line.total).put("СуммаНДС",0).put("СуммаНСП",0).put("Всего",line.total)
                .put("СтавкаНСП_Key",EMPTY_REF).put("ПроцентСкидкиНаценки",0).put("СуммаСкидки",0).apply {
                    if (service) put("ДополнительныеСведения",listOf(invoice.vehiclePlate,line.workDescription.ifBlank { line.item.name },
                        if (line.hourly) "${line.quantity.toPlainString()} ч × ${line.price.money()} KGS/ч" else "").filter { it.isNotBlank() }.joinToString("; "))
                })
        }
    }
    return JSONObject().put("Date",invoice.date).put("Posted",false).put("Организация_Key",a.organization).put("Склад_Key",a.warehouse.ifBlank { EMPTY_REF })
        .put("Контрагент_Key",invoice.customer.id).put("ДоговорКонтрагента_Key",invoice.contract?.id ?: EMPTY_REF).put("БанковскийСчет_Key",a.bank)
        .put("ВалютаДокумента_Key",a.currency).put("Курс",1).put("Кратность",1).put("СтавкаНДС_Key",EMPTY_REF)
        .put("СтавкаНСП_Key",EMPTY_REF).put("СтавкаНСПУслуги_Key",EMPTY_REF)
        .put("БезналичныйРасчет",a.cashless).put("СуммаВключаетНалоги",false).put("МестоПоставки","КР")
        .put("ВыводитьДоговорВПФ",true).put("ВыводитьКомментарийВПФ",true).put("ТочностьЦены",2)
        .put("Комментарий",listOf(invoiceMarker(invoice),"Госномер: ${invoice.vehiclePlate}",invoice.repairDescription,invoice.comment).filter { it.isNotBlank() }.joinToString("\n"))
        .put("СуммаДокумента",invoice.subtotal).put("Товары",rows(invoice.lines,false)).put("Услуги",rows(invoice.services,true))
}

/** Freeze the old wire representation only when reading an already attempted 0.7 document.
 * New drafts and all new POSTs never use the legacy tax calculation. */
internal fun legacyPayloadForMigration(invoice: Invoice): String {
    val payload = buildInvoicePayload(invoice)
    val a = invoice.accounting
    var total = BigDecimal.ZERO
    listOf("Товары" to invoice.lines,"Услуги" to invoice.services).forEach { (section,lines) ->
        lines.forEachIndexed { index,line ->
            val vatRate = parseDecimal(a.vatPercent) ?: BigDecimal.ZERO
            val salesRate = parseDecimal(if(section == "Услуги") a.servicePercent else a.goodsPercent) ?: BigDecimal.ZERO
            val divisor = if(a.pricesIncludeTax) BigDecimal(100)+vatRate+salesRate else BigDecimal(100)
            val vat = line.total.multiply(vatRate).divide(divisor,2,java.math.RoundingMode.HALF_UP)
            val sales = line.total.multiply(salesRate).divide(divisor,2,java.math.RoundingMode.HALF_UP)
            val amount = if(a.pricesIncludeTax) line.total else line.total+vat+sales
            payload.getJSONArray(section).getJSONObject(index).put("СуммаНДС",vat).put("СуммаНСП",sales).put("Всего",amount)
                .put("СтавкаНСП_Key",if(section == "Услуги") a.serviceTax else a.goodsTax)
            total += amount
        }
    }
    return payload.put("СтавкаНДС_Key",a.vat).put("СтавкаНСП_Key",a.goodsTax.ifBlank { EMPTY_REF })
        .put("СтавкаНСПУслуги_Key",a.serviceTax.ifBlank { EMPTY_REF }).put("СуммаВключаетНалоги",a.pricesIncludeTax)
        .put("СуммаДокумента",total).toString()
}
