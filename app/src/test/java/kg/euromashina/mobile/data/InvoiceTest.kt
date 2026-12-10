package kg.euromashina.mobile.data

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class InvoiceTest {
    private val customer = CatalogItem("customer-guid", "Покупатель", "001")
    private val product = CatalogItem("product-guid", "Фильтр", "002")

    @Test fun totalsUseDecimalArithmeticAndRoundEachLine() {
        val invoice = Invoice(customer = customer, lines = listOf(
            InvoiceLine(product, BigDecimal("3"), BigDecimal("0.10")),
            InvoiceLine(product, BigDecimal("1.5"), BigDecimal("100.25")),
        ))
        assertEquals("150.68", invoice.total.money())
    }

    @Test fun roundTripPreservesReferencesPrecisionAndStatus() {
        val invoice = Invoice(customer = customer, lines = listOf(InvoiceLine(product, BigDecimal("1.250"), BigDecimal("100.01"))),
            comment = "Тест \"счёта\"\nСтрока 2", status = InvoiceStatus.ERROR, message = "Нет связи")
        assertEquals(invoice, InvoiceJson.decode(InvoiceJson.encode(invoice)))
    }

    @Test fun emptyInvoiceIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { Invoice(customer = customer, lines = emptyList()).validate() }
    }

    @Test fun zeroQuantityAndNegativePriceAreRejected() {
        for ((quantity, price) in listOf("0" to "10", "-1" to "10", "1" to "-0.01")) {
            assertThrows(IllegalArgumentException::class.java) {
                Invoice(customer = customer, lines = listOf(InvoiceLine(product, BigDecimal(quantity), BigDecimal(price)))).validate()
            }
        }
    }

    @Test fun acceptsRussianDecimalSeparator() {
        assertEquals(BigDecimal("1.25"), parseDecimal(" 1,25 "))
        assertNull(parseDecimal("1,2,3"))
    }

    private val service = CatalogItem("service", "Замена фильтра", attributesJson = """{"Услуга":true}""")

    @Test fun separateServicesRoundTripAndContributeToTotal() {
        val invoice = Invoice(customer = customer, lines = listOf(InvoiceLine(product, BigDecimal.ONE, BigDecimal("100.25"))),
            services = listOf(InvoiceLine(service, BigDecimal("2"), BigDecimal("250"))))
        invoice.validate()
        assertEquals("600.25", invoice.total.money())
        assertEquals(invoice, InvoiceJson.decode(InvoiceJson.encode(invoice)))
        val serviceOnly = invoice.copy(lines = emptyList())
        serviceOnly.validate()
        assertEquals("500.00", serviceOnly.total.money())
    }

    @Test fun oldDraftsWithoutServicesRemainReadable() {
        val invoice = Invoice(customer = customer, lines = listOf(InvoiceLine(product, BigDecimal.ONE, BigDecimal.TEN)))
        val old = org.json.JSONObject(InvoiceJson.encode(invoice)).apply { remove("services") }.toString()
        assertEquals(invoice, InvoiceJson.decode(old))
    }

    @Test fun serviceQuantityAndSectionAreValidated() {
        assertThrows(IllegalArgumentException::class.java) {
            Invoice(customer = customer, lines = emptyList(), services = listOf(InvoiceLine(service, BigDecimal.ZERO, BigDecimal.TEN))).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Invoice(customer = customer, lines = listOf(InvoiceLine(service, BigDecimal.ONE, BigDecimal.TEN))).validate()
        }
    }

    @Test fun pickersSeparateServicesAndKeepOnlyNecessaryAncestors() {
        val group = CatalogItem("group", "Группа", isFolder = true)
        val other = CatalogItem("other", "Детали", isFolder = true)
        val entries = listOf(group, other, service.copy(parentId = group.id), product.copy(parentId = other.id))
        assertEquals(listOf(group.id, service.id), invoiceCatalog(entries, true).map { it.id })
        assertEquals(listOf(other.id, product.id), invoiceCatalog(entries, false).map { it.id })
    }
}
