package cn.bg7qvu.sdutplus.webview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.tencent.smtt.sdk.CookieManager
import com.tencent.smtt.sdk.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Account- and platform-scoped Cookie isolation on top of Tencent X5 [CookieManager].
 *
 * Replaces `androidx.webkit.ProfileStore` so multi-account and multi-platform isolation
 * works uniformly with offline X5 across all Android versions and OEM WebView implementations.
 */
object X5ProfileCookies {
    private const val PREFS_NAME = "x5_profile_cookies_v1"
    private const val KEY_ACTIVE_OWNERS = "__active_host_owners__"
    private val lock = Any()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun profileKey(profile: String) = "profile:$profile"

    fun hasProfile(context: Context, profile: String): Boolean = synchronized(lock) {
        prefs(context).contains(profileKey(profile))
    }

    fun allProfileNames(context: Context): Set<String> = synchronized(lock) {
        prefs(context).all.keys
            .filter { it.startsWith("profile:") }
            .map { it.removePrefix("profile:") }
            .toSet()
    }

    fun ensureProfile(context: Context, profile: String) = synchronized(lock) {
        val storage = prefs(context)
        val key = profileKey(profile)
        if (!storage.contains(key)) {
            storage.edit().putString(key, "{}").apply()
        }
    }

    private fun readVaultLocked(context: Context, profile: String): JSONObject {
        val raw = prefs(context).getString(profileKey(profile), null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    private fun writeVaultLocked(context: Context, profile: String, vault: JSONObject) {
        prefs(context).edit().putString(profileKey(profile), vault.toString()).apply()
    }

    private fun readOwnersLocked(context: Context): JSONObject {
        val raw = prefs(context).getString(KEY_ACTIVE_OWNERS, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    private fun writeOwnersLocked(context: Context, owners: JSONObject) {
        prefs(context).edit().putString(KEY_ACTIVE_OWNERS, owners.toString()).apply()
    }

    private fun canonicalOrigin(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val defaultPort = (parsed.isHttps && parsed.port == 443) || (!parsed.isHttps && parsed.port == 80)
        val portPart = if (defaultPort) "" else ":${parsed.port}"
        return "${parsed.scheme}://${parsed.host.lowercase()}$portPart"
    }

    private fun normalizeCookieUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val defaultPort = (parsed.isHttps && parsed.port == 443) || (!parsed.isHttps && parsed.port == 80)
        val portPart = if (defaultPort) "" else ":${parsed.port}"
        val path = parsed.encodedPath.ifBlank { "/" }
        val query = parsed.encodedQuery?.let { "?$it" }.orEmpty()
        return "${parsed.scheme}://${parsed.host.lowercase()}$portPart$path$query"
    }

    /**
     * Activate [profile] in X5's [CookieManager] for the given [origins].
     * If a different profile previously owned any of these hosts, expires old host cookies first
     * and restores [profile]'s stored cookies.
     */
    fun activate(
        context: Context,
        profile: String,
        origins: Collection<String>,
        temporary: Boolean = false
    ) {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
        cm?.setAcceptCookie(true)
        synchronized(lock) {
            if (!temporary) ensureProfile(context, profile)
            val owners = readOwnersLocked(context)
            val vault = if (temporary) JSONObject() else readVaultLocked(context, profile)
            var ownersChanged = false

            val normalizedOrigins = origins.mapNotNull(::canonicalOrigin).distinct()
            for (origin in normalizedOrigins) {
                val host = origin.toHttpUrlOrNull()?.host ?: continue
                val previousOwner = owners.optString(host, "")
                if (previousOwner != profile || temporary) {
                    if (cm != null) {
                        expireCookiesForOrigin(cm, origin)
                    }
                    owners.put(host, profile)
                    ownersChanged = true
                }
            }

            if (!temporary && cm != null) {
                val keys = vault.keys()
                while (keys.hasNext()) {
                    val storedUrl = keys.next()
                    val cookieTarget = normalizeCookieUrl(storedUrl)
                    val cookiesArr = vault.optJSONArray(storedUrl) ?: continue
                    for (i in 0 until cookiesArr.length()) {
                        val setCookie = cookiesArr.optString(i)
                        if (setCookie.isNotBlank()) {
                            cm.setCookie(cookieTarget, setCookie)
                        }
                    }
                }
            }
            if (ownersChanged) {
                writeOwnersLocked(context, owners)
            }
        }
        runCatching { cm?.flush() }
    }

    /** Persist live X5 cookies for [url] (and optional [extraUrls]) into [profile]'s isolated vault. */
    fun snapshot(
        context: Context,
        profile: String,
        urls: Collection<String>,
        temporary: Boolean = false
    ) {
        if (temporary) return
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        runCatching { cm.flush() }
        synchronized(lock) {
            val vault = readVaultLocked(context, profile)
            val owners = readOwnersLocked(context)
            var ownersChanged = false
            for (rawUrl in urls) {
                val origin = canonicalOrigin(rawUrl) ?: continue
                val host = origin.toHttpUrlOrNull()?.host ?: continue
                if (owners.optString(host, "") !in setOf("", profile)) continue
                if (owners.optString(host, "") != profile) {
                    owners.put(host, profile)
                    ownersChanged = true
                }
                val header = cm.getCookie(normalizeCookieUrl(rawUrl)).orEmpty().trim()
                if (header.isNotEmpty()) {
                    val previousAttrs = linkedMapOf<String, String>()
                    val existing = vault.optJSONArray(origin)
                    if (existing != null) {
                        for (i in 0 until existing.length()) {
                            val entry = existing.optString(i)
                            val name = entry.substringBefore('=').trim().lowercase()
                            val attrs = entry.substringAfter(';', "").trim()
                            if (name.isNotEmpty() && attrs.isNotEmpty()) {
                                previousAttrs[name] = attrs
                            }
                        }
                    }
                    val list = JSONArray()
                    header.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
                        val name = pair.substringBefore('=').trim().lowercase()
                        val preserved = previousAttrs[name]?.takeIf { it.isNotBlank() } ?: "Path=/"
                        list.put("$pair; $preserved")
                    }
                    vault.put(origin, list)
                }
            }
            writeVaultLocked(context, profile, vault)
            if (ownersChanged) writeOwnersLocked(context, owners)
        }
    }

    fun setCookie(context: Context, profile: String, url: String, setCookieHeader: String) {
        val origin = canonicalOrigin(url) ?: url
        val cookieUrl = normalizeCookieUrl(url)
        val host = url.toHttpUrlOrNull()?.host?.lowercase()
        val cookieName = setCookieHeader.substringBefore('=').trim()
        if (cookieName.isEmpty()) return

        var updateLive = false
        synchronized(lock) {
            ensureProfile(context, profile)
            val vault = readVaultLocked(context, profile)
            val existing = vault.optJSONArray(origin) ?: JSONArray()
            val updated = JSONArray()
            for (i in 0 until existing.length()) {
                val entry = existing.optString(i)
                if (!entry.substringBefore('=').trim().equals(cookieName, ignoreCase = true)) {
                    updated.put(entry)
                }
            }
            updated.put(setCookieHeader)
            vault.put(origin, updated)
            writeVaultLocked(context, profile, vault)

            val owners = readOwnersLocked(context)
            if (host != null) {
                val currentOwner = owners.optString(host, "")
                if (currentOwner.isEmpty() || currentOwner == profile) {
                    owners.put(host, profile)
                    writeOwnersLocked(context, owners)
                    updateLive = true
                }
            }
        }
        if (updateLive) {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setCookie(cookieUrl, setCookieHeader)
                cm.flush()
            }
        }
    }

    suspend fun setCookieAsync(context: Context, profile: String, url: String, setCookieHeader: String): Boolean {
        val cookieName = setCookieHeader.substringBefore('=').trim()
        if (cookieName.isEmpty()) return false
        setCookie(context, profile, url, setCookieHeader)
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return true
        val cookieUrl = normalizeCookieUrl(url)
        val host = url.toHttpUrlOrNull()?.host?.lowercase()
        val activeForProfile = synchronized(lock) {
            host != null && readOwnersLocked(context).optString(host, "") == profile
        }
        if (!activeForProfile) return true
        // TBS CookieManager.setCookie(url, value, ValueCallback) queues without firing the callback
        // while X5 core is mid-init, and skips syncing fallback sys WebView instances. Bound the wait
        // on the main thread and ensure the 2-arg setCookie + flush path is always committed.
        val callbackResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            kotlinx.coroutines.withTimeoutOrNull(1500L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    try {
                        cm.setCookie(cookieUrl, setCookieHeader) { accepted ->
                            runCatching { cm.flush() }
                            if (cont.isActive) cont.resume(accepted ?: true)
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(true)
                    }
                }
            }
        }
        if (callbackResult == null) {
            runCatching {
                cm.setAcceptCookie(true)
                cm.setCookie(cookieUrl, setCookieHeader)
                cm.flush()
            }
        }
        return callbackResult ?: true
    }

