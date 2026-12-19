package app.mizune.desktop

import java.io.File
import kotlin.math.abs

internal val comprehensionTargets = (80..100 step 5).toList()

/** Prefer the more familiar video at equal distance, then break ties independently of scan order. */
internal fun closestVideo(scores: Map<File, Int>, target: Int): File? =
    scores.entries.minWithOrNull(
        compareBy<Map.Entry<File, Int>> { abs(it.value - target) }
            .thenByDescending { it.value }
            .thenBy { it.key.path }
    )?.key
