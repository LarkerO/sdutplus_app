package cn.bg7qvu.sdutplus.ui.screen

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LoginFormStateTest {
    @Test
    fun rotationKeepsFormButSchoolOrAdapterChangeClearsSensitiveFields() {
        val store = ViewModelStore()
        val factory = ViewModelProvider.NewInstanceFactory()
        try {
            val state = ViewModelProvider(store, factory)[LoginFormState::class.java]
            state.selectContext("school:1/adapter:1")
            state.password = "synthetic-password"

            val recreated = ViewModelProvider(store, factory)[LoginFormState::class.java]
            assertSame(state, recreated)
            recreated.selectContext("school:1/adapter:1")
            assertEquals("synthetic-password", recreated.password)

            state.selectContext("school:2/adapter:1")
            assertEquals("", state.password)

            state.password = "synthetic-password"
            state.selectContext("school:2/adapter:2")
            assertEquals("", state.password)

            state.password = "synthetic-password"
            store.clear()
            assertEquals("", state.password)
        } finally {
            store.clear()
        }
    }
}
