package app.mizune.desktop

/** This computer's name, which media servers list the sign-in under. */
internal fun computerName(): String =
    (System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull())
        ?.removeSuffix(".local")?.takeIf { it.isNotBlank() } ?: "Computer"
