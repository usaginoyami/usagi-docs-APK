package com.usaginoyami.docs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Miniatura da primeira página de um PDF, com cache em memória e em disco. */
object PdfThumbs {
    private const val WIDTH = 260
    private const val MAX_HEIGHT = 420

    private val memory = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val failed = HashSet<String>()
    private val gate = Semaphore(2)

    suspend fun load(context: Context, path: String, modifiedMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val key = "$path|$modifiedMs"
        memory.get(key)?.let { return@withContext it }
        if (synchronized(failed) { key in failed }) return@withContext null
        gate.withPermit {
            val cacheFile = File(File(context.cacheDir, "thumbs"), md5(key) + ".jpg")
            var bmp: Bitmap? = if (cacheFile.exists()) BitmapFactory.decodeFile(cacheFile.path) else null
            if (bmp == null) {
                bmp = render(path)
                if (bmp != null) {
                    try {
                        cacheFile.parentFile?.mkdirs()
                        cacheFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                    } catch (e: java.io.IOException) {
                        // sem cache em disco: só perde a velocidade na próxima vez
                    }
                }
            }
            if (bmp != null) memory.put(key, bmp) else synchronized(failed) { failed += key }
            bmp
        }
    }

    private fun render(path: String): Bitmap? = try {
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount == 0) return@use null
                renderer.openPage(0).use { page ->
                    val h = (WIDTH.toLong() * page.height / page.width).toInt().coerceIn(1, MAX_HEIGHT)
                    val bmp = Bitmap.createBitmap(WIDTH, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    } catch (e: Exception) {
        null // PDF com senha, corrompido ou ilegível: fica o ícone
    }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
