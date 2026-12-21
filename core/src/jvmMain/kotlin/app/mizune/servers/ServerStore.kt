package app.mizune.servers

/** What an app's settings keep about its media servers. The tokens are in [ServerSecrets]. */
interface ServerStore {
    val serverAccounts: List<ServerAccount>

    fun updateServerAccounts(accounts: List<ServerAccount>)

    /** This install's id, which servers tell devices apart by. */
    val serverDeviceId: String

    /** Whether an account's shows are mixed in with the local ones rather than in their own group, as they are by default. */
    fun serverShowsMixed(accountId: String): Boolean

    fun setServerShowsMixed(accountId: String, mixed: Boolean)
}
