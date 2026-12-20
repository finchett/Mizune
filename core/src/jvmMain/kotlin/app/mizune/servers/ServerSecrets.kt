package app.mizune.servers

import java.io.IOException

/** Where the tokens of media server accounts are kept. Calls can block, so keep them off the UI thread. */
interface ServerSecrets {
    /** The account's token, or null when there's none or it can't be read. */
    fun read(accountId: String): String?

    /** Throws [IOException] when the token can't be kept. */
    fun write(accountId: String, token: String)

    /** Throws [IOException] when a token is there and can't be deleted. */
    fun delete(accountId: String)

    /** Whether any token is in a plain file, for want of a keyring. */
    val keptInFile: Boolean get() = false

    /** For each app's own stores to hang from. */
    companion object
}

/** Tokens that last as long as the process, for tests. */
class MemoryServerSecrets : ServerSecrets {
    private val tokens = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun read(accountId: String): String? = tokens[accountId]
    override fun write(accountId: String, token: String) {
        tokens[accountId] = token
    }
    override fun delete(accountId: String) {
        tokens.remove(accountId)
    }
}
