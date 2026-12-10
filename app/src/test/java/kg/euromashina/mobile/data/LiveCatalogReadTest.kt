package kg.euromashina.mobile.data

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in, read-only check. Credentials and record IDs are supplied by the test runner's environment. */
class LiveCatalogReadTest {
    @Test fun publishedCardsAndReferenceLabelsAreReadable() {
        val username = System.getenv("EM_ODATA_USER").orEmpty()
        assumeTrue("Live read-only test not requested", username.isNotBlank())
        val client = ODataClient(ConnectionSettings(AccountIdentity.DEVELOPMENT_URL, username),
            System.getenv("EM_ODATA_PASSWORD").orEmpty(), allowDevelopmentHttp = true)
        val schema = client.authenticate()
        for ((kind, variable) in listOf(CatalogKind.PRODUCTS to "EM_PRODUCT_ID", CatalogKind.CUSTOMERS to "EM_CUSTOMER_ID")) {
            assertTrue(schema.fields.getValue(kind.entity).containsAll(listOf("Parent_Key", "IsFolder")))
            val id = checkNotNull(System.getenv(variable))
            val raw = client.record(kind.entity, id, schema)
            assertEquals(id.lowercase(), raw.getString("Ref_Key").lowercase())
            val outline = CatalogPresentation.outline(raw, kind.entity, schema)
            val references = CatalogPresentation.references(outline)
            val labels = mutableMapOf<ReferenceKey, String>()
            references.groupBy { it.collection }.forEach { (collection, keys) ->
                keys.chunked(20).forEach { batch ->
                    client.labels(collection, batch.map { it.id }, schema).forEach { (key, value) -> labels[ReferenceKey(collection, key.lowercase())] = value }
                }
            }
            val display = CatalogPresentation.resolve(outline, labels)
            assertTrue(display.isNotEmpty())
            if (references.isNotEmpty()) assertTrue("Published reference labels were not resolved", labels.isNotEmpty())
            assertEquals(id.lowercase(), raw.getString("Ref_Key").lowercase())
        }
    }
}
