package dev.screentime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Own palette: still evergreen water at dusk. Mint carries "protected", deep pine carries the block screen.
private val Light = lightColorScheme(
    primary = Color(0xFF1F6B5C), onPrimary = Color.White,
    primaryContainer = Color(0xFFC6EDE2), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4F6360), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E6E2), onSecondaryContainer = Color(0xFF0C1F1C),
    tertiary = Color(0xFF8A5A12), tertiaryContainer = Color(0xFFFFDDB3), onTertiaryContainer = Color(0xFF2C1700),
    background = Color(0xFFF5F8F7), onBackground = Color(0xFF171D1C),
    surface = Color(0xFFF5F8F7), onSurface = Color(0xFF171D1C),
    surfaceVariant = Color(0xFFDBE5E1), onSurfaceVariant = Color(0xFF3F4946),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF4F2),
    surfaceContainer = Color(0xFFE9EFED), surfaceContainerHigh = Color(0xFFE3E9E7), surfaceContainerHighest = Color(0xFFDDE4E1),
    outline = Color(0xFF6F7976), outlineVariant = Color(0xFFBFC9C5),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD6C4), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF1F4D44), onPrimaryContainer = Color(0xFFB4F0E0),
    secondary = Color(0xFFB4CAC5), onSecondary = Color(0xFF1F3531),
    secondaryContainer = Color(0xFF354B47), onSecondaryContainer = Color(0xFFD0E6E1),
    tertiary = Color(0xFFF2BE7A), tertiaryContainer = Color(0xFF6A4300), onTertiaryContainer = Color(0xFFFFDDB3),
    background = Color(0xFF0F1513), onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF0F1513), onSurface = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFF3F4946), onSurfaceVariant = Color(0xFFBEC9C5),
    surfaceContainerLowest = Color(0xFF0A0F0E), surfaceContainerLow = Color(0xFF171D1C),
    surfaceContainer = Color(0xFF1B2120), surfaceContainerHigh = Color(0xFF252B2A), surfaceContainerHighest = Color(0xFF303635),
    outline = Color(0xFF89938F), outlineVariant = Color(0xFF3F4946),
)

/** The block screen keeps one deep field in both themes so it reads as "stop" instantly. */
object ShieldColors {
    val Field = Color(0xFF0D2B26)
    val Ink = Color(0xFFE6F5F0)
    val Muted = Color(0xFFA9C9C0)
    val Accent = Color(0xFF8FD6C4)
}

@Composable
fun ScreenTimeTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

fun formatDuration(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        totalMin == 0L && ms >= 1_000L -> "<1m"
        h == 0L -> "${m}m"
        m == 0L -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

data class AppInfo(val pkg: String, val name: String)

/** Launcher apps sorted by name, read off the main thread. */
suspend fun loadApps(ctx: Context): List<AppInfo> = withContext(Dispatchers.IO) {
    Store.launcherApps(ctx).map { AppInfo(it, Store.label(ctx, it)) }.sortedBy { it.name.lowercase() }
}

@Composable
fun AppIcon(pkg: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) { value = withContext(Dispatchers.IO) { iconBitmap(ctx, pkg) } }
    val shape = RoundedCornerShape(size * 0.28f)
    val m = modifier.size(size).clip(shape)
    icon?.let { Image(it, contentDescription = null, modifier = m) }
        ?: Box(m.background(MaterialTheme.colorScheme.surfaceVariant))
}

private fun iconBitmap(ctx: Context, pkg: String): ImageBitmap? = runCatching {
    val d = ctx.packageManager.getApplicationIcon(pkg)
    val px = (48 * ctx.resources.displayMetrics.density).toInt()
    Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { b ->
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(b))
    }.asImageBitmap()
}.onFailure { android.util.Log.w("ScreenTime", "icon $pkg", it) }.getOrNull()
