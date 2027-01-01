package app.mizune.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.ui.SectionLabel
import app.mizune.ui.languageLabel
import app.mizune.ui.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/** Offer the selected languages. Keep previously downloaded models accessible for removal. */
@Composable
internal fun PictureModels(app: DesktopApp, setup: Boolean = false) {
    val models = app.ocrModels
    val states by models.status.collectAsState()
    LaunchedEffect(models) { withContext(Dispatchers.IO) { models.checkInstalled() } }
    val languages = listOfNotNull(app.settings.targetLanguage, app.settings.peekLanguage).distinct()
    val relevant = languages.flatMap { code -> OcrModel.all.filter { it.code == code } }
    val extra = if (setup) emptyList() else states.filterValues { it != OcrStatus.Available }.keys - relevant.toSet()
    Column(Modifier.fillMaxWidth().padding(top = if (setup) 18.dp else 0.dp)) {
        SectionLabel(tr("Picture subtitles"), Modifier.padding(start = 2.dp, bottom = 10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.card)) {
            ModelRows(models, relevant + extra, states, canRemove = !setup)
        }
        Text(
            tr("Download a language to read subtitles stored as pictures. Text subtitles work without a download."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, top = 8.dp),
        )
    }
}

/** Tracks have timing already. Start their readers as the downloads finish, even after dismissal. */
@Composable
internal fun PictureDownloads(
    app: DesktopApp,
    session: PlayerSession,
    waiting: List<SubtitleTrack>,
    add: (List<SubtitleTrack>) -> Unit,
) {
    if (waiting.isEmpty()) return
    val states by app.ocrModels.status.collectAsState()
    val now = waiting.filter { states[OcrModel.forTrack(it.language)] == OcrStatus.Installed }
    if (now.isNotEmpty()) LaunchedEffect(now) { add(now) }
    var dismissed by remember(session) { mutableStateOf(false) }
    if (dismissed) return
    val tracks by session.tracks.collectAsState()
    val needed = waiting.map { OcrModel.forTrack(it.language) }.distinct().filter { model ->
        states[model] != OcrStatus.Installed && tracks.none { it.pictures == null && SubtitleFiles.isLanguage(it, model.code) }
    }
    if (needed.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = { dismissed = true }) {
        Column(Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(scheme.surface).padding(20.dp)) {
            Text(tr("Picture subtitles"), style = MaterialTheme.typography.titleMedium)
            Text(
                tr("This video stores subtitles as pictures. Download the languages you want to read."),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
            ModelRows(app.ocrModels, needed, states, canRemove = false)
            TextAction(
                tr("Close"), onClick = { dismissed = true },
                modifier = Modifier.align(Alignment.End).padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun ModelRows(
    store: OcrModels,
    models: List<OcrModel>,
    states: Map<OcrModel, OcrStatus>,
    canRemove: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    models.forEachIndexed { i, model ->
        if (i > 0) HorizontalDivider(color = scheme.rowLine)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val name = when (model.name) {
                "chi_sim" -> tr("Simplified Chinese")
                "chi_tra" -> tr("Traditional Chinese")
                else -> languageLabel(model.code)
            }
            Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            when (val state = states[model]) {
                null -> Text(tr("Checking…"), style = small)
                OcrStatus.Installed -> {
                    Text(tr("Installed"), style = small, color = scheme.onSurfaceVariant)
                    if (canRemove) TextAction(
                        tr("Remove"), onClick = { store.remove(model) }, color = scheme.error, style = small,
                    )
                }
                is OcrStatus.Downloading -> Text(tr("Downloading… ") + state.percent + "%", style = small)
                OcrStatus.Available, OcrStatus.Failed -> {
                    val failed = state == OcrStatus.Failed
                    if (failed) Text(tr("Download failed"), style = small, color = scheme.error)
                    Text(ceil(model.bytes / 1_000_000.0).toInt().toString() + " MB", style = small, color = scheme.onSurfaceVariant)
                    TextAction(
                        if (failed) tr("Try again") else tr("Download"),
                        onClick = { store.download(model) }, color = scheme.primary, style = small,
                    )
                }
            }
        }
    }
}
