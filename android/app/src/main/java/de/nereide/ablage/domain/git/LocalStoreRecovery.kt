package de.nereide.ablage.domain.git

import java.io.File

/**
 * Resets the bare repository after it has been found unreadable.
 *
 * The ref *file names* under `refs/pending/` are ordinary directory entries and
 * survive a broken object database, so the pending ids can still be named even
 * when their objects can no longer be read — and naming them is all that can be
 * done for them. The source streams belonged to the sharing app and are gone;
 * these items cannot be re-created.
 */
object LocalStoreRecovery {

    /**
     * Deletes [gitDir] outright.
     *
     * @return the ids that were pending, in arrival order, as far as the refs
     *   directory and `packed-refs` can still say
     */
    fun reset(gitDir: File): List<String> {
        val ids = readPendingIds(gitDir)
        gitDir.deleteRecursively()
        return ids
    }

    private fun readPendingIds(gitDir: File): List<String> {
        val loose = runCatching {
            File(gitDir, "refs/pending").listFiles().orEmpty().filter { it.isFile }.map { it.name }
        }.getOrDefault(emptyList())
        val packed = runCatching {
            File(gitDir, "packed-refs").takeIf { it.isFile }?.readLines().orEmpty()
                .mapNotNull { line -> line.substringAfter("refs/pending/", "").trim().takeIf { it.isNotEmpty() } }
        }.getOrDefault(emptyList())
        return (loose + packed).distinct().sorted()
    }
}
