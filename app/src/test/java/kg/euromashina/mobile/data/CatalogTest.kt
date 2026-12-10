package kg.euromashina.mobile.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.net.URLDecoder

class CatalogTest {
    @Test fun rootContainsFoldersAndUnfiledItemsAndChildrenStayInTheirFolder() {
        val index = CatalogIndex(listOf(CatalogItem("a", "Альфа"), CatalogItem("folder", "Ящик", isFolder = true),
            CatalogItem("child", "Вложенный товар", parentId = "folder")))
        assertEquals(listOf("folder", "a"), index.page().items.map { it.id })
        assertEquals(listOf("child"), index.page("folder").items.map { it.id })
        assertEquals(listOf("folder"), index.path("folder").map { it.id })
    }

    @Test fun globalSearchIncludesUnshownPagesNestedGroupsArticlesAndTaxIds() {
        val rows = (1..120).map { CatalogItem("p$it", "Товар $it") } +
            CatalogItem("folder", "Запчасти", isFolder = true) +
            CatalogItem("nested", "Особый фильтр", parentId = "folder", attributesJson = """{"Артикул":"ZX-987"}""") +
            CatalogItem("buyer", "Клиент", attributesJson = """{"ИНН":"123456789"}""")
        val index = CatalogIndex(rows)
        assertEquals(50, index.page().items.size)
        assertTrue(index.page().total > 50)
        assertEquals(listOf("nested"), index.page(query = "ФИЛЬТР ZX-987").items.map { it.id })
        assertEquals(listOf("buyer"), index.page(query = "123456789").items.map { it.id })
        assertEquals(listOf("p120"), index.page(query = "Товар 120").items.map { it.id })
    }

    @Test fun unavailableParentsAndCyclesDoNotHideRowsOrLoopForever() {
        val index = CatalogIndex(listOf(CatalogItem("lost", "Недоступная группа", parentId = "missing"),
            CatalogItem("a", "Папка A", parentId = "b", isFolder = true),
            CatalogItem("b", "Папка B", parentId = "a", isFolder = true)))
        assertEquals(setOf("a", "lost"), index.page().items.map { it.id }.toSet())
        assertEquals(listOf("a", "b"), index.path("b").map { it.id })
    }

    @Test fun folderCannotBecomeInvoiceCustomerOrProduct() {
        val folder = CatalogItem("group", "Группа", isFolder = true)
        val product = CatalogItem("p", "Товар")
        assertThrows(IllegalArgumentException::class.java) {
            Invoice(customer = folder, lines = listOf(InvoiceLine(product, BigDecimal.ONE, BigDecimal.ONE))).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Invoice(customer = CatalogItem("c", "Клиент"), lines = listOf(InvoiceLine(folder, BigDecimal.ONE, BigDecimal.ONE))).validate()
        }
    }

    @Test fun olderDraftsStillDecodeAndNewDraftsKeepCatalogReferences() {
        val original = Invoice(customer = CatalogItem("c", "Клиент"), lines = listOf(InvoiceLine(CatalogItem("p", "Товар"), BigDecimal.ONE, BigDecimal.ONE)))
        val old = JSONObject(InvoiceJson.encode(original))
        val customer = old.getJSONObject("customer")
        listOf("parentId", "isFolder", "attributesJson").forEach(customer::remove)
        assertEquals("", InvoiceJson.decode(old.toString()).customer.parentId)
        val rich = original.copy(customer = CatalogItem("c", "Клиент", parentId = "folder", attributesJson = """{"ИНН":"TEST"}"""))
        assertEquals(rich, InvoiceJson.decode(InvoiceJson.encode(rich)))
    }

    @Test fun catalogDownloadKeepsFoldersAndOnlySelectsPublishedSummaryFields() {
        var requested = ""
        val fields = setOf("Ref_Key", "Description", "Code", "Parent_Key", "IsFolder", "DeletionMark", "Артикул")
        val client = ODataClient(ConnectionSettings("https://example.com/base", "user"), "test", transport = ODataTransport { uri, _, _ ->
            requested = URLDecoder.decode(uri.rawQuery, "UTF-8")
            ODataResponse(200, """{"value":[{"Ref_Key":"folder","Description":"Группа","Code":"F","Parent_Key":"$EMPTY_REF","IsFolder":true},{"Ref_Key":"p","Description":"Товар","Code":"P","Parent_Key":"folder","IsFolder":false,"Артикул":"A-1"}]}""")
        })
        val rows = client.catalog(CatalogKind.PRODUCTS.entity, ODataSchema(mapOf(CatalogKind.PRODUCTS.entity to fields)))
        assertTrue(rows.first().isFolder)
        assertEquals("", rows.first().parentId)
        assertEquals("folder", rows.last().parentId)
        assertEquals("A-1", rows.last().attribute("Артикул"))
        assertTrue(requested.contains("DeletionMark eq false"))
        assertFalse(requested.contains("IsFolder eq false"))
        assertTrue(requested.contains("IsFolder desc,Description,Ref_Key"))
        assertFalse(requested.contains("НаименованиеПолное"))
    }
}
