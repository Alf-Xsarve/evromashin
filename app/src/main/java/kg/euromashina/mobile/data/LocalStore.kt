package kg.euromashina.mobile.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class CachedRecord(val rawJson: String, val updatedAt: Long)
data class CachedLabel(val label: String, val updatedAt: Long)

class LocalStore(context: Context, databaseName: String) : SQLiteOpenHelper(context, databaseName, null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE invoices (id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE catalog (kind TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, code TEXT NOT NULL, parent_id TEXT NOT NULL DEFAULT '', is_folder INTEGER NOT NULL DEFAULT 0, attributes TEXT NOT NULL DEFAULT '{}', PRIMARY KEY(kind,id))")
        createCacheTables(db)
        createPriceTable(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE catalog ADD COLUMN parent_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE catalog ADD COLUMN is_folder INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE catalog ADD COLUMN attributes TEXT NOT NULL DEFAULT '{}'")
            createCacheTables(db)
        }
        if (oldVersion < 3) createPriceTable(db)
    }

    private fun createPriceTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS price_records (organization TEXT, price_type TEXT, item TEXT, period TEXT, payload TEXT NOT NULL, PRIMARY KEY(organization,price_type,item,period))")
    }

    private fun createCacheTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS catalog_details (collection TEXT NOT NULL, id TEXT NOT NULL, payload TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(collection,id))")
        db.execSQL("CREATE TABLE IF NOT EXISTS reference_labels (collection TEXT NOT NULL, id TEXT NOT NULL, label TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(collection,id))")
        db.execSQL("CREATE TABLE IF NOT EXISTS cache_metadata (key TEXT PRIMARY KEY, value INTEGER NOT NULL)")
    }

    fun invoices(): List<Invoice> = readableDatabase.rawQuery("SELECT payload FROM invoices ORDER BY rowid DESC", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(InvoiceJson.decode(cursor.getString(0))) }
    }

    fun recoverSending() {
        invoices().filter { it.status == InvoiceStatus.SENDING }.forEach { save(it.copy(status = InvoiceStatus.UNCERTAIN,message = "Приложение закрылось во время отправки. Нужна сверка с 1С")) }
    }

    fun save(invoice: Invoice) {
        val values = ContentValues().apply { put("id", invoice.id); put("payload", InvoiceJson.encode(invoice)) }
        check(writableDatabase.insertWithOnConflict("invoices", null, values, SQLiteDatabase.CONFLICT_REPLACE) >= 0) { "Не удалось сохранить счёт на устройстве" }
    }

    fun catalog(kind: String): List<CatalogItem> = readableDatabase.query(
        "catalog", arrayOf("id", "name", "code", "parent_id", "is_folder", "attributes"), "kind=?", arrayOf(kind), null, null, "is_folder DESC, name COLLATE NOCASE",
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(CatalogItem(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getInt(4) != 0, cursor.getString(5))) } }

    /** Apply newly received permissions before showing or refreshing cached rows. */
    fun restrictCatalogs(settings: MobileCatalogSettings) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((kind, ids) in listOf("products" to settings.products, "customers" to settings.customers)) {
                catalog(kind).filter { it.isFolder || it.id.lowercase() !in ids }.forEach {
                    db.delete("catalog", "kind=? AND id=?", arrayOf(kind, it.id))
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun catalogName(collection: String, id: String): String? {
        val kind = when (collection) { CatalogKind.PRODUCTS.entity -> "products"; CatalogKind.CUSTOMERS.entity -> "customers"; else -> return null }
        return readableDatabase.rawQuery("SELECT name FROM catalog WHERE kind=? AND id=?", arrayOf(kind, id)).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    fun lastCatalogSync(): Long = readableDatabase.rawQuery("SELECT value FROM cache_metadata WHERE key='catalog_sync'", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    fun details(collection: String, id: String): CachedRecord? = readableDatabase.rawQuery(
        "SELECT payload,updated_at FROM catalog_details WHERE collection=? AND id=?", arrayOf(collection, id),
    ).use { if (it.moveToFirst()) CachedRecord(it.getString(0), it.getLong(1)) else null }

    fun saveDetails(collection: String, id: String, payload: String) {
        val values = ContentValues().apply { put("collection", collection); put("id", id); put("payload", payload); put("updated_at", System.currentTimeMillis()) }
        writableDatabase.insertWithOnConflict("catalog_details", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM catalog_details WHERE rowid NOT IN (SELECT rowid FROM catalog_details ORDER BY updated_at DESC LIMIT 500)")
    }

    fun label(collection: String, id: String): CachedLabel? = readableDatabase.rawQuery(
        "SELECT label,updated_at FROM reference_labels WHERE collection=? AND id=?", arrayOf(collection, id),
    ).use { if (it.moveToFirst()) CachedLabel(it.getString(0), it.getLong(1)) else null }

    fun saveLabels(collection: String, labels: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            labels.forEach { (id, label) ->
                val values = ContentValues().apply { put("collection", collection); put("id", id); put("label", label); put("updated_at", System.currentTimeMillis()) }
                db.insertWithOnConflict("reference_labels", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.execSQL("DELETE FROM reference_labels WHERE rowid NOT IN (SELECT rowid FROM reference_labels ORDER BY updated_at DESC LIMIT 2000)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun contracts(customerId: String): List<CatalogItem> = catalog("contracts:$customerId")

    fun replaceContracts(customerId: String, rows: List<CatalogItem>) {
        require(rows.all { !it.isFolder && it.attribute("Owner_Key").equals(customerId, ignoreCase = true) })
        val kind = "contracts:$customerId"
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("catalog", "kind=?", arrayOf(kind))
            rows.forEach { item ->
                val values = ContentValues().apply {
                    put("kind", kind); put("id", item.id); put("name", item.name); put("code", item.code)
                    put("parent_id", item.parentId); put("is_folder", 0); put("attributes", item.attributesJson)
                }
                db.insertOrThrow("catalog", null, values)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun priceCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM price_records",null).use { it.moveToFirst(); it.getInt(0) }
    fun references(): Map<String,List<CatalogItem>> = EXCHANGE_CATALOGS.associateWith { catalog("reference:$it") }
    fun cachedPrice(item: String, organization: String, priceType: String, date: String, currency: String): PriceQuote? {
        val day = date.take(10)
        val row = readableDatabase.rawQuery("SELECT payload FROM price_records WHERE item=? AND organization=? AND price_type=? AND period<=? ORDER BY period DESC LIMIT 1", arrayOf(item,organization,priceType,"${day}T23:59:59")).use {
            if (it.moveToFirst()) org.json.JSONObject(it.getString(0)) else null
        }
        if (row != null && row.getString("Валюта_Key").equals(currency,true)) {
            val price = row.get("Цена").toString().toBigDecimal()
            return PriceQuote(item,organization,priceType,row.getString("Period"),currency,currency,price,price.setScale(2,java.math.RoundingMode.HALF_UP),asOfDate=day)
        }
        return details(PRICES_ENTITY,priceKey(item,organization,priceType,date,currency))?.let { PriceQuote.fromJson(org.json.JSONObject(it.rawJson)) }
    }
    fun saveQuote(quote: PriceQuote, date: String) = saveDetails(PRICES_ENTITY,priceKey(quote.item,quote.organization,quote.priceType,date,quote.documentCurrency),quote.json().toString())
    private fun priceKey(item: String, organization: String, type: String, date: String, currency: String) = "$item|$organization|$type|${date.take(10)}|$currency"

    fun replaceCatalogs(products: List<CatalogItem>, customers: List<CatalogItem>, references: Map<String,List<CatalogItem>> = emptyMap(), prices: List<org.json.JSONObject>? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((kind, items) in (listOf("products" to products, "customers" to customers) + references.map { "reference:${it.key}" to it.value })) {
                db.delete("catalog", "kind=?", arrayOf(kind))
                items.forEach { item ->
                    val values = ContentValues().apply {
                        put("kind", kind); put("id", item.id); put("name", item.name); put("code", item.code)
                        put("parent_id", item.parentId); put("is_folder", if (item.isFolder) 1 else 0); put("attributes", item.attributesJson)
                    }
                    db.insertOrThrow("catalog", null, values)
                }
            }
            if (prices != null) {
                db.delete("price_records",null,null)
                db.delete("catalog_details","collection=?",arrayOf(PRICES_ENTITY))
                prices.forEach { row ->
                    val values = ContentValues().apply { put("organization",row.getString("Организация_Key")); put("price_type",row.getString("ТипЦен_Key")); put("item",row.getString("Номенклатура_Key")); put("period",row.getString("Period")); put("payload",row.toString()) }
                    db.insertOrThrow("price_records",null,values)
                }
            }
            db.execSQL("INSERT OR REPLACE INTO cache_metadata(key,value) VALUES('catalog_sync',?)", arrayOf(System.currentTimeMillis()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
