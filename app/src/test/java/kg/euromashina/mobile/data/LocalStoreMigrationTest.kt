package kg.euromashina.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalStoreMigrationTest {
    @Test fun upgradeKeepsExistingCatalogAndInvoicesAndAddsPersistentFolders() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test.db"
        context.deleteDatabase(name)
        val invoice = Invoice(customer = CatalogItem("c", "Покупатель"), lines = listOf(InvoiceLine(CatalogItem("p", "Товар"), BigDecimal.ONE, BigDecimal.TEN)))
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            old.execSQL("CREATE TABLE invoices (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
            old.execSQL("CREATE TABLE catalog (kind TEXT NOT NULL,id TEXT NOT NULL,name TEXT NOT NULL,code TEXT NOT NULL,PRIMARY KEY(kind,id))")
            old.execSQL("INSERT INTO invoices(id,payload) VALUES(?,?)", arrayOf(invoice.id, InvoiceJson.encode(invoice)))
            old.execSQL("INSERT INTO catalog VALUES('products','p','Товар','P001')")
            old.version = 1
        }
        LocalStore(context, name).use { store ->
            assertEquals(invoice, store.invoices().single())
            assertEquals(CatalogItem("p", "Товар", "P001"), store.catalog("products").single())
            store.replaceCatalogs(DemoCatalogs.products, DemoCatalogs.customers)
            store.saveDetails(CatalogKind.PRODUCTS.entity, "demo-product-1", """{"Артикул":"A-1"}""")
            store.saveLabels("Catalog_Units", mapOf("unit" to "Штука"))
            assertTrue(store.lastCatalogSync() > 0)
        }
        LocalStore(context, name).use { store ->
            assertEquals(invoice, store.invoices().single())
            assertTrue(store.catalog("products").any { it.isFolder })
            assertEquals("demo-filters", store.catalog("products").first { it.id == "demo-product-1" }.parentId)
            assertNotNull(store.details(CatalogKind.PRODUCTS.entity, "demo-product-1"))
            assertEquals("Штука", store.label("Catalog_Units", "unit")?.label)
        }
    }

    @Test fun accountDatabasesCannotReadEachOthersCachedRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = AccountIdentity.create(ConnectionSettings("https://example.com/base", "first")).databaseName
        val second = AccountIdentity.create(ConnectionSettings("https://example.com/base", "second")).databaseName
        context.deleteDatabase(first); context.deleteDatabase(second)
        LocalStore(context, first).use { it.replaceCatalogs(DemoCatalogs.products, DemoCatalogs.customers) }
        LocalStore(context, second).use { assertTrue(it.catalog("products").isEmpty()); assertTrue(it.invoices().isEmpty()) }
    }

    @Test fun contractsPersistPerOwnerAndEmptyRefreshClearsOnlyThatOwnersCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "contracts-cache-test.db"
        context.deleteDatabase(name)
        LocalStore(context, name).use { store ->
            store.replaceContracts("first", DemoCatalogs.contracts("first"))
            store.replaceContracts("second", DemoCatalogs.contracts("second"))
        }
        LocalStore(context, name).use { store ->
            assertTrue(store.contracts("first").all { it.attribute("Owner_Key") == "first" })
            assertEquals(2, store.contracts("second").size)
            assertThrows(IllegalArgumentException::class.java) { store.replaceContracts("first", DemoCatalogs.contracts("second")) }
            store.replaceContracts("first", emptyList())
            assertTrue(store.contracts("first").isEmpty())
            assertEquals(2, store.contracts("second").size)
        }
    }

    @Test fun interruptedSendBecomesReconciliationAndQuoteCacheSurvivesUpgrade() {
        val context=ApplicationProvider.getApplicationContext<Context>();val name="sending-recovery.db";context.deleteDatabase(name)
        val quote=PriceQuote("p","org","type","2026-12-01T00:00:00","kgs","kgs",BigDecimal.TEN,BigDecimal.TEN)
        val invoice=Invoice(customer=CatalogItem("c","Покупатель"),lines=listOf(InvoiceLine(CatalogItem("p","Товар"),BigDecimal.ONE,BigDecimal.TEN)),status=InvoiceStatus.SENDING)
        LocalStore(context,name).use{it.save(invoice);it.saveQuote(quote,"2026-12-10")}
        LocalStore(context,name).use{it.recoverSending();assertEquals(InvoiceStatus.UNCERTAIN,it.invoices().single().status);assertEquals(quote,it.cachedPrice("p","org","type","2026-12-10","kgs"))}
    }
}
