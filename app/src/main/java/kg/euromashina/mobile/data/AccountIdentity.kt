package kg.euromashina.mobile.data

import java.security.MessageDigest

/** Local data belongs to a specific publication and login, never to a password. */
data class AccountIdentity(val publication: String, val username: String) {
    val isProgrammer: Boolean get() = isProgrammerName(username)
    val databaseName: String get() {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$publication\n$username".toByteArray(Charsets.UTF_8))
        return "account-${digest.joinToString("") { "%02x".format(it.toInt() and 255) }}.db"
    }

    companion object {
        const val DEVELOPMENT_URL = "http://rdp.it-help.kg:85/EM/"

        fun create(settings: ConnectionSettings, allowDevelopmentHttp: Boolean = false): AccountIdentity {
            val username = settings.username.trim()
            require(username.isNotEmpty() && username.none { it == ':' || it == '\r' || it == '\n' }) {
                "Введите имя пользователя 1С без двоеточия и перевода строки"
            }
            return AccountIdentity(ODataClient.normalizeUrl(settings.url, allowDevelopmentHttp).toString(), username)
        }
    }
}

fun isProgrammerName(username: String): Boolean = username.trim().equals("Программист", ignoreCase = true)
