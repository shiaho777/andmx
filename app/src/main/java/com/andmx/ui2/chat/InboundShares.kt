package com.andmx.ui2.chat

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.andmx.R
import com.andmx.ui.conversation.Attachments
import com.andmx.ui.conversation.copyAttachment
import com.andmx.ui2.settings.tr
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class InboundShares(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val incoming = Mutex()

    fun openConversation(id: Long) = viewModelScope.launch {
        incoming.withLock { InboundBus.openConversation(id) }
    }

    fun text(text: String) = viewModelScope.launch {
        incoming.withLock { InboundBus.shareText(text) }
    }

    fun image(uri: Uri) = viewModelScope.launch {
        incoming.withLock {
            var staged: File? = null
            try {
                val copied = withContext(Dispatchers.IO) {
                    copyImage(uri).also { staged = it?.first }
                }
                if (copied != null) {
                    InboundBus.shareImage(Uri.fromFile(copied.first).toString(), copied.second)
                    staged = null
                } else {
                    Toast.makeText(app, R.string.shared_image_unreadable, Toast.LENGTH_LONG).show()
                }
            } finally {
                staged?.delete()
            }
        }
    }

    private fun copyImage(uri: Uri): Pair<File, String>? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT && uri.scheme != ContentResolver.SCHEME_ANDROID_RESOURCE) return null
        val resolver = app.contentResolver
        var temp: File? = null
        try {
            val label = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: tr("分享图片")
            val mime = resolver.getType(uri)
            val ext = mime?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)
                ?: label.substringAfterLast('.', "").takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
                ?: "jpg"
            val dir = File(app.cacheDir, "inbound").apply { mkdirs() }
            val input = resolver.openInputStream(uri) ?: return null
            val file = input.use { stream ->
                val file = File.createTempFile("share-", ".$ext", dir)
                temp = file
                if (!file.outputStream().use { out -> copyAttachment(stream, out, Attachments.IMAGE_LIMIT) }) return null
                file
            }
            temp = null
            return file to label
        } catch (_: IOException) {
            return null
        } catch (_: RuntimeException) {
            return null
        } finally {
            temp?.delete()
        }
    }
}
