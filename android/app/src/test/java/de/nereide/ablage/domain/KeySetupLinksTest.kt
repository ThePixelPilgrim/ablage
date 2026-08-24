package de.nereide.ablage.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeySetupLinksTest {

    @Test
    fun `the host comes out of an ssh url, with or without a port`() {
        assertEquals("code.nereide.de", KeySetupLinks.hostOf("ssh://git@code.nereide.de/u/r.git"))
        assertEquals("code.nereide.de", KeySetupLinks.hostOf("ssh://git@code.nereide.de:2222/u/r.git"))
    }

    @Test
    fun `scp-style remotes are understood too`() {
        assertEquals("github.com", KeySetupLinks.hostOf("git@github.com:user/repo.git"))
    }

    @Test
    fun `nonsense has no host`() {
        assertNull(KeySetupLinks.hostOf("   "))
        assertNull(KeySetupLinks.hostOf("not a url"))
    }

    @Test
    fun `known forges get their own page`() {
        assertEquals("https://github.com/settings/keys", KeySetupLinks.forRemoteUrl("git@github.com:u/r.git"))
        assertEquals(
            "https://codeberg.org/user/settings/keys",
            KeySetupLinks.forRemoteUrl("ssh://git@codeberg.org/u/r.git"),
        )
    }

    @Test
    fun `anything else gets the generic Forgejo path, which is right on every instance`() {
        assertEquals(
            "https://code.nereide.de/user/settings/keys",
            KeySetupLinks.forRemoteUrl("ssh://git@code.nereide.de:2222/u/r.git"),
        )
        assertNull(KeySetupLinks.forRemoteUrl(""))
    }
}
