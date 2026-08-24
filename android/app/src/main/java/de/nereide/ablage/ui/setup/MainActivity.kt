package de.nereide.ablage.ui.setup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nereide.ablage.R
import de.nereide.ablage.domain.git.InboxPusher
import de.nereide.ablage.domain.git.OrphanCommitWriter
import de.nereide.ablage.domain.git.PinnedHostKeys
import de.nereide.ablage.domain.git.PushOutcome
import de.nereide.ablage.domain.git.SshTransport
import de.nereide.ablage.domain.git.StreamSource
import de.nereide.ablage.domain.ssh.EncryptedSshKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** SPIKE ONLY — replaced by the Setup screen in the app plan. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keys = EncryptedSshKeyStore(filesDir)
        val prefs = getSharedPreferences("spike", Context.MODE_PRIVATE)
        setContent {
            MaterialTheme {
                Surface {
                    val scope = rememberCoroutineScope()
                    var publicKey by remember { mutableStateOf("…") }
                    val defaultRemote = getString(R.string.spike_default_remote)
                    var remote by remember {
                        mutableStateOf(prefs.getString("remote", defaultRemote) ?: defaultRemote)
                    }
                    var status by remember { mutableStateOf(getString(R.string.spike_idle)) }
                    androidx.compose.runtime.LaunchedEffect(Unit) { publicKey = keys.publicKeyLine() }

                    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.spike_public_key))
                        Text(publicKey, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("ablage public key", publicKey))
                        }) { Text(stringResource(R.string.spike_copy_key)) }

                        OutlinedTextField(
                            value = remote,
                            onValueChange = { remote = it; prefs.edit().putString("remote", it).apply() },
                            label = { Text(stringResource(R.string.spike_remote_label)) },
                            singleLine = true,
                        )
                        Button(onClick = {
                            scope.launch {
                                status = "pushing…"
                                status = withContext(Dispatchers.IO) {
                                    runCatching { pushTestItem(keys, remote) }
                                        .getOrElse { e -> "FAILED: ${e::class.simpleName}: ${e.message}\n${e.cause?.let { c -> "cause: ${c::class.simpleName}: ${c.message}" } ?: ""}" }
                                }
                            }
                        }) { Text(stringResource(R.string.spike_push)) }
                        Text(status, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }

    private suspend fun pushTestItem(keys: EncryptedSshKeyStore, remote: String): String {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = true)
        SshTransport.install(keys.keyPair(), PinnedHostKeys)
        val now = Instant.now()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(now)
        val id = "$stamp-%04x".format((0..0xffff).random())
        val createdAt = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
        val json = """
            {
              "id": "$id",
              "created_at": "$createdAt",
              "source": "ablage-android",
              "title": null,
              "url": null,
              "text": null,
              "comment": "spike push from ${android.os.Build.MODEL}",
              "tags": []
            }
        """.trimIndent() + "\n"
        val gitDir = File(filesDir, "ablage.git")
        OrphanCommitWriter(gitDir).use { writer ->
            writer.writeItem(
                id = id,
                files = mapOf(
                    "item.json" to StreamSource(json.toByteArray().size.toLong()) {
                        json.toByteArray().inputStream()
                    },
                    "files/01-hello.txt" to StreamSource("hello from the phone\n".toByteArray().size.toLong()) {
                        "hello from the phone\n".toByteArray().inputStream()
                    },
                ),
                message = "ablage: $id spike push from ${android.os.Build.MODEL}",
            )
            val outcome = InboxPusher(gitDir).push(remote, id)
            if (outcome is PushOutcome.Pushed) writer.forget(id)
            return "$outcome\nid=$id\nhost key: ${PinnedHostKeys.observed()}\npending: ${writer.pendingIds()}"
        }
    }
}
