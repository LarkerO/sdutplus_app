package cn.bg7qvu.sdutplus.lysoft

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Thread-safe persistent OkHttp [CookieJar] that serializes cookies for the offline X5
 * light-app container before loading a campus service.
 */
class PersistentCookieStore(
    initialRecords: List<StoredCookieRecord> = emptyList(),
    private val onCookiesChanged: ((List<StoredCookieRecord>) -> Unit)? = null
) : CookieJar {

    data class StoredCookieRecord(
        val name: String,
        val value: String,
        val domain: String,
        val path: String = "/",
        val expiresAt: Long = PERSISTENT_MAX_AGE,
        val secure: Boolean = false,
        val httpOnly: Boolean = false,
        val hostOnly: Boolean = true
    ) {
        fun identityKey(): String = "${domain.lowercase()}\t$path\t$name"

        fun toOkHttpCookie(): Cookie? = try {
            val builder = Cookie.Builder()
                .name(name)
                .value(value)
                .path(path.ifBlank { "/" })
                .expiresAt(expiresAt)
            if (hostOnly) {
                builder.hostOnlyDomain(domain)
            } else {
                builder.domain(domain.trimStart('.'))
            }
            if (secure) builder.secure()
            if (httpOnly) builder.httpOnly()
            builder.build()
        } catch (_: Exception) {
            null
        }

        fun toSetCookieHeader(): String = buildString {
            append(name).append('=').append(value)
            append("; Path=").append(path.ifBlank { "/" })
            if (!hostOnly && domain.isNotBlank()) {
                append("; Domain=").append(domain.trimStart('.'))
            }
            if (secure) append("; Secure")
            if (httpOnly) append("; HttpOnly")
        }

        companion object {
            const val PERSISTENT_MAX_AGE = 253402300799999L

            fun fromOkHttpCookie(cookie: Cookie): StoredCookieRecord = StoredCookieRecord(
                name = cookie.name,
                value = cookie.value,
                domain = cookie.domain,
                path = cookie.path,
                expiresAt = cookie.expiresAt,
                secure = cookie.secure,
                httpOnly = cookie.httpOnly,
                hostOnly = cookie.hostOnly
            )
        }
    }

    private val lock = Any()
    private val records = LinkedHashMap<String, StoredCookieRecord>()

    init {
        val now = System.currentTimeMillis()
        for (rec in initialRecords) {
            if (rec.expiresAt > now) {
                records[rec.identityKey()] = rec
            }
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        var snapshot: List<StoredCookieRecord>? = null
        synchronized(lock) {
            val now = System.currentTimeMillis()
            for (cookie in cookies) {
                val rec = StoredCookieRecord.fromOkHttpCookie(cookie)
                val key = rec.identityKey()
                if (cookie.expiresAt <= now || cookie.value.isEmpty() && cookie.expiresAt < now + 1000) {
                    records.remove(key)
                } else {
                    records[key] = rec
                }
            }
            records.entries.removeIf { it.value.expiresAt <= now }
            snapshot = records.values.toList()
        }
        snapshot?.let { onCookiesChanged?.invoke(it) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            records.entries.removeIf { it.value.expiresAt <= now }
            return records.values.mapNotNull { rec ->
                rec.toOkHttpCookie()?.takeIf { it.matches(url) }
            }
        }
    }

    fun exportRecords(): List<StoredCookieRecord> = synchronized(lock) {
        val now = System.currentTimeMillis()
        records.values.filter { it.expiresAt > now }
    }

    fun importRecords(newRecords: List<StoredCookieRecord>) {
        synchronized(lock) {
            records.clear()
            val now = System.currentTimeMillis()
            for (rec in newRecords) {
                if (rec.expiresAt > now) {
                    records[rec.identityKey()] = rec
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            records.clear()
        }
        onCookiesChanged?.invoke(emptyList())
    }

    fun describeCookies(): List<String> = exportRecords().map { rec ->
        "${rec.domain}${rec.path} : ${rec.name}=${rec.value}"
    }
}
