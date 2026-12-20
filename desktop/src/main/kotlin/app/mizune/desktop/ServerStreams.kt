package app.mizune.desktop

import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerStream

/** One showing of [video], with this app's servers, settings and Anki. */
internal fun serverStream(app: DesktopApp, video: ServerVideo) = ServerStream(
    ServerCopy(video.account, video.item),
    connect = { app.servers.server(video.account) },
    proxy = { app.streams },
    from = { app.settings.startPosition(video.key, it.position, it.played) },
    report = app::tellServer,
    changed = app.serverLibrary::changed,
    cutting = { app.anki.isBusy },
    logError = app::logError,
)

/** The server's own pictures for over the seek bar, once the stream is open. */
internal fun ServerStream.previewSource(): PreviewSource = ServerPreviewSource { connection }
