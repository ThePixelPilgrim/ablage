package de.nereide.ablage.domain

/**
 * Where a forge keeps its "add SSH key" page.
 *
 * Copied from Strohhalm and extended: an unknown host gets the Forgejo/Gitea
 * path, which is identical on every instance and is what Ablage actually talks
 * to. Exact host match for the known forges — a suffix match would follow a
 * lookalike host to a login page.
 */
object KeySetupLinks {

    /** The host of an `ssh://user@host[:port]/path` or `user@host:path` remote. */
    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val authority = when {
            trimmed.startsWith("ssh://") -> trimmed.removePrefix("ssh://").substringBefore('/')
            trimmed.contains(':') && !trimmed.contains("://") -> trimmed.substringBefore(':')
            else -> return null
        }
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.takeIf { it.isNotEmpty() && it.contains('.') && !it.contains(' ') }
    }

    fun forRemoteUrl(url: String): String? {
        val host = hostOf(url) ?: return null
        return when (host.lowercase()) {
            "github.com" -> "https://github.com/settings/keys"
            "codeberg.org" -> "https://codeberg.org/user/settings/keys"
            else -> "https://$host/user/settings/keys"
        }
    }
}
