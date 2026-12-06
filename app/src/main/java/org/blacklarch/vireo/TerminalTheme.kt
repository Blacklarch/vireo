// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ThemeMode(val title: String, val supportsDynamic: Boolean = true) {
    System("Follow system"), Light("Light"), Dark("Dark"),
    Oled("OLED", supportsDynamic = false), Amoled("AMOLED", supportsDynamic = false),
}

/** Values match libghostty's GhosttyCursorStyle. */
internal enum class CursorShape(val title: String, val native: Int) {
    Block("Block", 1), Bar("Bar", 0), Underline("Underline", 2),
}

internal class TerminalColors(
    val foreground: Int,
    val background: Int,
    val cursor: Int,
    /** The 16 ANSI colors: normal 0–7, then bright 8–15. */
    val ansi: IntArray,
) {
    val dark get() = Color(background).luminance() < 0.4f

    fun encode(): IntArray = intArrayOf(foreground, background, cursor) + ansi

    override fun equals(other: Any?) = other is TerminalColors && encode().contentEquals(other.encode())
    override fun hashCode() = encode().contentHashCode()
}

private fun hex(vararg colors: Long) = IntArray(colors.size) { colors[it].toInt() }

private val vireoDarkAnsi = hex(
    0xFF2A2633, 0xFFF28B9A, 0xFFA6D9A0, 0xFFF2D49B, 0xFFA3B8F5, 0xFFCFBCFF, 0xFF94D9D9, 0xFFCAC4D8,
    0xFF4A4458, 0xFFFFB0BC, 0xFFC4EDBE, 0xFFFFE6B8, 0xFFC4D3FF, 0xFFE9DDFF, 0xFFB6F0F0, 0xFFF4EFFF,
)
private val vireoLightAnsi = hex(
    0xFF1D1B20, 0xFFB3261E, 0xFF2E7D32, 0xFF8A6100, 0xFF2F57B5, 0xFF6B4FA8, 0xFF00796B, 0xFF6F6A78,
    0xFF49454F, 0xFFD3473E, 0xFF43A047, 0xFFB07C00, 0xFF4A74D6, 0xFF8A6CC8, 0xFF00A091, 0xFF2B2930,
)

// Solarized by Ethan Schoonover (MIT): https://ethanschoonover.com/solarized/
private val solarizedAnsi = hex(
    0xFF073642, 0xFFDC322F, 0xFF859900, 0xFFB58900, 0xFF268BD2, 0xFFD33682, 0xFF2AA198, 0xFFEEE8D5,
    0xFF002B36, 0xFFCB4B16, 0xFF586E75, 0xFF657B83, 0xFF839496, 0xFF6C71C4, 0xFF93A1A1, 0xFFFDF6E3,
)

internal enum class TerminalScheme(val title: String, private val fixed: TerminalColors?) {
    MatchApp("Match app theme", null),
    VireoDark("Vireo dark", TerminalColors(0xFFE6E0F2.toInt(), 0xFF121018.toInt(), 0xFFCFBCFF.toInt(), vireoDarkAnsi)),
    VireoLight("Vireo light", TerminalColors(0xFF1D1B20.toInt(), 0xFFFDF8FF.toInt(), 0xFF65558F.toInt(), vireoLightAnsi)),
    SolarizedDark("Solarized dark", TerminalColors(0xFF839496.toInt(), 0xFF002B36.toInt(), 0xFF93A1A1.toInt(), solarizedAnsi)),
    SolarizedLight("Solarized light", TerminalColors(0xFF657B83.toInt(), 0xFFFDF6E3.toInt(), 0xFF586E75.toInt(), solarizedAnsi)),
    ;

    /** Match app follows the app's background, text and accent colors with a readable ANSI set. */
    fun resolve(app: ColorScheme): TerminalColors = fixed ?: run {
        val dark = app.background.luminance() < 0.4f
        TerminalColors(
            app.onBackground.toArgb(), app.background.toArgb(), app.primary.toArgb(),
            if (dark) vireoDarkAnsi else vireoLightAnsi,
        )
    }
}

internal val VireoDarkColors = darkColorScheme(
    primary = Color(0xFFCFBCFF),
    onPrimary = Color(0xFF372661),
    secondaryContainer = Color(0xFF322947),
    onSecondaryContainer = Color(0xFFE9DDFF),
    surface = Color(0xFF1D1926),
    surfaceDim = Color(0xFF1D1926),
    onSurface = Color(0xFFE6E0F2),
    background = Color(0xFF121018),
    onBackground = Color(0xFFE6E0F2),
)

internal val VireoLightColors = lightColorScheme(
    primary = Color(0xFF65558F),
    onPrimary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    surface = Color(0xFFF3EDF7),
    surfaceDim = Color(0xFFF3EDF7),
    onSurface = Color(0xFF1D1B20),
    background = Color(0xFFFDF8FF),
    onBackground = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EB),
    outlineVariant = Color(0xFFCAC4D0),
)

