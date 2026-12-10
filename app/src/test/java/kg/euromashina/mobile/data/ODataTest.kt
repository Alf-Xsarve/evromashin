package kg.euromashina.mobile.data

import org.junit.Assert.*
import org.junit.Test

class ODataTest {
    @Test fun readsCurrentEuromashinaMetadataFixture() {
        val xml = checkNotNull(javaClass.getResourceAsStream("/fixtures/em-metadata.xml")).bufferedReader().use { it.readText() }
        val schema = ODataSchema.parse(xml)
        assertTrue(schema.fields.getValue("Catalog_Номенклатура").containsAll(setOf("Ref_Key", "Description", "Code")))
        assertTrue(schema.fields.getValue("Catalog_Контрагенты").containsAll(setOf("Ref_Key", "Description", "Code")))
        assertTrue(schema.fields.getValue("Document_СчетНаОплатуПокупателю").containsAll(setOf("Организация_Key", "Склад_Key", "ДоговорКонтрагента_Key", "БанковскийСчет_Key", "Товары")))
    }

    @Test fun normalizesPublicationAndFullOdataUrl() {
        val expected = "https://example.com/base/odata/standard.odata/"
        assertEquals(expected, ODataClient.normalizeUrl("https://example.com/base/").toString())
        assertEquals(expected, ODataClient.normalizeUrl(expected).toString())
        assertEquals(expected, ODataClient.normalizeUrl(expected + "\$metadata").toString())
    }

    @Test fun rejectsCleartextAndCredentialsInUrl() {
        for (url in listOf("http://example.com/base", "https://user:secret@example.com/base", "https://example.com/base?password=x", "file:///base")) {
            assertThrows(IllegalArgumentException::class.java) { ODataClient.normalizeUrl(url) }
        }
    }

    @Test fun readsFieldsByEntitySetName() {
        val schema = ODataSchema.parse("""
            <edmx:Edmx xmlns:edmx="http://schemas.microsoft.com/ado/2007/06/edmx">
              <edmx:DataServices>
                <Schema xmlns="http://schemas.microsoft.com/ado/2009/11/edm" Namespace="StandardODATA" Alias="Self">
                  <EntityType Name="Catalog_Номенклатура">
                    <Property Name="Ref_Key" Type="Edm.Guid" />
                    <Property Name="Description" Type="Edm.String" />
                    <Property Name="Code" Type="Edm.String" />
                  </EntityType>
                  <EntityContainer Name="Container">
                    <EntitySet Name="Catalog_Номенклатура" EntityType="Self.Catalog_Номенклатура" />
                  </EntityContainer>
                </Schema>
              </edmx:DataServices>
            </edmx:Edmx>
        """.trimIndent())
        assertEquals(setOf("Ref_Key", "Description", "Code"), schema.fields["Catalog_Номенклатура"])
    }

    @Test fun rejectsExternalEntityDeclarations() {
        assertThrows(IllegalArgumentException::class.java) {
            ODataSchema.parse("<!DOCTYPE xml [<!ENTITY secret SYSTEM 'file:///secret'>]><xml>&secret;</xml>")
        }
    }

    @Test fun rejectsHtmlInsteadOfMetadata() {
        assertThrows(IllegalArgumentException::class.java) { ODataSchema.parse("<html><body>Login</body></html>") }
    }

    @Test fun catalogRequestsAndPreservesOneCServiceFlag() {
        val schema = ODataSchema.parse(javaClass.getResourceAsStream("/fixtures/em-metadata.xml")!!.bufferedReader().use { it.readText() })
        var query = ""
        val client = ODataClient(ConnectionSettings("https://example.test/base/", "test"), "test", transport = ODataTransport { uri, _, _ ->
            query = java.net.URLDecoder.decode(uri.rawQuery, "UTF-8")
            ODataResponse(200, """{"value":[{"Ref_Key":"service","Description":"Ремонт","Code":"001","Услуга":true}]}""")
        })
        assertTrue(client.catalog(CatalogKind.PRODUCTS.entity, schema).single().isService)
        assertTrue(query.substringAfter("\$select=").substringBefore("&").split(",").contains("Услуга"))
    }
}
