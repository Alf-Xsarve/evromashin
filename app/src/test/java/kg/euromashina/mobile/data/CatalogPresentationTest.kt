package kg.euromashina.mobile.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogPresentationTest {
    private val guid = "12345678-1234-1234-1234-123456789abc"
    private val schema = ODataSchema.parse("""
        <Edmx><Schema xmlns="http://schemas.microsoft.com/ado/2009/11/edm" Namespace="S" Alias="Self">
        <EntityType Name="Catalog_Items"><Property Name="Ref_Key" Type="Edm.Guid"/><Property Name="Description" Type="Edm.String"/>
          <Property Name="Unit_Key" Type="Edm.Guid"/><Property Name="Rows" Type="Collection(Self.Catalog_Items_Rows_RowType)"/>
          <NavigationProperty Name="Unit" Relationship="Self.Units" ToRole="End"/>
        </EntityType>
        <EntityType Name="Catalog_Units"><Property Name="Ref_Key" Type="Edm.Guid"/><Property Name="Description" Type="Edm.String"/></EntityType>
        <ComplexType Name="Catalog_Items_Rows_RowType"><Property Name="Unit_Key" Type="Edm.Guid"/></ComplexType>
        <EntityType Name="Catalog_Items_Rows"><Property Name="Unit_Key" Type="Edm.Guid"/><NavigationProperty Name="Unit" Relationship="Self.Units" ToRole="End"/></EntityType>
        <Association Name="Units"><End Role="End" Type="Self.Catalog_Units"/></Association>
        <EntityContainer Name="C"><EntitySet Name="Catalog_Items" EntityType="Self.Catalog_Items"/><EntitySet Name="Catalog_Units" EntityType="Self.Catalog_Units"/></EntityContainer>
        </Schema></Edmx>
    """.trimIndent())

    @Test fun typedReferencesAndNestedRowsResolveWithoutChangingOriginalJson() {
        val raw = JSONObject("""{"Ref_Key":"$guid","Description":"Товар","DataVersion":"secret-version","Unit_Key":"$guid","Rows":[{"Unit_Key":"$guid","Количество":2}]}""")
        val before = raw.toString()
        val outline = CatalogPresentation.outline(raw, "Catalog_Items", schema)
        val reference = ReferenceKey("Catalog_Units", guid)
        assertEquals(setOf(reference), CatalogPresentation.references(outline))
        val result = CatalogPresentation.resolve(outline, mapOf(reference to "Штука"))
        assertEquals("Штука", result.first { it.key == "Unit_Key" }.value)
        assertEquals("Штука", result.first { it.key == "Rows" }.children.single().children.first { it.key == "Unit_Key" }.value)
        assertFalse(result.any { it.key in setOf("Ref_Key", "DataVersion", "Description") })
        assertEquals(before, raw.toString())
    }

    @Test fun emptyAndUnpublishedReferencesDoNotDisplayRawGuid() {
        val raw = JSONObject("""{"Unit_Key":"$EMPTY_REF","Unknown_Key":"$guid","Активен":true}""")
        val result = CatalogPresentation.outline(raw, "Catalog_Items", schema)
        assertEquals("Не указано", result.first { it.key == "Unit_Key" }.value)
        assertFalse(result.any { it.value.contains(guid) })
        assertTrue(CatalogPresentation.references(result).isEmpty())
        assertEquals("Да", result.first { it.key == "Активен" }.value)
    }
}
