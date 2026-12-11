package kg.euromashina.mobile.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class MobileCatalogSettingsTest {
    private val id = "30000000-0000-0000-0000-000000000001"
    private val other = "30000000-0000-0000-0000-000000000002"
    private val schema = ODataSchema.parse(javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().readText())
    private fun payload(version: Int = 2) = """{"schemaVersion":$version,"settingsId":"$other","products":[{"id":"$id"}],"customers":[]}"""

    @Test fun serviceUsesSamePublicationAndSessionCredentials() {
        val calls = mutableListOf<Pair<String,String?>>()
        val client = ODataClient(ConnectionSettings("https://example.test/nested/EM/", "Менеджер"),"secret",transport=ODataTransport { uri,auth,_->
            calls += uri.path to auth
            ODataResponse(if(auth==null)401 else 200,if(auth==null)"" else payload())
        })
        assertEquals(setOf(id),client.mobileSettings().products)
        assertTrue(calls.all{it.first=="/nested/EM/hs/mobile-settings/settings"})
        assertNull(calls.first().second)
        assertTrue(calls.last().second!!.startsWith("Basic "))
    }
    @Test fun unconfiguredOrUnpublishedServiceFailsWithoutCatalogFallback() {
        for(status in listOf(403,404,500,302)) {
            var calls=0
            val client=ODataClient(ConnectionSettings("https://example.test/EM/","user"),"secret",transport=ODataTransport{_,auth,_->calls++;ODataResponse(if(auth==null)401 else status,"")})
            assertEquals(status,assertThrows(MobileSettingsException::class.java){client.mobileSettings()}.status)
            assertEquals(2,calls)
        }
    }
    @Test fun anonymousServiceAndOldKeySchemaAreRejected() {
        val client=ODataClient(ConnectionSettings("https://example.test/EM/","user"),"secret",transport=ODataTransport{_,_,_->ODataResponse(200,payload())})
        assertThrows(IllegalStateException::class.java){client.mobileSettings()}
        assertThrows(IllegalArgumentException::class.java){MobileCatalogSettings.parse(payload(1))}
        assertThrows(IllegalArgumentException::class.java){MobileCatalogSettings.parse(payload().replace(id,"invalid"))}
    }
    @Test fun onlyPermittedIdsAreRequestedAndServiceFlagSurvives() {
        val calls=mutableListOf<String>()
        val client=ODataClient(ConnectionSettings("https://example.test/EM/","user"),"secret",transport=ODataTransport{uri,_,_->
            calls+=URLDecoder.decode(uri.rawQuery,"UTF-8")
            ODataResponse(200,"""{"value":[{"Ref_Key":"$id","Description":"Работа","Услуга":true}]}""")
        })
        val items=client.permittedCatalog(CatalogKind.PRODUCTS.entity,setOf(id),schema)
        assertTrue(items.single().isService)
        assertEquals("",items.single().parentId)
        assertTrue(calls.single().contains("Ref_Key eq guid'$id'"))
        assertFalse(calls.single().contains("Parent_Key"))
        assertFalse(calls.single().contains("ЦеныНоменклатуры"))
    }
    @Test fun unexpectedIdIsRejectedAndEmptyPermissionsMakeNoRequest() {
        var calls=0
        val client=ODataClient(ConnectionSettings("https://example.test/EM/","user"),"secret",transport=ODataTransport{_,_,_->calls++;ODataResponse(200,"""{"value":[{"Ref_Key":"$other","Description":"Чужой"}]}""")})
        assertTrue(client.permittedCatalog(CatalogKind.PRODUCTS.entity,emptySet(),schema).isEmpty())
        assertEquals(0,calls)
        assertThrows(IllegalStateException::class.java){client.permittedCatalog(CatalogKind.PRODUCTS.entity,setOf(id),schema)}
    }
}
