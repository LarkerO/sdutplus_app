package cn.bg7qvu.sdutplus.manager

import android.content.Context
import org.json.JSONArray

/** CAS names can differ from the student ID. Keep both fields outside the academic password store. */
class CasCredential(val username: String, val password: String) {
    companion object {
        private fun key(account: String) = "sdut-cas:$account"

        @JvmStatic fun save(context: Context, account: String, username: String, password: String) {
            require(account.isNotBlank() && username.isNotBlank() && password.isNotEmpty())
            CredentialStore.save(context, key(account), JSONArray().put(username).put(password).toString())
        }

        @JvmStatic fun load(context: Context, account: String): CasCredential? {
            val raw = CredentialStore.load(context, key(account)) ?: return null
            return runCatching {
                val fields = JSONArray(raw)
                CasCredential(fields.getString(0), fields.getString(1))
                    .takeIf { it.username.isNotBlank() && it.password.isNotEmpty() }
            }.getOrNull()
        }

        @JvmStatic fun remove(context: Context, account: String) = CredentialStore.remove(context, key(account))
    }
}
