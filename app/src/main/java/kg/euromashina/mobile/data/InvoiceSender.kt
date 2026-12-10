package kg.euromashina.mobile.data

import org.json.JSONObject
import java.io.IOException

/** A persisted SENDING state is never automatically POSTed again. */
class InvoiceSender(private val client: ODataClient, private val save: (Invoice) -> Unit) {
    fun send(invoice: Invoice): Invoice {
        if (invoice.status == InvoiceStatus.SENT) return invoice
        var posted = false
        fun finish(status: InvoiceStatus, message: String, remote: JSONObject? = null): Invoice = invoice.copy(status = status, message = message,
            remoteId = remote?.optString("Ref_Key") ?: invoice.remoteId, remoteNumber = remote?.optString("Number") ?: invoice.remoteNumber).also(save)
        return try {
            val payload = invoicePayload(invoice)
            val existing = client.findInvoice(invoiceMarker(invoice))
            if (existing.isNotEmpty()) {
                if (existing.size == 1 && matches(existing.single(), payload)) finish(InvoiceStatus.SENT,"Подтверждено в 1С",existing.single())
                else finish(InvoiceStatus.UNCERTAIN,"Найден документ с отличающимися данными или несколько документов. Проверьте 1С")
            } else if (invoice.status == InvoiceStatus.UNCERTAIN || invoice.status == InvoiceStatus.SENDING) {
                finish(InvoiceStatus.UNCERTAIN,"Документ пока не найден. Повторное создание заблокировано до проверки в 1С")
            } else {
                validateReferences(invoice)
                save(invoice.copy(status = InvoiceStatus.SENDING,message = "Отправка в 1С"))
                posted = true
                client.createInvoice(payload)
                val confirmed = client.findInvoice(invoiceMarker(invoice))
                if (confirmed.size == 1 && matches(confirmed.single(), payload)) finish(InvoiceStatus.SENT,"Непроведённый счёт создан в 1С",confirmed.single())
                else finish(InvoiceStatus.UNCERTAIN,"Ответ получен, но состав счёта ещё не подтверждён. Выполните сверку")
            }
        } catch (error: Exception) {
            val rejected = error is ODataException && error.status in setOf(400,401,403,404,405,415,422)
            val uncertain = invoice.status in setOf(InvoiceStatus.SENDING,InvoiceStatus.UNCERTAIN) || (posted && !rejected)
            finish(if (uncertain) InvoiceStatus.UNCERTAIN else InvoiceStatus.ERROR,
                if (posted && !rejected) "Связь прервалась или ответ неоднозначен. Нужна сверка с 1С" else error.message ?: "Ошибка отправки")
                .also { if (error is ODataException && error.status == 401) throw error }
        }
    }

    private fun validateReferences(invoice: Invoice) {
        val schema = client.metadata()
        val a = invoice.accounting
        val required = listOf("Организация_Key","Контрагент_Key","ДоговорКонтрагента_Key","БанковскийСчет_Key","ВалютаДокумента_Key","Товары","Услуги","Комментарий")
        require(schema.fields[INVOICE_ENTITY].orEmpty().containsAll(required)) { "Счёт не полностью опубликован в OData" }
        fun record(entity: String, id: String): JSONObject = client.record(entity,id,schema).also { require(!it.optBoolean("DeletionMark")) { "Объект помечен на удаление: $entity" } }
        val contract = record(CONTRACTS_ENTITY,invoice.contract!!.id)
        require(contract.optString("Owner_Key").equals(invoice.customer.id,true) && contract.optString("Организация_Key").equals(a.organization,true) && contract.optString("ТипЦен_Key").equals(a.priceType,true)) { "Договор или его настройки в 1С изменились" }
        record("Catalog_Организации",a.organization)
        record(CatalogKind.CUSTOMERS.entity,invoice.customer.id)
        require(record("Catalog_Валюты",a.currency).optString("Code") == "417") { "Валюта документа должна быть KGS (417)" }
        val bank = record("Catalog_БанковскиеСчета",a.bank)
        require(bank.optString("Owner").equals(a.organization,true) && bank.optString("Owner_Type").endsWith("Catalog_Организации") && !bank.optBoolean("ВАрхиве")) { "Банковский счёт должен принадлежать организации" }
        if (invoice.lines.isNotEmpty()) require(!record("Catalog_Склады",a.warehouse).optBoolean("IsFolder")) { "Выберите склад, а не папку" }
        record("Catalog_СтавкиНДС",a.vat)
        if (invoice.lines.isNotEmpty()) record("Catalog_СтавкиНСП",a.goodsTax)
        if (invoice.services.isNotEmpty()) record("Catalog_СтавкиНСП",a.serviceTax)
        require(record("Catalog_ТипыЦенНоменклатуры",a.priceType).optBoolean("ЦенаВключаетНалоги") == a.pricesIncludeTax) { "Режим налогов должен соответствовать типу цен договора" }
        (invoice.lines + invoice.services).distinctBy { it.item.id }.forEach { line ->
            val raw = record(CatalogKind.PRODUCTS.entity,line.item.id)
            require(!raw.optBoolean("IsFolder") && raw.optBoolean("Услуга") == line.item.isService) { "Изменился вид номенклатуры ${line.item.name}" }
        }
    }

    companion object {
        fun matches(remote: JSONObject, expected: JSONObject): Boolean = runCatching {
            require(ODataClient.GUID.matches(remote.getString("Ref_Key")) && !remote.optBoolean("DeletionMark"))
            for (field in listOf("Организация_Key","Склад_Key","Контрагент_Key","ДоговорКонтрагента_Key","БанковскийСчет_Key","ВалютаДокумента_Key","СтавкаНДС_Key","СтавкаНСП_Key","СтавкаНСПУслуги_Key","МестоПоставки","Комментарий")) require(remote.getString(field) == expected.getString(field))
            require(remote.getBoolean("СуммаВключаетНалоги") == expected.getBoolean("СуммаВключаетНалоги"))
            require(remote.get("СуммаДокумента").toString().toBigDecimal().compareTo(expected.get("СуммаДокумента").toString().toBigDecimal()) == 0)
            for (section in listOf("Товары","Услуги")) {
                val left = remote.getJSONArray(section); val right = expected.getJSONArray(section)
                require(left.length() == right.length())
                for (index in 0 until right.length()) {
                    val l = left.getJSONObject(index); val r = right.getJSONObject(index)
                    require(l.getString("Номенклатура_Key") == r.getString("Номенклатура_Key"))
                    require(l.getString("СтавкаНСП_Key") == r.getString("СтавкаНСП_Key"))
                    for (field in listOf("Количество","Цена","Сумма","СуммаНДС","СуммаНСП","Всего","СуммаСкидки")) require(l.get(field).toString().toBigDecimal().compareTo(r.get(field).toString().toBigDecimal()) == 0)
                    if (section == "Услуги") require(l.optString("ДополнительныеСведения") == r.optString("ДополнительныеСведения"))
                }
            }
            true
        }.getOrDefault(false)
    }
}