    /**
     * Read cookies matching [url] for [profile].
     * Prefers live X5 [CookieManager] when [profile] currently owns [url]'s host, falling back to stored vault.
     */
    fun getCookie(context: Context, profile: String, url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase()
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()

        val liveOwnerMatches = synchronized(lock) {
            readOwnersLocked(context).optString(host, "") == profile
        }
        if (liveOwnerMatches && cm != null) {
            val live = runCatching { cm.getCookie(url) }.getOrNull()?.trim()
            if (!live.isNullOrEmpty()) return live
        }

        synchronized(lock) {
            val vault = readVaultLocked(context, profile)
            val pairs = linkedMapOf<String, String>()
            val keys = vault.keys()
            while (keys.hasNext()) {
                val storedOrigin = keys.next()
                val originHost = storedOrigin.toHttpUrlOrNull()?.host?.lowercase() ?: continue
                if (host == originHost || host.endsWith(".$originHost") || originHost.endsWith(".$host")) {
                    val arr = vault.optJSONArray(storedOrigin) ?: continue
                    for (i in 0 until arr.length()) {
                        val raw = arr.optString(i).substringBefore(';').trim()
                        val name = raw.substringBefore('=').trim()
                        val value = raw.substringAfter('=', "").trim()
                        if (name.isNotEmpty()) {
                            pairs[name] = value
                        }
                    }
                }
            }
            if (pairs.isEmpty()) return null
            return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }

    fun deleteProfile(context: Context, profile: String): Boolean {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
        synchronized(lock) {
            val vault = readVaultLocked(context, profile)
            val owners = readOwnersLocked(context)
            var ownersChanged = false

            if (cm != null) {
                val keys = vault.keys()
                while (keys.hasNext()) {
                    val origin = keys.next()
                    val host = origin.toHttpUrlOrNull()?.host?.lowercase()
                    if (host != null && owners.optString(host, "") == profile) {
                        expireCookiesForOrigin(cm, origin)
                    }
                }
            }

            val hostKeys = mutableListOf<String>()
            val ownerIter = owners.keys()
            while (ownerIter.hasNext()) {
                val h = ownerIter.next()
                if (owners.optString(h, "") == profile) {
                    hostKeys += h
                }
            }
            for (h in hostKeys) {
                if (cm != null) {
                    expireCookiesForOrigin(cm, "https://$h")
                    expireCookiesForOrigin(cm, "http://$h")
                }
                owners.remove(h)
                ownersChanged = true
            }

            if (ownersChanged) writeOwnersLocked(context, owners)
            prefs(context).edit().remove(profileKey(profile)).apply()
        }
        runCatching { cm?.flush() }
        return true
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }

    private fun expireCookiesForOrigin(cm: CookieManager, origin: String) {
        val parsed = origin.toHttpUrlOrNull()
        val candidates = buildList {
            add(origin)
            add("$origin/")
            if (parsed != null) {
                val parts = parsed.host.split('.')
                if (parts.size >= 3) {
                    val parentDomain = parts.drop(1).joinToString(".")
                    add("${parsed.scheme}://$parentDomain/")
                }
            }
        }.distinct()

        for (target in candidates) {
            val existing = runCatching { cm.getCookie(target) }.getOrNull().orEmpty()
            if (existing.isBlank()) continue
            val host = target.toHttpUrlOrNull()?.host
            val parts = host?.split('.').orEmpty()
            val rootDomain = if (parts.size >= 3) parts.drop(1).joinToString(".") else host
            existing.split(';').forEach { part ->
                val name = part.substringBefore('=').trim()
                if (name.isNotEmpty()) {
                    cm.setCookie(target, "$name=; Max-Age=0; Path=/")
                    if (!rootDomain.isNullOrBlank()) {
                        cm.setCookie(target, "$name=; Max-Age=0; Domain=.$rootDomain; Path=/")
                        cm.setCookie(target, "$name=; Max-Age=0; Domain=$rootDomain; Path=/")
                    }
                }
            }
        }
    }
}

/**
 * Drop-in `@JavascriptInterface` bridge matching `WebViewCompat.addWebMessageListener`'s
 * `window.<bridgeName>.postMessage(string)` JS call signature.
 */
class X5PostMessageBridge(
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onMessage: (String) -> Unit
) {
    @JavascriptInterface
    fun postMessage(data: String?) {
        val payload = data ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onMessage(payload)
        } else {
            mainHandler.post { onMessage(payload) }
        }
    }
}

fun WebView.installX5MessageBridge(name: String, onMessage: (String) -> Unit) {
    addJavascriptInterface(X5PostMessageBridge(onMessage = onMessage), name)
}

fun WebView.injectGuardedScript(guardKey: String, scriptBody: String) {
    val safeKey = JSONObject.quote(guardKey)
    val wrapped = "(() => { if (window[$safeKey]) return; window[$safeKey] = true; $scriptBody })();"
    evaluateJavascript(wrapped, null)
}
