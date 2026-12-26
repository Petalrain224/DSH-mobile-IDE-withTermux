package dev.dsh.pocket

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** User-selectable appearance mode; persisted outside the encrypted secrets store. */
enum class AppThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun from(value: String?): AppThemeMode =
            values().firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

/**
 * Small process-wide state holder for UI preferences. MainActivity installs the
 * persisted value before composing, and the settings card mutates it directly so
 * the whole tree recomposes without restarting the activity.
 */
object AppThemeStore {
    private const val PREFS = "pocket_app_settings"
    private const val KEY_THEME = "theme_mode"

    var mode: AppThemeMode by mutableStateOf(AppThemeMode.SYSTEM)

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = AppThemeMode.from(prefs.getString(KEY_THEME, null))
    }

    fun set(context: Context, value: AppThemeMode) {
        mode = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, value.storageValue).apply()
    }
}

/**
 * Semantic colours for surfaces and content that are not covered by Material3's
 * colour scheme. Keeping them in one place means new screens only reference
 * tokens, so light and dark stay in sync.
 */
@Immutable
data class PocketColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val surfaceSelected: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val border: Color,
    val divider: Color,
    val textSecondary: Color,
    val textFaint: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val star: Color,
    val userBubble: Color,
    val assistantBubble: Color,
    val assistantBorder: Color,
    val attachmentBg: Color,
    val attachmentBorder: Color,
    val dangerContainer: Color,
    val dangerBorder: Color,
    val warningContainer: Color,
    val warningBorder: Color,
    val successContainer: Color,
    val codeBackground: Color,
    val codeText: Color,
    val codeMuted: Color,
    val codeErrorBackground: Color,
    val codeErrorText: Color,
    val tableHeader: Color,
    val tableCell: Color,
    val tableBorder: Color,
    val inlineCodeBg: Color,
    val quoteBar: Color,
    val searchHit: Color,
    val searchHitCurrent: Color,
    val fileBackground: Color,
    val pdfBackground: Color,
    val imageBackground: Color,
    val terminalBackground: Color,
    val terminalText: Color,
    val terminalMuted: Color,
)

val LightPocketColors = PocketColors(
    isDark = false,
    background = Color(0xFFF7F8FC),
    surface = Color.White,
    surfaceMuted = Color(0xFFF8FAFC),
    surfaceSelected = Color(0xFFEFF6FF),
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EFFF),
    onPrimaryContainer = Color(0xFF1D4ED8),
    border = Color(0xFFE5EAF1),
    divider = Color(0xFFEFF2F7),
    textSecondary = Color(0xFF64748B),
    textFaint = Color(0xFF94A3B8),
    success = Color(0xFF16835F),
    warning = Color(0xFFB45309),
    danger = Color(0xFFDC2626),
    star = Color(0xFFE0A800),
    userBubble = Color(0xFFE8EFFF),
    assistantBubble = Color.White,
    assistantBorder = Color(0xFFE8EDF5),
    attachmentBg = Color(0x14000000),
    attachmentBorder = Color(0x1F000000),
    dangerContainer = Color(0xFFFFF1F2),
    dangerBorder = Color(0xFFFECACA),
    warningContainer = Color(0xFFFFF7ED),
    warningBorder = Color(0xFFFED7AA),
    successContainer = Color(0xFFF0FDF4),
    codeBackground = Color(0xFF0F172A),
    codeText = Color(0xFFE2E8F0),
    codeMuted = Color(0xFF94A3B8),
    codeErrorBackground = Color(0xFF2A1215),
    codeErrorText = Color(0xFFFECACA),
    tableHeader = Color(0xFFF1F5F9),
    tableCell = Color.White,
    tableBorder = Color(0xFFE2E8F0),
    inlineCodeBg = Color(0xFFF1F5F9),
    quoteBar = Color(0xFFCBD5E1),
    searchHit = Color(0xFFFFF1A8),
    searchHitCurrent = Color(0xFFFFB300),
    fileBackground = Color(0xFFFBFCFE),
    pdfBackground = Color(0xFFEEF1F6),
    imageBackground = Color(0xFF0B1220),
    terminalBackground = Color(0xFF111827),
    terminalText = Color(0xFFE2E8F0),
    terminalMuted = Color(0xFF94A3B8),
)

val DarkPocketColors = PocketColors(
    isDark = true,
    background = Color(0xFF0F1117),
    surface = Color(0xFF191C24),
    surfaceMuted = Color(0xFF20242E),
    surfaceSelected = Color(0xFF1D2C47),
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1D3A),
    primaryContainer = Color(0xFF1E3254),
    onPrimaryContainer = Color(0xFFBFDBFE),
    border = Color(0xFF2D3340),
    divider = Color(0xFF262B36),
    textSecondary = Color(0xFFA5B0C2),
    textFaint = Color(0xFF737D90),
    success = Color(0xFF4ADE80),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
    star = Color(0xFFFACC15),
    userBubble = Color(0xFF1E335C),
    assistantBubble = Color(0xFF1A1D25),
    assistantBorder = Color(0xFF2C3240),
    attachmentBg = Color(0x14FFFFFF),
    attachmentBorder = Color(0x24FFFFFF),
    dangerContainer = Color(0xFF3A1A1E),
    dangerBorder = Color(0xFF7F1D1D),
    warningContainer = Color(0xFF3A2912),
    warningBorder = Color(0xFF7C4A12),
    successContainer = Color(0xFF12301F),
    codeBackground = Color(0xFF0B0F17),
    codeText = Color(0xFFE5E7EB),
    codeMuted = Color(0xFF94A3B8),
    codeErrorBackground = Color(0xFF341A1D),
    codeErrorText = Color(0xFFFECACA),
    tableHeader = Color(0xFF232833),
    tableCell = Color(0xFF191C24),
    tableBorder = Color(0xFF333A48),
    inlineCodeBg = Color(0xFF2A303C),
    quoteBar = Color(0xFF4B5563),
    searchHit = Color(0xFF6B5310),
    searchHitCurrent = Color(0xFFA16207),
    fileBackground = Color(0xFF13161D),
    pdfBackground = Color(0xFF111318),
    imageBackground = Color(0xFF05070B),
    terminalBackground = Color(0xFF0B0F17),
    terminalText = Color(0xFFE5E7EB),
    terminalMuted = Color(0xFF94A3B8),
)

val LocalPocketColors = staticCompositionLocalOf { LightPocketColors }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EFFF),
    onPrimaryContainer = Color(0xFF1D4ED8),
    background = Color(0xFFF7F8FC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF0F3F9),
    onSurfaceVariant = Color(0xFF64748B),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE5EAF1),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFFF1F2),
    onErrorContainer = Color(0xFFB91C1C),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1D3A),
    primaryContainer = Color(0xFF1E3254),
    onPrimaryContainer = Color(0xFFBFDBFE),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF191C24),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF20242E),
    onSurfaceVariant = Color(0xFFA5B0C2),
    outline = Color(0xFF3A4252),
    outlineVariant = Color(0xFF2D3340),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF3A1A1E),
    onErrorContainer = Color(0xFFFECACA),
)

@Composable
fun PocketTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPocketColors provides if (darkTheme) DarkPocketColors else LightPocketColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            content = content,
        )
    }
}
