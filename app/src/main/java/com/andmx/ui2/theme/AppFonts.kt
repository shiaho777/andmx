package com.andmx.ui2.theme

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import com.andmx.R
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalTextApi::class)
private fun miSansFace(weight: FontWeight, axis: Int) = Font(
    R.font.misans_variable,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(axis)),
)

internal val MiSans = FontFamily(
    miSansFace(FontWeight.Normal, 315),
    miSansFace(FontWeight.Medium, 380),
    miSansFace(FontWeight.SemiBold, 450),
    miSansFace(FontWeight.Bold, 520),
)

internal val LocalReadingFont = compositionLocalOf<FontFamily> { FontFamily.Default }
internal val LocalCodeDensity = compositionLocalOf<Density?> { null }

@Composable
internal fun CodeDensity(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalCodeDensity.current ?: LocalDensity.current), content = content)
}

internal object AppFonts {
    private const val MAX_SIZE = 32L * 1024 * 1024
    private val filePattern = Regex("[a-f0-9]{64}-.+\\.(ttf|otf|ttc)", RegexOption.IGNORE_CASE)

    fun name(id: String) = id.substringAfter('-').substringBeforeLast('.')

    private fun folder(context: Context) = File(context.noBackupFilesDir, "fonts")

    fun list(context: Context): List<String> = folder(context).listFiles().orEmpty()
        .filter { it.isFile && filePattern.matches(it.name) }.map { it.name }.sortedBy { name(it).lowercase() }

    fun delete(context: Context, id: String): Boolean =
        id in list(context) && File(folder(context), id).delete()

    fun load(context: Context, id: String): FontFamily? {
        if ('/' in id || !filePattern.matches(id)) return null
        return runCatching {
            val file = File(folder(context), id)
            if (!file.isFile) return null
            FontFamily(Typeface.Builder(file).build() ?: return null)
        }.getOrNull()
    }

    fun importFont(context: Context, uri: Uri): String {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
        val ext = name.substringAfterLast('.').lowercase()
        require(ext in setOf("ttf", "otf", "ttc"))
        val base = name.substringAfterLast('/').substringBeforeLast('.').filterNot { it.isISOControl() }
            .trim().take(40).ifBlank { "Font" }
        val dir = folder(context).apply { mkdirs() }
        val temp = File.createTempFile("import", ".tmp", dir)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(16384)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= MAX_SIZE)
                        hash.update(buffer, 0, count)
                        out.write(buffer, 0, count)
                    }
                    require(size > 0)
                }
            }
            requireNotNull(Typeface.Builder(temp).build())
            val digest = hash.digest().joinToString("") { "%02x".format(it) }
            list(context).firstOrNull { it.startsWith(digest) }?.let { return it }
            val dest = File(dir, "$digest-$base.$ext")
            check(temp.renameTo(dest))
            return dest.name
        } finally {
            temp.delete()
        }
    }
}

@Composable
internal fun rememberFont(id: String): FontFamily {
    if (id == "") return MiSans
    if (id == "system") return FontFamily.Default
    val context = LocalContext.current
    return key(id) {
        val font by produceState(MiSans, id) {
            value = withContext(Dispatchers.IO) { AppFonts.load(context, id) ?: MiSans }
        }
        font
    }
}

internal fun Typography.withFont(family: FontFamily): Typography {
    fun TextStyle.withFamily() = copy(fontFamily = family)
    return copy(
        displayLarge = displayLarge.withFamily(),
        displayMedium = displayMedium.withFamily(),
        displaySmall = displaySmall.withFamily(),
        headlineLarge = headlineLarge.withFamily(),
        headlineMedium = headlineMedium.withFamily(),
        headlineSmall = headlineSmall.withFamily(),
        titleLarge = titleLarge.withFamily(),
        titleMedium = titleMedium.withFamily(),
        titleSmall = titleSmall.withFamily(),
        bodyLarge = bodyLarge.withFamily(),
        bodyMedium = bodyMedium.withFamily(),
        bodySmall = bodySmall.withFamily(),
        labelLarge = labelLarge.withFamily(),
        labelMedium = labelMedium.withFamily(),
        labelSmall = labelSmall.withFamily(),
    )
}
