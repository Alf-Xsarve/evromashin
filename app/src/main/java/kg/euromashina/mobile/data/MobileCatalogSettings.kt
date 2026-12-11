package kg.euromashina.mobile.data

import org.json.JSONObject
import java.io.IOException

data class MobileCatalogSettings(val settingsId: String, val products: Set<String>, val customers: Set<String>) {
    companion object {
        fun parse(body: String): MobileCatalogSettings {
            val json = JSONObject(body)
            require(json.getInt("schemaVersion") == 2) { "Обновите расширение мобильных настроек до версии 3.0.0" }
            fun id(value: String): String = value.lowercase().also {
                require(ODataClient.GUID.matches(it) && it != EMPTY_REF) { "Некорректная ссылка в мобильных настройках 1С" }
            }
            fun items(name: String): Set<String> {
                val rows = json.getJSONArray(name)
                require(rows.length() <= 100_000) { "Слишком много элементов в мобильных настройках" }
                return (0 until rows.length()).map { id(rows.getJSONObject(it).getString("id")) }.toSet()
            }
            return MobileCatalogSettings(id(json.getString("settingsId")), items("products"), items("customers"))
        }
    }
}

class MobileSettingsException(val status: Int) : IOException(when (status) {
    401 -> "1С отклонила учётные данные HTTP-сервиса настроек"
    403 -> "Доступ к мобильным настройкам запрещён. Проверьте пользователя, сохранение настроек и роль в 1С"
    404 -> "HTTP-сервис мобильных настроек не найден. Установите расширение 3.0.0 и опубликуйте его HTTP-сервис"
    in 300..399 -> "HTTP-сервис настроек перенаправляет запрос. Проверьте адрес публикации"
    else -> "Не удалось получить мобильные настройки: HTTP $status"
})
