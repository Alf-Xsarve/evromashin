package kg.euromashina.mobile

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kg.euromashina.mobile.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class PersonalSyncTest {
    private val product="40000000-0000-0000-0000-000000000001"
    private val customer="40000000-0000-0000-0000-000000000002"
    private val setting="40000000-0000-0000-0000-000000000003"
    private val metadata=javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().readText()
    private fun waitFor(condition:()->Boolean) {
        val deadline=System.nanoTime()+15_000_000_000L
        while(!condition() && System.nanoTime()<deadline){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10)}
        assertTrue("Timed out waiting for application state",condition())
    }
    @Test fun personalListsReplaceLegacyFoldersAndRevocationEndsSession() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val mode=AtomicInteger(0)
        val queries=java.util.Collections.synchronizedList(mutableListOf<String>())
        val model=AppViewModel(app){settings,password->ODataClient(settings,password,true,ODataTransport{uri,auth,_->
            queries+=uri.toString()
            when {
                auth==null->ODataResponse(401,"")
                uri.path.endsWith("\$metadata")->ODataResponse(200,metadata)
                uri.path.endsWith("/hs/mobile-settings/settings")->if(mode.get()==2) ODataResponse(403,"") else ODataResponse(200,
                    """{"schemaVersion":2,"settingsId":"$setting","products":${if(mode.get()==0) "[{\"id\":\"$product\"}]" else "[]"},"customers":${if(mode.get()==0) "[{\"id\":\"$customer\"}]" else "[]"}}""")
                uri.rawQuery.orEmpty().contains("top=0")->ODataResponse(200,"""{"value":[]}""")
                uri.path.endsWith("Catalog_Номенклатура")->ODataResponse(200,"""{"value":[{"Ref_Key":"$product","Description":"Новая услуга вне старой папки","Услуга":true}]}""")
                uri.path.endsWith("Catalog_Контрагенты")->ODataResponse(200,"""{"value":[{"Ref_Key":"$customer","Description":"Ручной контрагент"}]}""")
                else->ODataResponse(200,"""{"value":[]}""")
            }
        })}
        model.login(model.state.value.settings.url,"personal-sync-test","test")
        waitFor{model.state.value.lastCatalogSync>0 && !model.state.value.catalogSyncing}
        assertTrue(model.state.value.loggedIn)
        assertEquals(product,model.state.value.products.single().id)
        assertTrue(model.state.value.products.single().isService)
        assertEquals(customer,model.state.value.customers.single().id)
        assertTrue(queries.none{it.contains("Parent_Key") || it.contains("InformationRegister_")})
        mode.set(1);model.syncCatalogs()
        waitFor{!model.state.value.catalogSyncing && model.state.value.products.isEmpty() && model.state.value.customers.isEmpty()}
        mode.set(2);model.syncCatalogs();waitFor{!model.state.value.loggedIn}
        assertTrue(model.state.value.products.isEmpty())
    }
    @Test fun missingSettingsDoNotShowPreviouslyCachedCatalogs() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val username="missing-mobile-settings-test"
        val identity=AccountIdentity.create(ConnectionSettings(AccountIdentity.DEVELOPMENT_URL,username),true)
        LocalStore(app,identity.databaseName).use { it.replaceCatalogs(listOf(CatalogItem(product,"Старый кэш")),emptyList()) }
        val model=AppViewModel(app){settings,password->ODataClient(settings,password,true,ODataTransport{uri,auth,_->
            when {
                uri.path.endsWith("\$metadata")->ODataResponse(200,metadata)
                auth==null->ODataResponse(401,"")
                uri.path.endsWith("/hs/mobile-settings/settings")->ODataResponse(403,"")
                else->ODataResponse(200,"""{"value":[]}""")
            }
        })}
        model.login(model.state.value.settings.url,username,"test")
        waitFor{!model.state.value.busy}
        assertFalse(model.state.value.loggedIn)
        assertTrue(model.state.value.products.isEmpty())
        assertTrue(model.state.value.message.orEmpty().contains("настройкам"))
    }
    @Test fun newPermissionsPruneOldCacheEvenWhenODataRefreshFails() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val username="prune-mobile-cache-test"
        val identity=AccountIdentity.create(ConnectionSettings(AccountIdentity.DEVELOPMENT_URL,username),true)
        val stale="40000000-0000-0000-0000-000000000099"
        LocalStore(app,identity.databaseName).use { it.replaceCatalogs(listOf(CatalogItem(product,"Разрешённый кэш"),CatalogItem(stale,"Отозванный элемент")),listOf(CatalogItem(customer,"Отозванный контрагент"))) }
        val model=AppViewModel(app){settings,password->ODataClient(settings,password,true,ODataTransport{uri,auth,_->
            when {
                uri.path.endsWith("\$metadata")->ODataResponse(200,metadata)
                auth==null->ODataResponse(401,"")
                uri.path.endsWith("/hs/mobile-settings/settings")->ODataResponse(200,"""{"schemaVersion":2,"settingsId":"$setting","products":[{"id":"$product"}],"customers":[]}""")
                uri.rawQuery.orEmpty().contains("top=0")->ODataResponse(200,"""{"value":[]}""")
                else->ODataResponse(500,"")
            }
        })}
        model.login(model.state.value.settings.url,username,"test")
        waitFor{model.state.value.loggedIn && !model.state.value.catalogSyncing && model.state.value.syncError!=null}
        assertEquals(listOf(product),model.state.value.products.map{it.id})
        assertTrue(model.state.value.customers.isEmpty())
        LocalStore(app,identity.databaseName).use { assertEquals(listOf(product),it.catalog("products").map{row->row.id});assertTrue(it.catalog("customers").isEmpty()) }
        model.logout()
    }

}
