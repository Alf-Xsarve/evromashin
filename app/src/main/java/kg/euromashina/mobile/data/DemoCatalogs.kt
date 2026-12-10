package kg.euromashina.mobile.data

import org.json.JSONObject

object DemoCatalogs {
    val products: List<CatalogItem> get() = listOf(
        CatalogItem("demo-scope", "Услуга покупка", isFolder = true),
        CatalogItem("demo-service-1", "Замена масляного фильтра · учебная", "SERVICE-001", parentId = "demo-scope", attributesJson = JSONObject().put("Услуга", true).toString()),
        CatalogItem("demo-parts", "Запчасти · учебные", parentId = "demo-scope", isFolder = true),
        CatalogItem("demo-filters", "Фильтры", parentId = "demo-parts", isFolder = true),
        CatalogItem("demo-product-1", "Масляный фильтр · учебный", "DEMO-001", "demo-filters", attributesJson =
            JSONObject().put("Артикул", "FILTER-001").put("НаименованиеПолное", "Масляный фильтр для учебного автомобиля").put("ЕдиницаИзмерения", "шт.").put("Комментарий", "Учебный товар; в 1С не отправляется").toString()),
        CatalogItem("demo-product-2", "Тормозные колодки · учебные", "DEMO-002", "demo-parts", attributesJson =
            JSONObject().put("Артикул", "BRAKE-002").put("ЕдиницаИзмерения", "комплект").toString()),
        CatalogItem("demo-product-3", "Моторное масло · учебное", "DEMO-003", parentId = "demo-scope", attributesJson = JSONObject().put("Артикул", "OIL-003").put("ЕдиницаИзмерения", "л").toString()),
    )
    val customers: List<CatalogItem> get() = listOf(
        CatalogItem("demo-buyer-group-v7", "Учебная группа", parentId = "demo-buyers", isFolder = true),
        CatalogItem("demo-buyers", "Покупатели", isFolder = true),
        CatalogItem("demo-customer-1", "Учебный покупатель", "DEMO-001", "demo-buyers", attributesJson =
            JSONObject().put("ИНН", "DEMO-123").put("НаименованиеПолное", "Учебный покупатель для проверки приложения").put("Комментарий", "Демонстрационная карточка").put("КонтактнаяИнформация", org.json.JSONArray().put(JSONObject().put("Вид", "Телефон").put("Представление", "Учебный контакт"))).toString()),
        CatalogItem("demo-customer-2", "Второй учебный покупатель", "DEMO-002", "demo-buyers"),
    )
    fun contracts(customerId: String): List<CatalogItem> = listOf(
        CatalogItem("demo-contract-$customerId-1", "Основной договор · учебный", "01", attributesJson =
            JSONObject().put("Owner_Key", customerId).put("Организация_Key", "demo-org").put("ТипЦен_Key", "demo-price").put("НомерДоговора", "01").put("ДатаДоговора", "2026-01-01T00:00:00").toString()),
        CatalogItem("demo-contract-$customerId-2", "Разовый ремонт · учебный", "02", attributesJson =
            JSONObject().put("Owner_Key", customerId).put("Организация_Key", "demo-org").put("ТипЦен_Key", "demo-price").put("НомерДоговора", "02").toString()),
    )
    val references: Map<String,List<CatalogItem>> get() = mapOf(
        "Catalog_Организации" to listOf(CatalogItem("demo-org","Учебная организация")),
        "Catalog_Склады" to listOf(CatalogItem("demo-store","Учебный склад")),
        "Catalog_БанковскиеСчета" to listOf(CatalogItem("demo-bank","Учебный счёт",attributesJson = JSONObject().put("Owner","demo-org").put("Owner_Type","StandardODATA.Catalog_Организации").toString())),
        "Catalog_Валюты" to listOf(CatalogItem("demo-kgs","Сом","417")),
        "Catalog_ТипыЦенНоменклатуры" to listOf(CatalogItem("demo-price","Учебная цена")),
        "Catalog_СтавкиНДС" to listOf(CatalogItem("demo-vat","Без НДС")),
        "Catalog_СтавкиНСП" to listOf(CatalogItem("demo-tax","Без НСП")),
    )
}
