package com.alex.rusmap.platform

import android.content.ContentResolver
import android.provider.OpenableColumns
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** Text files chosen by the user through the Storage Access Framework (URIs are passed as strings). */
interface TextDocumentStore {
    suspend fun write(uri: String, text: String)

    /** Reads at most [maxBytes]; throws [FileTooLargeException] beyond that. */
    suspend fun read(uri: String, maxBytes: Long): String
}

class FileTooLargeException : IOException("file too large")

/** A binary document chosen through the Storage Access Framework: its name, size (if known) and content. */
interface BinaryDocumentSource {
    suspend fun describe(uri: String): DocumentInfo
    fun open(uri: String): InputStream
}

data class DocumentInfo(val displayName: String, val sizeBytes: Long?)

class ContentResolverBinarySource(private val resolver: ContentResolver) : BinaryDocumentSource {
    override suspend fun describe(uri: String): DocumentInfo = withContext(Dispatchers.IO) {
        resolver.query(uri.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(c::getString)
            val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
            DocumentInfo(name?.takeIf { it.isNotBlank() } ?: DEFAULT_NAME, size)
        } ?: DocumentInfo(DEFAULT_NAME, null)
    }

    override fun open(uri: String): InputStream = resolver.openInputStream(uri.toUri()) ?: throw IOException("cannot open input")

    private companion object {
        const val DEFAULT_NAME = "package.mbtiles"
    }
}

class ContentResolverDocumentStore(private val resolver: ContentResolver) : TextDocumentStore {
    override suspend fun write(uri: String, text: String) = withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(uri.toUri(), "wt") ?: throw IOException("cannot open output")
        stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    override suspend fun read(uri: String, maxBytes: Long): String = withContext(Dispatchers.IO) {
        val stream = resolver.openInputStream(uri.toUri()) ?: throw IOException("cannot open input")
        stream.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw FileTooLargeException()
                buffer.write(chunk, 0, read)
            }
            buffer.toString(Charsets.UTF_8.name())
        }
    }
}
