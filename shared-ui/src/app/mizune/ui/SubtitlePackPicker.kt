package app.mizune.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sync.SyncReference
import app.mizune.subs.sources.SubtitlePack
import app.mizune.subs.sources.VideoQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/** Wait for a choice only when the archive doesn't identify a single matching file. */
class SubtitlePackPicker {
    private class Choice(val query: VideoQuery, val files: List<SubtitlePack.Member>, val wholePack: Boolean) {
        val answer = CompletableDeferred<SubtitlePack.Member?>()
    }

    private var pending by mutableStateOf<Choice?>(null)

    suspend fun select(query: VideoQuery, open: () -> InputStream): SubtitlePack.Member? {
        val pack = withContext(Dispatchers.IO) { SubtitlePack.read(open()) }
        val matches = pack.matches(query, null)
        val available = matches.ifEmpty { pack.files }.filter {
            query.language == null || it.language == null || it.language == query.language
        }
        if (available.isEmpty()) throw SubtitlePack.Invalid(tr("No matching language in this ZIP. Turn off Filter by language to see all files."))
        if (matches.isNotEmpty()) available.singleOrNull()?.let { return it }
        val choice = Choice(query, available, matches.isEmpty())
        pending = choice
        return try {
            choice.answer.await()
        } finally {
            if (pending === choice) pending = null
        }
    }

    @Composable
    internal fun Dialog(views: SignInViews) {
        val choice = pending ?: return
        fun cancel() { choice.answer.complete(null) }
        views.Dialog(
            title = tr("Choose a subtitle from the ZIP"),
            mark = null,
            subtitle = listOfNotNull(
                choice.query.show,
                choice.query.season?.let { tr("season {0}", it) },
                choice.query.episode?.let { if (choice.wholePack) tr("no match for episode {0} · showing all files", it) else tr("episode {0}", it) },
            ).joinToString(", "),
            onDismiss = ::cancel,
            actions = {
                Spacer(Modifier.weight(1f))
                views.SecondaryAction(tr("Cancel"), ::cancel)
            },
        ) {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                views.Choices {
                    choice.files.forEach { file ->
                        val detail = listOfNotNull(
                            file.language?.let(::languageLabel),
                            file.episode?.let { tr("Episode {0}", it) },
                            file.path.substringBeforeLast('/', "").ifBlank { null },
                        ).joinToString(" · ")
                        views.Choice(file.name, detail, false, false) { choice.answer.complete(file) }
                    }
                }
            }
        }
    }
}

@Composable
fun rememberSubtitlePackPicker(views: SignInViews): SubtitlePackPicker =
    remember { SubtitlePackPicker() }.also { it.Dialog(views) }

/** The two device pickers share ZIP selection and keep only the chosen episode. */
suspend fun SubtitlePackPicker.chooseLocal(
    sources: SubtitleSources,
    player: TimedPlayer,
    name: String,
    query: () -> VideoQuery,
    open: () -> InputStream,
    reference: () -> SyncReference.Timing?,
    onTrack: (SubtitleTrack) -> Unit,
): String? {
    val archive = name.endsWith(".zip", true)
    if (!archive && !ChosenSubtitles.readable(name)) return tr("Choose an SRT, ASS, SSA, VTT or ZIP file.")
    return try {
        val member = if (archive) select(withContext(Dispatchers.IO) { query() }, open) ?: return null else null
        val filename = member?.filename ?: name
        val track = withContext(Dispatchers.IO) {
            val bytes = member?.bytes ?: open().use { it.readBytes() }
            sources.choose(player.timingKey, filename, bytes)?.also { sources.lineUpChosen(player, it, reference) }
        } ?: return tr("Mizune couldn't read {0}.", filename)
        onTrack(track)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: SubtitlePack.Invalid) {
        e.message?.let { tr(it) }
    } catch (e: Exception) {
        sources.logError("choose subtitle file", e)
        tr("Mizune couldn't read {0}.", name)
    }
}
