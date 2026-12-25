package com.relgraph.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.min

/**
 * Memory-safe internal avatar storage & bounded thumbnail LRU cache (max 40 entries, 128x128).
 * Never throws if a file on disk is missing or externally deleted.
 */
class AvatarStorage(context: Context) {
    private val appContext = context.applicationContext
    private val avatarsDir: File by lazy {
        File(appContext.filesDir, "avatars").apply {
            if (!exists()) {
                mkdirs()
            }
        }
    }

    private val cacheSizeKb: Int = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(1024)
        (maxKb / 8).coerceIn(1024, MAX_CACHE_KB)
    }

    private val thumbnailCache = object : LruCache<String, ImageBitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            // Estimate ARGB_8888 bitmap size in KB (always >= 1)
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }

    suspend fun saveAvatarFromUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_SAVE_DIM, MAX_SAVE_DIM)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext null

            val square = centerCropAndScale(decoded, MAX_SAVE_DIM)
            if (square !== decoded) {
                decoded.recycle()
            }

            val destFile = File(avatarsDir, "${UUID.randomUUID()}.jpg")
            FileOutputStream(destFile).use { out ->
                square.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            square.recycle()
            destFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun getCachedThumbnail(path: String?): ImageBitmap? {
        if (path.isNullOrBlank()) return null
        return thumbnailCache.get(path)
    }

    suspend fun loadThumbnail(path: String?): ImageBitmap? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        thumbnailCache.get(path)?.let { return@withContext it }

        try {
            val file = File(path)
            if (!file.exists() || !file.isFile || !file.canRead()) {
                return@withContext null
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, THUMB_DIM, THUMB_DIM)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@withContext null
            val scaled = centerCropAndScale(decoded, THUMB_DIM)
            if (scaled !== decoded) {
                decoded.recycle()
            }
            val imageBitmap = scaled.asImageBitmap()
            thumbnailCache.put(path, imageBitmap)
            imageBitmap
        } catch (_: Exception) {
            null
        }
    }

    fun evict(path: String?) {
        if (!path.isNullOrBlank()) {
            thumbnailCache.remove(path)
        }
    }

    suspend fun deleteFileSafely(path: String?) = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext
        evict(path)
        try {
            val target = File(path).canonicalFile
            val dir = avatarsDir.canonicalFile
            if (target.path.startsWith(dir.path + File.separator) && target.exists()) {
                target.delete()
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun centerCropAndScale(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        val size = min(w, h)
        if (size <= 0) return source
        val offsetX = (w - size) / 2
        val offsetY = (h - size) / 2
        val cropped = if (w == h) source else Bitmap.createBitmap(source, offsetX, offsetY, size, size)
        val target = size.coerceAtMost(maxDim)
        val scaled = if (cropped.width == target) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, target, target, true)
        }
        if (cropped !== source && cropped !== scaled) {
            cropped.recycle()
        }
        return scaled
    }

    companion object {
        private const val MAX_CACHE_KB = 16 * 1024 // capped at 16 MB or maxMemory()/8
        private const val MAX_SAVE_DIM = 512
        private const val THUMB_DIM = 128
        private const val JPEG_QUALITY = 85
    }
}
