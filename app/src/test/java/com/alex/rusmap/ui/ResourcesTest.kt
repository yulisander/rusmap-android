package com.alex.rusmap.ui

import com.alex.rusmap.BuildConfig
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Static checks of the shipped resources and manifest (run on the JVM from the module directory). */
class ResourcesTest {
    private fun parse(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))

    @Test
    fun `application id is com_alex_rusmap`() {
        assertEquals("com.alex.rusmap", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `default ui strings are russian`() {
        val doc = parse("src/main/res/values/strings.xml")
        val strings = doc.getElementsByTagName("string")
        var checked = 0
        for (i in 0 until strings.length) {
            val element = strings.item(i) as Element
            val name = element.getAttribute("name")
            if (element.getAttribute("translatable") == "false") continue // brand names, "2D/3D", file-name patterns
            val text = element.textContent
            val words = text.replace(Regex("""%(\d+\$)?[sdf]"""), "")
            if (words.none { it.isLetter() }) continue // pure format strings such as "%1${'$'}s · %2${'$'}s"
            assertTrue(words.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC }, "string '$name' is not Russian: $text")
            checked++
        }
        assertTrue(checked > 300, "expected a complete Russian string table, got $checked")
        assertFalse(File("src/main/res/values-en").exists(), "Russian is the default and only UI language")
    }

    @Test
    fun `manifest keeps privacy and security defaults`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
        assertFalse(manifest.contains("ACCESS_BACKGROUND_LOCATION"))
        assertFalse(manifest.contains("usesCleartextTraffic=\"true\""))
        val nsc = File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("cleartextTrafficPermitted=\"false\""))
        assertFalse(nsc.contains("cleartextTrafficPermitted=\"true\""))
    }
}
