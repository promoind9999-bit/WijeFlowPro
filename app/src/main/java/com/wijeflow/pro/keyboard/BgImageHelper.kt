package com.wijeflow.pro.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.wijeflow.pro.data.AppPrefs
import java.io.File
import java.io.FileOutputStream

/**
 * OOM-safe offline gallery background manager for DBord v1.8.
 * Downsamples picked photos into internal app storage (max 1080×720) and provides
 * an ultra-fast, minSdk-24-safe frosted blur (downscale + box-blur + upscale)
 * without deprecated RenderScript or broad storage permissions.
 */
object BgImageHelper {

    private const val MAX_WIDTH = 1080
    private const val MAX_HEIGHT = 720

    fun savePickedImage(context: Context, uri: Uri, prefs: AppPrefs): Boolean {
        return try {
            val safeCtx = AppPrefs.storageContext(context)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            var sample = 1
            while (bounds.outWidth / sample > MAX_WIDTH * 2 || bounds.outHeight / sample > MAX_HEIGHT * 2) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return false

            val scaled = scaleDownIfNeeded(decoded, MAX_WIDTH, MAX_HEIGHT)
            if (scaled !== decoded) decoded.recycle()

            // Remove older background images before writing the new one
            cleanupOldFiles(safeCtx.filesDir)
            val ts = System.currentTimeMillis()
            val outFile = File(safeCtx.filesDir, "kb_bg_$ts.jpg")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            scaled.recycle()

            prefs.bgImagePath = outFile.absolutePath
            prefs.bgVersion = ts
            true
        } catch (_: Exception) {
            false
        }
    }

    fun removeBackground(context: Context, prefs: AppPrefs) {
        try {
            val safeCtx = AppPrefs.storageContext(context)
            if (prefs.bgImagePath.isNotEmpty()) {
                runCatching { File(prefs.bgImagePath).delete() }
            }
            cleanupOldFiles(safeCtx.filesDir)
        } finally {
            prefs.bgImagePath = ""
            prefs.bgVersion = System.currentTimeMillis()
        }
    }

    fun loadBitmap(prefs: AppPrefs, maxW: Int = MAX_WIDTH, maxH: Int = MAX_HEIGHT): Bitmap? {
        val path = prefs.bgImagePath
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxW || bounds.outHeight / sample > maxH) {
                sample *= 2
            }
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }) ?: return null
            if (prefs.bgBlurEnabled) applySubtleBlur(bmp) else bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxW && h <= maxH) return src
        val ratio = minOf(maxW.toFloat() / w, maxH.toFloat() / h)
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun applySubtleBlur(src: Bitmap): Bitmap {
        // Fast frosted glass effect: shrink to ~180px wide, 2-pass box blur, return softly blurred bitmap
        val smallW = (src.width / 5).coerceIn(64, 200)
        val smallH = (src.height / 5).coerceIn(40, 140)
        val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)
        val work = small.copy(Bitmap.Config.ARGB_8888, true)
        if (small !== src) small.recycle()
        boxBlur(work, radius = 4, passes = 2)
        src.recycle()
        return work
    }

    private fun boxBlur(bmp: Bitmap, radius: Int, passes: Int) {
        val w = bmp.width
        val h = bmp.height
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        bmp.getPixels(pix, 0, w, 0, 0, w, h)
        val div = radius * 2 + 1

        repeat(passes) {
            // Horizontal pass
            for (y in 0 until h) {
                val rowOff = y * w
                var rSum = 0; var gSum = 0; var bSum = 0
                for (i in -radius..radius) {
                    val c = pix[rowOff + i.coerceIn(0, w - 1)]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[rowOff + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val outIdx = (x - radius).coerceIn(0, w - 1)
                    val inIdx = (x + radius + 1).coerceIn(0, w - 1)
                    val cOut = pix[rowOff + outIdx]
                    val cIn = pix[rowOff + inIdx]
                    rSum += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                    gSum += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
            // Vertical pass
            for (x in 0 until w) {
                var rSum = 0; var gSum = 0; var bSum = 0
                for (i in -radius..radius) {
                    val c = tmp[i.coerceIn(0, h - 1) * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val outIdx = (y - radius).coerceIn(0, h - 1)
                    val inIdx = (y + radius + 1).coerceIn(0, h - 1)
                    val cOut = tmp[outIdx * w + x]
                    val cIn = tmp[inIdx * w + x]
                    rSum += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                    gSum += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }
        bmp.setPixels(pix, 0, w, 0, 0, w, h)
    }

    private fun cleanupOldFiles(dir: File) {
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("kb_bg_") && f.name.endsWith(".jpg")) {
                runCatching { f.delete() }
            }
        }
    }
}
