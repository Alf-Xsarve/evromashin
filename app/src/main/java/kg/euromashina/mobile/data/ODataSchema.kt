package kg.euromashina.mobile.data

import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

data class ODataType(val properties: Map<String, String>, val references: Map<String, String>, val base: String = "")

data class ODataSchema(
    val fields: Map<String, Set<String>>,
    val sets: Map<String, String> = emptyMap(),
    val types: Map<String, ODataType> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
) {
    fun canonical(raw: String): String {
        val name = raw.removePrefix("Collection(").removeSuffix(")")
        val namespace = name.substringBeforeLast('.', "")
        return if (namespace.isBlank()) name else "${aliases[namespace] ?: namespace}.${name.substringAfterLast('.')}"
    }

    private fun hierarchy(type: String): List<ODataType> {
        val result = mutableListOf<ODataType>()
        val seen = mutableSetOf<String>()
        var name = canonical(type)
        while (name.isNotBlank() && seen.add(name)) {
            val definition = types[name] ?: break
            result += definition
            name = definition.base
        }
        return result
    }

    fun propertyType(type: String, field: String): String = hierarchy(type).firstNotNullOfOrNull { it.properties[field] }.orEmpty()
    fun collectionFor(type: String): String? = sets.entries.firstOrNull { it.value == canonical(type) }?.key
    fun referenceType(type: String, field: String): String? {
        val name = field.removeSuffix("_Key")
        hierarchy(type).firstNotNullOfOrNull { it.references[name] }?.let { return it }
        if (type.endsWith("_RowType")) return hierarchy(type.removeSuffix("_RowType")).firstNotNullOfOrNull { it.references[name] }
        return null
    }

    companion object {
        fun parse(xml: String): ODataSchema {
            require(!xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true)) { "Небезопасное описание метаданных" }
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
            val document = factory.newDocumentBuilder().parse(xml.byteInputStream())
            fun Element.elements(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
            val nodes = document.getElementsByTagNameNS("*", "Schema")
            val schemas = (0 until nodes.length).map { nodes.item(it) as Element }
            val aliases = buildMap {
                schemas.forEach { schema ->
                    val ns = schema.getAttribute("Namespace")
                    put(ns, ns)
                    if (schema.hasAttribute("Alias")) put(schema.getAttribute("Alias"), ns)
                }
            }
            val normalizer = ODataSchema(emptyMap(), aliases = aliases)
            val associations = mutableMapOf<String, Map<String, String>>()
            schemas.forEach { schema ->
                schema.elements().filter { it.localName == "Association" }.forEach { association ->
                    associations["${schema.getAttribute("Namespace")}.${association.getAttribute("Name")}"] = association.elements()
                        .filter { it.localName == "End" }.associate { it.getAttribute("Role") to normalizer.canonical(it.getAttribute("Type")) }
                }
            }
            val types = mutableMapOf<String, ODataType>()
            schemas.forEach { schema ->
                schema.elements().filter { it.localName in setOf("EntityType", "ComplexType") }.forEach { type ->
                    val properties = type.elements().filter { it.localName == "Property" }.associate {
                        it.getAttribute("Name") to normalizer.canonical(it.getAttribute("Type"))
                    }
                    val references = type.elements().filter { it.localName == "NavigationProperty" }.mapNotNull { nav ->
                        val target = if (nav.hasAttribute("Type")) normalizer.canonical(nav.getAttribute("Type")) else
                            associations[normalizer.canonical(nav.getAttribute("Relationship"))]?.get(nav.getAttribute("ToRole"))
                        target?.let { nav.getAttribute("Name") to it }
                    }.toMap()
                    types["${schema.getAttribute("Namespace")}.${type.getAttribute("Name")}"] = ODataType(properties, references,
                        normalizer.canonical(type.getAttribute("BaseType")))
                }
            }
            val entitySets = document.getElementsByTagNameNS("*", "EntitySet")
            val sets = (0 until entitySets.length).map { entitySets.item(it) as Element }.filter {
                Regex("^[\\p{L}_][\\p{L}\\p{N}_]*$").matches(it.getAttribute("Name"))
            }.associate { it.getAttribute("Name") to normalizer.canonical(it.getAttribute("EntityType")) }
            require(sets.isNotEmpty()) { "В ответе нет объектов OData. Проверьте адрес и публикацию" }
            val schema = ODataSchema(emptyMap(), sets, types, aliases)
            return schema.copy(fields = sets.mapValues { (_, type) -> schema.hierarchy(type).flatMap { it.properties.keys }.toSet() })
        }
    }
}
