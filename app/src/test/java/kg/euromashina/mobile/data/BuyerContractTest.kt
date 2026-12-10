package kg.euromashina.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class BuyerContractTest {
    private val root = "10000000-0000-0000-0000-000000000001"
    private val group = "10000000-0000-0000-0000-000000000002"
    private val customer = "10000000-0000-0000-0000-000000000003"
    private val other = "10000000-0000-0000-0000-000000000004"
    private fun schema() = ODataSchema.parse(javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use { it.readText() })
    private fun row(id: String, name: String, parent: String = "", folder: Boolean = false) =
        JSONObject().put("Ref_Key", id).put("Description", name).put("Code", "001").put("Parent_Key", parent).put("IsFolder", folder)
    private fun response(vararg rows: JSONObject) = ODataResponse(200, JSONObject().put("value", JSONArray(rows.toList())).toString())
    private fun client(block: (String) -> ODataResponse) = ODataClient(ConnectionSettings("https://example.test/base/", "test"), "test",
        transport = ODataTransport { uri, _, _ -> block(java.net.URLDecoder.decode(uri.rawQuery, "UTF-8")) })

    @Test fun buyersLoadOnlyMatchingRootAndDescendantsUsingServerFilters() {
        val filters = mutableListOf<String>()
        val result = client { query ->
            filters += query
            when {
                query.contains("Description eq 'Покупатели'") -> response(row(root, "Покупатели", other, true))
                query.contains("Parent_Key eq guid'$root'") -> response(row(group, "Постоянные", root, true))
                query.contains("Parent_Key eq guid'$group'") -> response(row(customer, "Покупатель", group))
                else -> error("Unfiltered request")
            }
        }.buyers(schema())
        assertEquals(setOf(root, group, customer), result.map { it.id }.toSet())
        assertEquals("", result.first().parentId)
        assertEquals(3, filters.size)
        assertTrue(filters.all { it.contains("DeletionMark eq false") })
    }

    @Test fun missingBuyersFolderAndWrongServerResponseAreRejected() {
        assertThrows(IllegalStateException::class.java) { client { response() }.buyers(schema()) }
        assertThrows(IllegalStateException::class.java) {
            client { if (it.contains("Description eq")) response(row(root, "Покупатели", folder = true)) else response(row(customer, "Посторонний", other)) }.buyers(schema())
        }
    }

    @Test fun cachedCatalogExcludesSuppliersOrphansAndSameNamedLeaf() {
        val entries = listOf(CatalogItem(root, "Покупатели", parentId = other, isFolder = true),
            CatalogItem(group, "Вложенные", parentId = root, isFolder = true), CatalogItem(customer, "Клиент", parentId = group),
            CatalogItem(other, "Поставщики", isFolder = true), CatalogItem("supplier", "Поставщик", parentId = other),
            CatalogItem("orphan", "Без группы"), CatalogItem("same-name", "Покупатели"))
        assertEquals(setOf(root, group, customer), buyersCatalog(entries).map { it.id }.toSet())
    }

    @Test fun contractsAreOwnerFilteredAndRejectForeignRows() {
        val contract = row(other, "Договор").put("Owner_Key", customer)
        val result = client { query ->
            assertTrue(query.contains("Owner_Key eq guid'$customer'"))
            assertTrue(query.contains("DeletionMark eq false"))
            response(contract, row(group, "Удалённый").put("Owner_Key", customer).put("DeletionMark", true))
        }.contracts(customer, schema())
        assertEquals(other, result.single().id)
        assertThrows(IllegalStateException::class.java) { client { response(contract.put("Owner_Key", root)) }.contracts(customer, schema()) }
    }

    @Test fun invoiceKeepsContractAndRejectsAnotherCustomersContract() {
        val buyer = CatalogItem(customer, "Клиент")
        val contract = CatalogItem(other, "Договор", attributesJson = JSONObject().put("Owner_Key", customer).toString())
        val invoice = Invoice(customer = buyer, contract = contract,
            lines = listOf(InvoiceLine(CatalogItem("p", "Деталь"), BigDecimal.ONE, BigDecimal.TEN)))
        invoice.validate()
        assertEquals(invoice, InvoiceJson.decode(InvoiceJson.encode(invoice)))
        assertThrows(IllegalArgumentException::class.java) { invoice.copy(customer = CatalogItem(root, "Другой клиент")).validate() }
        val old = JSONObject(InvoiceJson.encode(invoice)).apply { remove("contract") }.toString()
        assertNull(InvoiceJson.decode(old).contract)
    }

    @Test fun productScopeExcludesAllOtherNomenclature() {
        val result=client { query ->
            when {
                query.contains("Description eq 'Услуга покупка'")->response(row(root,"Услуга покупка",folder=true))
                query.contains("Parent_Key eq guid'$root'")->response(row(customer,"Услуга",root))
                else->error("Unfiltered product request")
            }
        }.folderTree(CatalogKind.PRODUCTS.entity,"Услуга покупка",schema())
        assertEquals(setOf(root,customer),result.map{it.id}.toSet())
        assertFalse(folderCatalog(listOf(CatalogItem(other,"Другие товары",isFolder=true),CatalogItem("outside","Чужая деталь",parentId=other)),"Услуга покупка").isNotEmpty())
    }
}
