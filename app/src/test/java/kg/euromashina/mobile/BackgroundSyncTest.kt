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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class BackgroundSyncTest {
    @Test fun syncIsNonBlocking() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val metadata=javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use{it.readText()}
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val model=AppViewModel(app){settings,password->ODataClient(settings,password,true,ODataTransport{uri,auth,_->
            when {
                uri.path.endsWith("\$metadata")->ODataResponse(200,metadata)
                auth==null->ODataResponse(401,"")
                uri.path.endsWith("/hs/mobile-settings/settings")->ODataResponse(200,"""{"schemaVersion":2,"settingsId":"30000000-0000-0000-0000-000000000099","products":[],"customers":[]}""")
                uri.rawQuery.orEmpty().contains("top=0")->ODataResponse(200,"""{"value":[]}""")
                else->{entered.countDown();release.await(5,TimeUnit.SECONDS);ODataResponse(200,"""{"value":[]}""")}
            }
        })}
        model.login(model.state.value.settings.url,"background-test","test")
        val deadline=System.nanoTime()+10_000_000_000L
        while(entered.count>0 && System.nanoTime()<deadline){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10)}
        assertEquals("loggedIn=${model.state.value.loggedIn}; busy=${model.state.value.busy}; message=${model.state.value.message}; sync=${model.state.value.syncError}",0L,entered.count)
        assertTrue(model.state.value.loggedIn)
        assertTrue(model.state.value.catalogSyncing)
        assertFalse("Catalog refresh must not use the editing/sending lock",model.state.value.busy)
        model.logout();release.countDown()
        repeat(20){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(5)}
        assertFalse(model.state.value.loggedIn)
        assertFalse(model.state.value.catalogSyncing)
        assertTrue(model.state.value.products.isEmpty())
        assertTrue(model.state.value.references.isEmpty())
    }

    @Test fun noPrices() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val metadata=javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use{it.readText()}
        val calls=java.util.Collections.synchronizedList(mutableListOf<String>())
        val productRoot="30000000-0000-0000-0000-000000000001"
        val buyerRoot="30000000-0000-0000-0000-000000000002"
        fun response(id:String,name:String)=ODataResponse(200,org.json.JSONObject().put("value",org.json.JSONArray().put(org.json.JSONObject()
            .put("Ref_Key",id).put("Description",name).put("Code","001").put("IsFolder",true))).toString())
        val model=AppViewModel(app){settings,password->ODataClient(settings,password,true,ODataTransport{uri,auth,_->
            calls+=uri.path
            check(!uri.path.contains("InformationRegister_")){"Registers must not be requested"}
            val query=java.net.URLDecoder.decode(uri.rawQuery.orEmpty(),"UTF-8")
            when {
                uri.path.endsWith("\$metadata")->ODataResponse(200,metadata)
                auth==null->ODataResponse(401,"")
                uri.path.endsWith("/hs/mobile-settings/settings")->ODataResponse(200,"""{"schemaVersion":2,"settingsId":"30000000-0000-0000-0000-000000000099","products":[],"customers":[]}""")
                query.contains("Description eq 'Услуга покупка'")->response(productRoot,"Услуга покупка")
                query.contains("Description eq 'Покупатели'")->response(buyerRoot,"Покупатели")
                else->ODataResponse(200,"""{"value":[]}""")
            }
        })}
        model.login(model.state.value.settings.url,"no-prices-test","test")
        val deadline=System.nanoTime()+10_000_000_000L
        while(model.state.value.lastCatalogSync==0L && System.nanoTime()<deadline){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(10)}
        assertTrue(model.state.value.syncError.orEmpty(),model.state.value.lastCatalogSync>0)
        assertTrue(calls.none{it.contains("InformationRegister_")})
        model.logout()
    }
}