private val VireoOledColors = VireoDarkColors.copy(
    background = Color(0xFF09080C),
    surface = Color(0xFF15131B),
    surfaceDim = Color(0xFF15131B),
    surfaceContainerLowest = Color(0xFF09080C),
    surfaceContainerLow = Color(0xFF15131B),
)

private val VireoAmoledColors = VireoOledColors.copy(
    background = Color.Black,
    surface = Color(0xFF0E0C13),
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0E0C13),
)

internal fun appColorScheme(context: Context, mode: ThemeMode, dark: Boolean, dynamic: Boolean): ColorScheme = when {
    mode == ThemeMode.Oled -> VireoOledColors
    mode == ThemeMode.Amoled -> VireoAmoledColors
    dynamic && dark -> dynamicDarkColorScheme(context)
    dynamic -> dynamicLightColorScheme(context)
    dark -> VireoDarkColors
    else -> VireoLightColors
}

internal val LocalTerminalColors = staticCompositionLocalOf { TerminalScheme.VireoDark.resolve(VireoDarkColors) }
internal val LocalTerminalTypeface = staticCompositionLocalOf<Typeface> { Typeface.MONOSPACE }

/** Appearance preferences shared by every window. */
internal class Appearance(private val context: Context) {
    private val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val fontFile = context.filesDir.resolve(".config/vireo/fonts/terminal.ttf")

    private fun <T : Enum<T>> stored(key: String, values: Array<T>, default: T) =
        values.firstOrNull { it.name == preferences.getString(key, null) } ?: default

    // The approved dark lavender design stays the default; Material You and light themes are opt-in.
    private val modeFlow = MutableStateFlow(stored("mode", ThemeMode.entries.toTypedArray(), ThemeMode.Dark))
    val mode = modeFlow.asStateFlow()
    private val dynamicFlow = MutableStateFlow(preferences.getBoolean("dynamic", false))
    val dynamic = dynamicFlow.asStateFlow()
    private val schemeFlow = MutableStateFlow(
        stored("terminalScheme", TerminalScheme.entries.toTypedArray(), TerminalScheme.MatchApp),
    )
    val scheme = schemeFlow.asStateFlow()
    private val cursorFlow = MutableStateFlow(stored("cursor", CursorShape.entries.toTypedArray(), CursorShape.Block))
    val cursor = cursorFlow.asStateFlow()
    private val fontNameFlow = MutableStateFlow(preferences.getString("fontName", null)?.takeIf { fontFile.isFile })
    val fontName = fontNameFlow.asStateFlow()
    private val typefaceFlow = MutableStateFlow(loadTypeface())
    val typeface = typefaceFlow.asStateFlow()

    fun setMode(value: ThemeMode) = save("mode", value.name) { modeFlow.value = value }
    fun setDynamic(value: Boolean) {
        dynamicFlow.value = value
        preferences.edit().putBoolean("dynamic", value).apply()
    }
    fun setScheme(value: TerminalScheme) = save("terminalScheme", value.name) { schemeFlow.value = value }
    fun setCursor(value: CursorShape) = save("cursor", value.name) { cursorFlow.value = value }

    private fun save(key: String, value: String, apply: () -> Unit) {
        apply()
        preferences.edit().putString(key, value).apply()
    }

    private fun loadTypeface(): Typeface =
        if (fontNameFlow.value == null) Typeface.MONOSPACE
        else runCatching { Typeface.createFromFile(fontFile) }.getOrDefault(Typeface.MONOSPACE)

    /** Copies a font the user picked into app storage. Returns an error message, or null on success. */
    fun importFont(uri: Uri, name: String): String? {
        val staged = File(fontFile.parentFile, "import.tmp")
        return try {
            fontFile.parentFile?.mkdirs()
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { source ->
                staged.outputStream().use { target ->
                    val copied = source.copyTo(target)
                    if (copied > 32L * 1024 * 1024) return "This font file is too large."
                }
            }
            val typeface = runCatching { Typeface.createFromFile(staged) }.getOrNull()
            // createFromFile falls back to the default font instead of failing on unreadable files.
            if (typeface == null || typeface == Typeface.DEFAULT) return "Vireo could not read this font."
            if (!isMonospace(typeface)) return "Choose a monospace font so terminal columns line up."
            if (!staged.renameTo(fontFile)) throw IOException()
            fontNameFlow.value = name
            typefaceFlow.value = typeface
            preferences.edit().putString("fontName", name).apply()
            null
        } catch (_: IOException) {
            "Vireo could not import this font."
        } catch (_: SecurityException) {
            "Vireo could not import this font."
        } finally {
            staged.delete()
        }
    }

    fun useSystemFont() {
        fontFile.delete()
        fontNameFlow.value = null
        typefaceFlow.value = Typeface.MONOSPACE
        preferences.edit().remove("fontName").apply()
    }
}

private fun isMonospace(typeface: Typeface): Boolean {
    val paint = android.graphics.Paint().apply { this.typeface = typeface; textSize = 48f }
    val widths = "iMW0.".map { paint.measureText(it.toString()) }
    return widths.max() - widths.min() < 0.5f
}
