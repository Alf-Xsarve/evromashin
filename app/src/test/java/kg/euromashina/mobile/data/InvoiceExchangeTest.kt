package kg.euromashina.mobile.data

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.net.URI
import java.net.SocketTimeoutException
import java.net.URLDecoder

class InvoiceExchangeTest {
    private fun id(n: Int) = "20000000-0000-0000-0000-${n.toString().padStart(12,'0')}"
    private val metadata = javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use { it.readText() }
    private fun invoice(): Invoice {
        val accounting = InvoiceAccounting(id(1),id(2),id(3),id(4),id(5),id(6),id(7),id(8),"12","2","2")
        val customer = CatalogItem(id(9),"Покупатель")
        val contract = CatalogItem(id(10),"Договор",attributesJson=JSONObject().put("Owner_Key",customer.id).put("Организация_Key",accounting.organization).put("ТипЦен_Key",accounting.priceType).toString())
        fun line(service: Boolean): InvoiceLine {
            val item=CatalogItem(id(if(service)12 else 11),if(service)"Диагностика" else "Фильтр",attributesJson=JSONObject().put("Услуга",service).toString())
            val price=BigDecimal(if(service)"2050.00" else "1000.00")
            val quote=PriceQuote(item.id,accounting.organization,accounting.priceType,"2026-12-01T00:00:00",accounting.currency,accounting.currency,price,price,asOfDate="2026-12-10")
            return InvoiceLine(item,BigDecimal(if(service)"2" else "1"),price,if(service)"Замер давления" else "",service,quote)
        }
        return Invoice(id=id(20),date="2026-12-10T00:00:00",customer=customer,contract=contract,accounting=accounting,vehiclePlate="288 AR",repairDescription="Ремонт Allison",lines=listOf(line(false)),services=listOf(line(true)))
    }
    private inner class Server : ODataTransport {
        var posts=0
        var stored: JSONObject?=null
        var timeoutAfterCommit=false
        var reject=false
        override fun get(target: URI,authorization: String?,accept: String): ODataResponse {
            if(target.path.endsWith("\$metadata"))return ODataResponse(200,metadata)
            if(target.path.endsWith(INVOICE_ENTITY))return ODataResponse(200,JSONObject().put("value",JSONArray().apply{stored?.let{put(it)}}).toString())
            val query=URLDecoder.decode(target.rawQuery,"UTF-8")
            val key=Regex("Ref_Key eq guid'([^']+)'").find(query)!!.groupValues[1]
            val row=JSONObject().put("Ref_Key",key).put("DeletionMark",false).put("Description","Элемент").put("Code","417")
                .put("Owner_Key",id(9)).put("Организация_Key",id(1)).put("ТипЦен_Key",id(5)).put("Owner",id(1)).put("Owner_Type","StandardODATA.Catalog_Организации")
                .put("Услуга",key==id(12)).put("ЦенаВключаетНалоги",false)
            return ODataResponse(200,JSONObject().put("value",JSONArray().put(row)).toString())
        }
        override fun post(target: URI,authorization: String,body: String): ODataResponse {
            posts++
            assertTrue(target.path.endsWith(INVOICE_ENTITY))
            val payload=JSONObject(body)
            assertFalse(payload.getBoolean("Posted"))
            assertFalse(payload.has("Ref_Key"))
            if(reject)return ODataResponse(400,"")
            stored=payload.put("Ref_Key",id(30)).put("Number","EM-0001")
            if(timeoutAfterCommit)throw SocketTimeoutException()
            return ODataResponse(201,stored.toString())
        }
        fun client()=ODataClient(ConnectionSettings("https://example.test/base/","test"),"test",transport=this)
    }

    @Test fun sendsBothSectionsAsUnpostedAndConfirmsNumber() {
        val server=Server();val saved=mutableListOf<Invoice>()
        val result=InvoiceSender(server.client()){saved+=it}.send(invoice())
        assertEquals(InvoiceStatus.SENT,result.status);assertEquals("EM-0001",result.remoteNumber);assertEquals(1,server.posts)
        assertEquals(InvoiceStatus.SENDING,saved.first().status)
        val payload=server.stored!!
        assertEquals("Фильтр",invoice().lines.single().item.name)
        assertEquals(1,payload.getJSONArray("Товары").length());assertEquals(1,payload.getJSONArray("Услуги").length())
        assertTrue(payload.getJSONArray("Услуги").getJSONObject(0).getString("ДополнительныеСведения").contains("288 AR; Замер давления"))
        assertTrue(payload.getString("Комментарий").contains(invoiceMarker(invoice())))
        assertEquals("5814.00",result.total.money())
        assertEquals(result,InvoiceJson.decode(InvoiceJson.encode(result)))
    }

