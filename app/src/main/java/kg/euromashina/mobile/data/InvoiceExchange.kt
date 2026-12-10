package kg.euromashina.mobile.data

import org.json.JSONObject
import org.json.JSONArray
import java.math.BigDecimal
import java.math.RoundingMode

const val INVOICE_ENTITY = "Document_СчетНаОплатуПокупателю"
const val PRICES_ENTITY = "InformationRegister_ЦеныНоменклатуры"
val EXCHANGE_CATALOGS = listOf("Catalog_Организации", "Catalog_Склады", "Catalog_БанковскиеСчета", "Catalog_Валюты", "Catalog_СтавкиНДС", "Catalog_СтавкиНСП", "Catalog_ТипыЦенНоменклатуры")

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

data class LineAmounts(val sum: BigDecimal, val vat: BigDecimal, val salesTax: BigDecimal, val total: BigDecimal)
data class InvoiceAmounts(val vat: BigDecimal, val salesTax: BigDecimal, val total: BigDecimal)
private fun BigDecimal.roundMoney() = setScale(2, RoundingMode.HALF_UP)
fun lineAmounts(line: InvoiceLine, accounting: InvoiceAccounting, service: Boolean): LineAmounts {
    val amount = line.total
    val vatRate = parseDecimal(accounting.vatPercent) ?: BigDecimal.ZERO
    val salesRate = parseDecimal(if (service) accounting.servicePercent else accounting.goodsPercent) ?: BigDecimal.ZERO
    val divisor = if (accounting.pricesIncludeTax) BigDecimal(100) + vatRate + salesRate else BigDecimal(100)
    val vat = amount.multiply(vatRate).divide(divisor, 2, RoundingMode.HALF_UP)
    val sales = amount.multiply(salesRate).divide(divisor, 2, RoundingMode.HALF_UP)
    return LineAmounts(amount, vat, sales, if (accounting.pricesIncludeTax) amount else amount + vat + sales)
}
fun invoiceAmounts(invoice: Invoice): InvoiceAmounts {
    val amounts = invoice.lines.map { lineAmounts(it, invoice.accounting, false) } + invoice.services.map { lineAmounts(it, invoice.accounting, true) }
    return InvoiceAmounts(amounts.sumOf { it.vat }, amounts.sumOf { it.salesTax }, amounts.sumOf { it.total })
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
    ref(invoice.customer.id,"контрагент"); ref(a.organization,"организация"); ref(a.currency,"валюта KGS"); ref(a.bank,"банковский счёт"); ref(a.priceType,"тип цен из договора"); ref(a.vat,"ставка НДС")
    if (invoice.lines.isNotEmpty()) { ref(a.warehouse,"склад"); ref(a.goodsTax,"ставка НСП для деталей") }
    if (invoice.services.isNotEmpty()) ref(a.serviceTax,"ставка НСП для услуг")
    require(invoice.contract.attribute("Организация_Key").equals(a.organization,true) && invoice.contract.attribute("ТипЦен_Key").equals(a.priceType,true)) { "Организация и тип цен должны соответствовать договору" }
    for (value in listOf(a.vatPercent) + (if (invoice.lines.isNotEmpty()) listOf(a.goodsPercent) else emptyList()) + (if (invoice.services.isNotEmpty()) listOf(a.servicePercent) else emptyList())) {
        val percent = parseDecimal(value)
        require(percent != null && percent >= BigDecimal.ZERO && percent <= BigDecimal(100)) { "Укажите проценты НДС и НСП из настроек 1С" }
    }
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
    val a = invoice.accounting
    fun rows(lines: List<InvoiceLine>, service: Boolean) = JSONArray().apply {
        lines.forEachIndexed { index, line ->
            val totals = lineAmounts(line,a,service)
            put(JSONObject().put("LineNumber",index+1).put("Номенклатура_Key",line.item.id).put("Количество",line.quantity).put("Цена",line.price)
                .put("Сумма",totals.sum).put("СуммаНДС",totals.vat).put("СуммаНСП",totals.salesTax).put("Всего",totals.total)
                .put("СтавкаНСП_Key",if (service) a.serviceTax else a.goodsTax).put("ПроцентСкидкиНаценки",0).put("СуммаСкидки",0).apply {
                    if (service) put("ДополнительныеСведения",listOf(invoice.vehiclePlate,line.workDescription.ifBlank { line.item.name },
                        if (line.hourly) "${line.quantity.toPlainString()} ч × ${line.price.money()} KGS/ч" else "").filter { it.isNotBlank() }.joinToString("; "))
                })
        }
    }
    return JSONObject().put("Date",invoice.date).put("Posted",false).put("Организация_Key",a.organization).put("Склад_Key",a.warehouse.ifBlank { EMPTY_REF })
        .put("Контрагент_Key",invoice.customer.id).put("ДоговорКонтрагента_Key",invoice.contract!!.id).put("БанковскийСчет_Key",a.bank)
        .put("ВалютаДокумента_Key",a.currency).put("Курс",1).put("Кратность",1).put("СтавкаНДС_Key",a.vat)
        .put("СтавкаНСП_Key",a.goodsTax.ifBlank { EMPTY_REF }).put("СтавкаНСПУслуги_Key",a.serviceTax.ifBlank { EMPTY_REF })
        .put("БезналичныйРасчет",a.cashless).put("СуммаВключаетНалоги",a.pricesIncludeTax).put("МестоПоставки","КР")
        .put("ВыводитьДоговорВПФ",true).put("ВыводитьКомментарийВПФ",true).put("ТочностьЦены",2)
        .put("Комментарий",listOf(invoiceMarker(invoice),"Госномер: ${invoice.vehiclePlate}",invoice.repairDescription,invoice.comment).filter { it.isNotBlank() }.joinToString("\n"))
        .put("СуммаДокумента",invoice.total).put("Товары",rows(invoice.lines,false)).put("Услуги",rows(invoice.services,true))
}
