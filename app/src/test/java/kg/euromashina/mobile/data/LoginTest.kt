package kg.euromashina.mobile.data

import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.util.Base64

class LoginTest {
    private val settings = ConnectionSettings("https://example.com/base/", "ТестовыйПользователь")
    private val metadata = """
        <edmx:Edmx xmlns:edmx="http://schemas.microsoft.com/ado/2007/06/edmx">
          <edmx:DataServices><Schema xmlns="http://schemas.microsoft.com/ado/2009/11/edm" Namespace="StandardODATA">
            <EntityType Name="Catalog_Номенклатура"><Property Name="Ref_Key" Type="Edm.Guid"/>
              <Property Name="Description" Type="Edm.String"/><Property Name="Code" Type="Edm.String"/>
            </EntityType><EntityContainer Name="Container">
              <EntitySet Name="Catalog_Номенклатура" EntityType="StandardODATA.Catalog_Номенклатура"/>
            </EntityContainer>
          </Schema></edmx:DataServices>
        </edmx:Edmx>
    """.trimIndent()

    @Test fun successfulLoginUsesEnteredCyrillicUserAndChecksReadAccess() {
        val calls = mutableListOf<Pair<URI, String?>>()
        val transport = ODataTransport { uri, auth, _ ->
            calls += uri to auth
            when {
                uri.path.endsWith("\$metadata") -> ODataResponse(200, metadata)
                auth == null -> ODataResponse(401, "")
                else -> ODataResponse(200, """{"value":[]}""")
            }
        }
        val client = ODataClient(settings, "test-password", transport = transport)
        assertTrue("Catalog_Номенклатура" in client.authenticate().fields)
        assertEquals(3, calls.size)
        assertNull(calls[1].second)
        assertEquals("ТестовыйПользователь:test-password", String(Base64.getDecoder().decode(calls[2].second!!.removePrefix("Basic ")), Charsets.UTF_8))
        assertFalse(client.identity.databaseName.contains("test-password"))
    }

    @Test fun rejectedCredentialsDoNotCompleteLogin() {
        val client = ODataClient(settings, "invalid", transport = ODataTransport { _, _, _ -> ODataResponse(401, "") })
        assertEquals(401, assertThrows(ODataException::class.java) { client.authenticate() }.status)
    }

    @Test fun publicMetadataDoesNotBypassCredentialCheck() {
        val client = ODataClient(settings, "invalid", transport = ODataTransport { uri, _, _ ->
            if (uri.path.endsWith("\$metadata")) ODataResponse(200, metadata) else ODataResponse(401, "")
        })
        assertEquals(401, assertThrows(ODataException::class.java) { client.authenticate() }.status)
    }

    @Test fun fixedAnonymousPublicationIsRejectedForPersonalLogin() {
        val client = ODataClient(settings, "arbitrary", transport = ODataTransport { uri, _, _ ->
            if (uri.path.endsWith("\$metadata")) ODataResponse(200, metadata) else ODataResponse(200, """{"value":[]}""")
        })
        assertThrows(IllegalStateException::class.java) { client.authenticate() }
    }

    @Test fun forbiddenCatalogDoesNotCompleteLogin() {
        val client = ODataClient(settings, "test-password", transport = ODataTransport { uri, auth, _ ->
            when {
                uri.path.endsWith("\$metadata") -> ODataResponse(200, metadata)
                auth == null -> ODataResponse(401, "")
                else -> ODataResponse(403, "")
            }
        })
        assertEquals(403, assertThrows(ODataException::class.java) { client.authenticate() }.status)
    }

    @Test fun continuationCannotSendCredentialsToAnotherPublication() {
        for (next in listOf("https://other.example.com/base/odata/standard.odata/next", "/other/next", "../outside", "%2e%2e/outside")) {
            var calls = 0
            val client = ODataClient(settings, "test-password", transport = ODataTransport { _, _, _ ->
                calls++
                ODataResponse(200, """{"value":[],"odata.nextLink":"$next"}""")
            })
            assertThrows(IllegalArgumentException::class.java) { client.catalog("Catalog_Номенклатура", ODataSchema.parse(metadata)) }
            assertEquals(1, calls)
        }
    }

    @Test fun continuationWithinPublicationLoadsRemainingRows() {
        var calls = 0
        val client = ODataClient(settings, "test-password", transport = ODataTransport { _, _, _ ->
            calls++
            ODataResponse(200, if (calls == 1)
                """{"value":[{"Ref_Key":"a","Description":"Первый","Code":"001"}],"odata.nextLink":"next"}"""
            else """{"value":[{"Ref_Key":"b","Description":"Второй","Code":"002"}]}""")
        })
        assertEquals(listOf("a", "b"), client.catalog("Catalog_Номенклатура", ODataSchema.parse(metadata)).map { it.id })
    }

    @Test fun redirectsAreNotFollowed() {
        var calls = 0
        val client = ODataClient(settings, "test-password", transport = ODataTransport { _, _, _ -> calls++; ODataResponse(302, "") })
        assertEquals(302, assertThrows(ODataException::class.java) { client.metadata() }.status)
        assertEquals(1, calls)
    }
}
