package de.nereide.ablage.ui.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntentTest {

    @Test
    fun `a shared link keeps subject and text apart`() {
        val input = parseShare(subject = "A title", text = "https://example.org/a", uris = emptyList())
        assertEquals("A title", input.title)
        assertEquals("https://example.org/a", input.text)
        assertTrue(input.hasSomething)
    }

    @Test
    fun `blank extras are absent, not empty strings`() {
        val input = parseShare(subject = "   ", text = "", uris = emptyList())
        assertNull(input.title)
        assertNull(input.text)
        assertFalse(input.hasSomething)
    }

    @Test
    fun `files alone are enough`() {
        val input = parseShare(subject = null, text = null, uris = listOf("content://media/1234"))
        assertTrue(input.hasSomething)
        assertEquals(listOf("content://media/1234"), input.uris)
    }

    @Test
    fun `a title alone is not content — the contract refuses it`() {
        assertFalse(parseShare(subject = "only a title", text = null, uris = emptyList()).hasSomething)
    }
}
