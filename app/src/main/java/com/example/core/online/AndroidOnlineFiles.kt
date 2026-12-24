package com.example.core.online

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** A file picked by the user. Blocks are read by position, so resuming never re-reads from the start. */
class ContentSource private constructor(
    private val context: Context,
    private val uri: Uri,
    override val name: String,
    override val size: Long,
    override val mimeType: String
) : OnlineSource {
    private var descriptor: ParcelFileDescriptor? = null // Closes itself once this source is no longer referenced.

    override fun read(offset: Long, buffer: ByteArray) {
        val file = synchronized(this) { descriptor ?: open(context, uri).also { descriptor = it } }
        var done = 0
        while (done < buffer.size) {
            val count = Os.pread(file.fileDescriptor, buffer, done, buffer.size - done, offset + done)
            if (count <= 0) throw IOException("File ended early")
            done += count
        }
    }

    companion object {
        private fun open(context: Context, uri: Uri): ParcelFileDescriptor =
            context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("The file could not be opened")

        /** Blocking. Throws [OnlineException] when the file cannot be shared. */
        fun open(context: Context, uri: Uri, fallbackName: String = "file"): ContentSource {
            var name = fallbackName
            var size = -1L
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.let { name = it }
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
            try {
                open(context, uri).use { file ->
                    if (file.statSize >= 0) size = file.statSize
                    Os.pread(file.fileDescriptor, ByteArray(1), 0, 1, 0)
                }
            } catch (error: ErrnoException) {
                if (error.errno == OsConstants.ESPIPE) {
                    throw OnlineException("UNREADABLE", "$name is only available as a stream. Save it to this device first.")
                }
                throw OnlineException("UNREADABLE", "$name cannot be read")
            } catch (_: Exception) {
                throw OnlineException("UNREADABLE", "$name cannot be read")
            }
            if (size < 0) throw OnlineException("UNREADABLE", "The size of $name is unknown. Save it to this device first.")
            return ContentSource(context.applicationContext, uri, name, size, context.contentResolver.getType(uri) ?: "application/octet-stream")
        }
    }
}

/**
 * Saves received files to Downloads/OG Share. They stay invisible to other apps until every block is verified.
 * Android 9 and older use this app's own external Downloads folder, which needs no storage permission.
 */
class DownloadsSinkFactory(private val context: Context) : OnlineSinkFactory {
    override fun create(name: String, size: Long, mimeType: String): OnlineSink {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return MediaStoreSink(context, name, size, mimeType)
        val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw OnlineException("STORAGE", "Storage is not available")
        return FolderSink(folder, name, size)
    }

    private class MediaStoreSink(context: Context, name: String, size: Long, mimeType: String) : OnlineSink {
        private val resolver = context.contentResolver
        private val uri: Uri
        private val file: ParcelFileDescriptor
        private val channel: FileChannel

        init {
            requireSpace(Environment.getExternalStorageDirectory(), size)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/OG Share")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw OnlineException("STORAGE", "$name could not be created")
            file = resolver.openFileDescriptor(uri, "rw") ?: throw OnlineException("STORAGE", "$name could not be opened")
            channel = FileOutputStream(file.fileDescriptor).channel
        }

        override fun write(offset: Long, bytes: ByteArray) = channel.writeFully(offset, bytes)

        override fun commit(): String {
            channel.force(true)
            file.close()
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri.toString()
        }

        override fun discard() {
            file.close()
            resolver.delete(uri, null, null)
        }
    }
}

/** Plain-file sink that never overwrites an existing file. */
class FolderSink(private val folder: File, private val name: String, size: Long) : OnlineSink {
    private val partial: File
    private val file: RandomAccessFile

    init {
        folder.mkdirs()
        requireSpace(folder, size)
        partial = File.createTempFile("incoming", ".part", folder)
        file = RandomAccessFile(partial, "rw")
    }

    override fun write(offset: Long, bytes: ByteArray) = file.channel.writeFully(offset, bytes)

    override fun commit(): String {
        file.fd.sync()
        file.close()
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val target = generateSequence(0) { it + 1 }
            .map { File(folder, if (it == 0) name else "${name.take(dot)} ($it)${name.drop(dot)}") }
            .first { it.createNewFile() }
        if (!partial.renameTo(target)) throw OnlineException("STORAGE", "$name could not be saved")
        return target.path
    }

    override fun discard() {
        file.close()
        partial.delete()
    }
}

private fun FileChannel.writeFully(offset: Long, bytes: ByteArray) {
    val buffer = ByteBuffer.wrap(bytes)
    while (buffer.hasRemaining()) write(buffer, offset + buffer.position())
}

private fun requireSpace(folder: File, size: Long) {
    if (folder.usableSpace in 1 until size) throw OnlineException("STORAGE", "Not enough free space on this device")
}