    @Test fun lostReplyIsReconciledWithoutSecondPost() {
        val server=Server().apply{timeoutAfterCommit=true};val sender=InvoiceSender(server.client()){}
        val uncertain=sender.send(invoice());assertEquals(InvoiceStatus.UNCERTAIN,uncertain.status)
        val confirmed=sender.send(uncertain);assertEquals(InvoiceStatus.SENT,confirmed.status);assertEquals(1,server.posts)
    }

    @Test fun restartDuringSendingNeverBlindlyRepeatsPost() {
        val server=Server()
        val result=InvoiceSender(server.client()){}.send(invoice().copy(status=InvoiceStatus.SENDING))
        assertEquals(InvoiceStatus.UNCERTAIN,result.status);assertEquals(0,server.posts)
    }

    @Test fun conflictingRemoteInvoiceNeverCreatesAnotherDocument() {
        val server=Server().apply{stored=invoicePayload(invoice()).put("Ref_Key",id(30)).put("СуммаДокумента",1)}
        val result=InvoiceSender(server.client()){}.send(invoice())
        assertEquals(InvoiceStatus.UNCERTAIN,result.status);assertEquals(0,server.posts)
    }

    @Test fun rejectedRequestHasErrorAndInvalidDraftNeverPosts() {
        val server=Server().apply{reject=true};val sender=InvoiceSender(server.client()){}
        assertEquals(InvoiceStatus.ERROR,sender.send(invoice()).status);assertEquals(1,server.posts)
        assertEquals(InvoiceStatus.ERROR,sender.send(invoice().copy(vehiclePlate="")).status);assertEquals(1,server.posts)
    }

    @Test fun documentTaxTotalsMatchActAndIncludedPricesAreNotTaxedTwice() {
        val example=invoice().copy(lines=listOf(invoice().lines.single().copy(price=BigDecimal("306760.33"))),services=emptyList())
        assertEquals("36811.24",invoiceAmounts(example).vat.money());assertEquals("6135.21",invoiceAmounts(example).salesTax.money());assertEquals("349706.78",example.total.money())
        val included=example.copy(accounting=example.accounting.copy(pricesIncludeTax=true))
        assertEquals("306760.33",included.total.money())
    }

    @Test fun changedContractPriceTypeAndManualPricesAreRejected() {
        val original=invoice()
        assertThrows(IllegalArgumentException::class.java){invoicePayload(original.copy(lines=original.lines.map{it.copy(quote=null)}))}
        assertThrows(IllegalArgumentException::class.java){invoicePayload(original.copy(accounting=original.accounting.copy(priceType=id(77))))}
        assertThrows(IllegalArgumentException::class.java){invoicePayload(original.copy(date="2026-12-11T00:00:00"))}
        assertThrows(IllegalArgumentException::class.java){invoicePayload(original.copy(services=original.services.map{it.copy(price=BigDecimal.ONE)}))}
    }

    @Test fun priceUsesDateOrganizationAndContractTypeAndRejectsFuturePrice() {
        val inv=invoice();var period="2026-12-01T00:00:00"
        val transport=ODataTransport {target,_,_->
            if(target.path.endsWith("\$metadata")) ODataResponse(200,metadata) else {
                val query=URLDecoder.decode(target.rawQuery,"UTF-8")
                assertTrue(query.contains("Организация_Key eq guid'${id(1)}'"));assertTrue(query.contains("ТипЦен_Key eq guid'${id(5)}'"))
                assertTrue(query.contains("Period le datetime'2026-12-10T23:59:59'"));assertTrue(query.contains("$"+"orderby=Period desc"))
                ODataResponse(200,JSONObject().put("value",JSONArray().put(JSONObject().put("Организация_Key",id(1)).put("ТипЦен_Key",id(5)).put("Номенклатура_Key",id(11))
                    .put("Валюта_Key",id(4)).put("Period",period).put("Цена",150))).toString())
            }
        }
        val client=ODataClient(ConnectionSettings("https://example.test/base/","test"),"test",transport=transport)
        assertEquals("150.00",client.priceQuote(id(11),id(1),id(5),inv.date,id(4)).price.money())
        period="2026-12-11T00:00:00"
        assertThrows(IllegalStateException::class.java){client.priceQuote(id(11),id(1),id(5),inv.date,id(4))}
    }
}
