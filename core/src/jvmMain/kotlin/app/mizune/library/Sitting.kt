package app.mizune.library

/** A video open in the player, from when it was opened: paused time counts, since study pauses a lot. */
class Sitting {
    private val start = System.nanoTime()

    val seconds: Double get() = (System.nanoTime() - start) / 1e9
}
