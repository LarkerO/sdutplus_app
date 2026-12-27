package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

/** Sensitive form fields survive rotation in memory, never in a saved-state Bundle. */
class LoginFormState : ViewModel() {
    var password by mutableStateOf("")
    private var contextKey: String? = null
    fun selectContext(key: String) {
        if (contextKey == key) return
        contextKey = key; password = ""
    }
    override fun onCleared() { password = ""; contextKey = null }
}
