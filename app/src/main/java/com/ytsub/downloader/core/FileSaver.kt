package com.ytsub.downloader.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Saves subtitle files into Downloads/YouTubeSubtitles using MediaStore on Android 10+
 * (no storage permission needed) and legacy external storage on Android 7–9.
 */
object FileSaver {

    data class SavedFile(
        val uri: Uri,
        val displayPath: String,
        val fileName: String,
        val mimeType: String
    )

    private const val SUBFOLDER = "YouTubeSubtitles"

    fun saveToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String
    ): SavedFile {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create file in Downloads.")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IOException("Could not open output stream for Downloads file.")

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }

            SavedFile(
                uri = uri,
                displayPath = "Downloads/$SUBFOLDER/$fileName",
                fileName = fileName,
                mimeType = mimeType
            )
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetDir = File(downloadsDir, SUBFOLDER)
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                throw IOException("Could not create directory: ${targetDir.absolutePath}")
            }
            val file = uniqueFile(targetDir, fileName)
            file.writeBytes(bytes)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf(mimeType),
                null
            )
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            SavedFile(
                uri = uri,
                displayPath = "Downloads/$SUBFOLDER/${file.name}",
                fileName = file.name,
                mimeType = mimeType
            )
        }
    }

    private fun uniqueFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($counter)$ext")
            counter++
        }
        return candidate
    }
}
