package de.nereide.ablage.domain.item

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

class ItemIdTest {

    @Test
    fun `an id is the UTC stamp and four lowercase hex characters`() {
        val id = ItemId.generate(Instant.parse("2026-08-21T14:15:03Z"), Random(1))
        assertEquals(21, id.value.length)
        assertEquals("20260821T141503Z", id.value.substring(0, 16))
        assertEquals('-', id.value[16])
        assertTrue("suffix: ${id.value}", id.value.substring(17).all { it in "0123456789abcdef" })
    }

    @Test
    fun `created_at and the shard come out of the id`() {
        val id = requireNotNull(ItemId.parse("20260821T141503Z-7f3a"))
        assertEquals("2026-08-21T14:15:03Z", id.createdAt)
        assertEquals("items/2026/08/20260821T141503Z-7f3a", id.relativeDir)
    }

    @Test
    fun `malformed ids are rejected`() {
        assertNotNull(ItemId.parse("20260821T141503Z-7f3a"))
        assertNull("uppercase hex", ItemId.parse("20260821T141503Z-7F3A"))
        assertNull("wrong separator", ItemId.parse("20260821T141503Z_7f3a"))
        assertNull("too short", ItemId.parse("20260821T141503Z-7f3"))
        assertNull("not a date", ItemId.parse("20261321T141503Z-7f3a"))
        assertNull("not an id at all", ItemId.parse("2026-08-21-nope"))
    }

    @Test
    fun `a generated id round-trips through parse`() {
        val generated = ItemId.generate(Instant.parse("2026-01-02T03:04:05Z"), Random(7))
        assertEquals(generated.value, ItemId.parse(generated.value)?.value)
    }
}
