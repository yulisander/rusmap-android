package com.alex.rusmap.platform

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Text files chosen by the user through the Storage Access Framework (URIs are passed as strings). */
interface TextDocumentStore {
    suspend fun write(uri: String, text: String)

    /** Reads at most [maxBytes]; throws [FileTooLargeException] beyond that. */
    suspend fun read(uri: String, maxBytes: Long): String
}

class FileTooLargeException : IOException("file too large")

class ContentResolverDocumentStore(private val resolver: ContentResolver) : TextDocumentStore {
    override suspend fun write(uri: String, text: String) = withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(Uri.parse(uri), "wt") ?: throw IOException("cannot open output")
        stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    override suspend fun read(uri: String, maxBytes: Long): String = withContext(Dispatchers.IO) {
        val stream = resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("cannot open input")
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
