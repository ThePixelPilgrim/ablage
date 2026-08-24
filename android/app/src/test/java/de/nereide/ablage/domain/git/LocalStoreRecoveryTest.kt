package de.nereide.ablage.domain.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The spec's "local repo corrupt" row: the ids that cannot be read are named, the
 * bare repository is reset, and the loss is shown. This is the naming-and-reset
 * half; `PushWorker` raises the notification and records the loss for Setup.
 */
class LocalStoreRecoveryTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `the pending ids are named from the refs directory and the store is deleted`() {
        val gitDir = File(tmp.root, "broken.git")
        File(gitDir, "refs/pending").mkdirs()
        File(gitDir, "refs/pending/20260822T090000Z-0002").writeText("0".repeat(40) + "\n")
        File(gitDir, "refs/pending/20260822T080000Z-0001").writeText("1".repeat(40) + "\n")
        // A ref file survives a broken object database — that is the whole point:
        // the ids can still be named when their objects can no longer be read.
        File(gitDir, "objects/ab").mkdirs()
        File(gitDir, "objects/ab/cdef").writeText("not an object")

        val lost = LocalStoreRecovery.reset(gitDir)

        assertEquals(listOf("20260822T080000Z-0001", "20260822T090000Z-0002"), lost)
        assertFalse("the store must be gone so the next share starts clean", gitDir.exists())
    }

    @Test
    fun `a store with nothing pending loses nothing`() {
        val gitDir = File(tmp.root, "empty.git")
        File(gitDir, "objects").mkdirs()
        assertEquals(emptyList<String>(), LocalStoreRecovery.reset(gitDir))
        assertFalse(gitDir.exists())
    }
}
