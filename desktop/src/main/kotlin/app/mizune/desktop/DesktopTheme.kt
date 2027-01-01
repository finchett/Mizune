package app.mizune.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import app.mizune.ui.InterfaceLanguage
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.ui.AppTheme
import app.mizune.ui.Cog
import app.mizune.ui.SystemDark
import app.mizune.ui.SystemLight
import app.mizune.ui.ThemeFamily
import app.mizune.ui.ThemeMode
import app.mizune.ui.retuned

val isMac = System.getProperty("os.name").lowercase().contains("mac")
val isWindows = System.getProperty("os.name").lowercase().contains("windows")
val isLinux = System.getProperty("os.name").lowercase().contains("linux")

/** Whether the macOS traffic lights are drawn over the content (not in full screen). */
val LocalTrafficLights = staticCompositionLocalOf { isMac }

/**
 * Corner geometry, concentric with the window corner (radius R): the video card steps in from
 * the window edge and rounds about the same centre. On macOS R is the real window radius;
 * elsewhere, plain values.
 */
class Corners(windowRadius: Double) {
    // only a window with rounded corners has anything to be concentric with; full screen
    // (radius 0) and other systems get plain values
    private val concentric = isMac && windowRadius > MacTrafficLights.LIGHT_RADIUS
    /** One step in: a third of the way from the window corner to a light's radius. */
    private val step: Dp = if (concentric) ((windowRadius - MacTrafficLights.LIGHT_RADIUS) / 3).dp else 6.dp
    val cardGap: Dp = step
    val cardRadius: Dp = if (concentric) windowRadius.dp - step else 12.dp
}

val LocalCorners = staticCompositionLocalOf { Corners(16.0) }

/**
 * Height of every header, the player panel's too. The traffic lights are centred in it, as far in
 * from the left as from the top, the way a Mac toolbar holds them, and stay there on every screen.
 */
val HeaderHeight = 40.dp

/** Where a header on the title-bar line starts: clear of the traffic lights when they're shown. */
val HeaderStart: Dp
    @Composable get() {
        if (!LocalTrafficLights.current) return 12.dp
        return HeaderHeight / 2 + (MacTrafficLights.LIGHT_SPACING * 2 + MacTrafficLights.LIGHT_RADIUS).dp + 16.dp
    }

/**
 * The app themes, retuned for a desktop: a denser type scale sized for reading at arm's length
 * with a mouse, no 48 dp touch targets, and the colours Material would otherwise fill with its
 * default purples derived from each theme instead.
 */
@Composable
fun DesktopTheme(family: ThemeFamily, mode: ThemeMode, content: @Composable () -> Unit) =
    DesktopTheme(family.resolve(mode, isSystemInDarkTheme()), content)

@Composable
fun DesktopTheme(choice: AppTheme?, content: @Composable () -> Unit) {
    val theme = choice ?: if (isSystemInDarkTheme()) SystemDark else SystemLight
    val scheme = remember(theme) { theme.scheme.retuned() }
    MaterialTheme(colorScheme = scheme, typography = DesktopTypography) {
        // default text colour for everything, so no screen depends on a Surface to set it
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides 0.dp,
            LocalContentColor provides scheme.onBackground,
            // The physical window frame and the player use left-to-right coordinates.
            LocalLayoutDirection provides LayoutDirection.Ltr,
            content = content,
        )
    }
}

/** Direction for translated chrome within the physical desktop window. */
@Composable
internal fun InterfaceLayout(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides InterfaceLanguage.direction, content = content)
}

// regular and medium weights only: hierarchy comes from size and space
private val DesktopTypography = Typography().let { base ->
    fun TextStyle.sized(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
        copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp, textDirection = TextDirection.Content)
    base.copy(
        headlineLarge = base.headlineLarge.sized(28, 34),
        headlineMedium = base.headlineMedium.sized(24, 30),
        headlineSmall = base.headlineSmall.sized(20, 26),
        titleLarge = base.titleLarge.sized(17, 22, FontWeight.Medium),
        titleMedium = base.titleMedium.sized(14, 20, FontWeight.Medium),
        titleSmall = base.titleSmall.sized(13, 18, FontWeight.Medium),
        bodyLarge = base.bodyLarge.sized(14, 21),
        bodyMedium = base.bodyMedium.sized(13, 19),
        bodySmall = base.bodySmall.sized(12, 17),
        labelLarge = base.labelLarge.sized(13, 18, FontWeight.Medium),
        labelMedium = base.labelMedium.sized(12, 16, FontWeight.Medium),
        labelSmall = base.labelSmall.sized(11, 14, FontWeight.Medium),
    )
}

/** A text action: no button chrome, a tint on hover. */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Text(
        text,
        style = style,
        color = when {
            !enabled -> color.copy(alpha = 0.35f)
            hovered -> hoverColor
            else -> color
        },
        maxLines = 1,
        modifier = modifier
            .background(
                if (hovered && enabled) hoverColor.copy(alpha = 0.08f) else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .hoverable(interaction, enabled)
            .clickable(interaction, indication = null, enabled = enabled, onClick = onClick)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** An action drawn as an icon rather than a word, with the same hover tint as [TextAction]. */
@Composable
fun IconAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
    icon: @Composable (Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (hovered) hoverColor.copy(alpha = 0.08f) else Color.Transparent)
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(5.dp),
    ) {
        icon(if (hovered) hoverColor else color)
    }
}

/**
 * A header bar that stays put, a hairline unless [hairline] is false, and the body below it. A
 * screen with a sidebar passes it as [leading]: it runs the full height, the traffic lights sit
 * over its top, and the header and its hairline start where it ends. A column at the right, as
 * [trailing], runs the full height too, and has the window's buttons over its top instead.
 * [overlaid] lays the header over the top of the body instead, for a body that starts with a
 * picture: [clear] while the picture is under it, the background colour once it has scrolled away.
 * Such a body keeps clear of it itself, with [LocalHeaderOverlay].
 */
@Composable
fun Chrome(
    header: @Composable () -> Unit,
    body: @Composable () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    hairline: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    overlaid: Boolean = false,
    clear: Boolean = false,
) {
    val background = MaterialTheme.colorScheme.background
    val bar = @Composable {
        val fill by animateColorAsState(if (overlaid && clear) background.copy(alpha = 0f) else background, tween(160), label = "header")
        Box(
            Modifier.fillMaxWidth().height(HeaderHeight).background(fill).movesWindow()
                .padding(
                    start = if (leading == null) HeaderStart else 32.dp,
                    end = 12.dp + if (trailing == null) HeaderEnd else 0.dp,
                ),
        ) { header() }
    }
    Row(Modifier.fillMaxSize().background(background)) {
        leading?.invoke()
        if (overlaid) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalHeaderOverlay provides HeaderHeight) { body() }
                bar()
            }
        } else {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                bar()
                if (hairline) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.fillMaxSize()) { body() }
            }
        }
        trailing?.invoke()
    }
}

/** How much of the body's top a header laid over it covers ([Chrome]'s overlaid): nothing, unless it is. */
val LocalHeaderOverlay = staticCompositionLocalOf { 0.dp }
