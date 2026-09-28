package com.alex.rusmap.data

import com.alex.rusmap.data.signals.SignalKeyStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignalKeyStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `the key is kept in its own private file and can be removed`() = runTest {
        val file = File(tmp.root, "no_backup/signal-api-key")
        val store = SignalKeyStore(file)
        assertNull(store.state.value.key)
        assertTrue(store.save("  abcDEF123-_.  "))
        assertEquals(SignalKeyStore.State("abcDEF123-_.", enteredInApp = true), store.state.value)
        assertEquals("abcDEF123-_.", store.key.first())
        assertEquals("abcDEF123-_.", file.readText())
        assertEquals("abcDEF123-_.", SignalKeyStore(file).state.value.key, "read again after a restart")
        assertTrue(store.save(null))
        assertEquals(SignalKeyStore.State(null, enteredInApp = false), store.state.value)
        assertFalse(file.exists())
    }

    @Test
    fun `only printable keys without spaces are accepted, and a build-time key is the fallback`() = runTest {
        assertNull(SignalKeyStore.normalize("two words"))
        assertNull(SignalKeyStore.normalize("ключ"))
        assertNull(SignalKeyStore.normalize(""))
        assertNull(SignalKeyStore.normalize("x".repeat(SignalKeyStore.MAX_KEY_LENGTH + 1)))
        val store = SignalKeyStore(File(tmp.root, "k"), buildTimeKey = "from-build")
        assertEquals(SignalKeyStore.State("from-build", enteredInApp = false), store.state.value)
        store.save("entered")
        assertEquals(SignalKeyStore.State("entered", enteredInApp = true), store.state.value, "the key entered in the app wins")
        store.save(null)
        assertEquals("from-build", store.state.value.key)
    }
}
