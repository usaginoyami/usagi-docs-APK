package com.usaginoyami.docs

import java.util.IdentityHashMap

/** Guarda as imagens achadas num documento (sem repetir) e entrega o número de cada uma. */
internal class ImageSink(private val maxImages: Int = 80, private val maxTotal: Long = 30_000_000) {
    val images = ArrayList<ByteArray>()
    private val seen = IdentityHashMap<ByteArray, Int>()
    private var total = 0L

    /** Número da imagem, ou null se não for PNG/JPEG/GIF/BMP/WebP ou se já passou do limite. */
    fun add(data: ByteArray): Int? {
        seen[data]?.let { return it }
        if (!isSupportedImage(data) || images.size >= maxImages || total + data.size > maxTotal) return null
        images += data
        total += data.size
        seen[data] = images.size - 1
        return images.size - 1
    }

    companion object {
        /** Reconhece pelo começo do arquivo (EMF, WMF e SVG não entram: o Android não abre). */
        fun isSupportedImage(d: ByteArray): Boolean {
            fun b(i: Int) = if (i < d.size) d[i].toInt() and 0xFF else -1
            return when {
                b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 -> true
                b(0) == 0xFF && b(1) == 0xD8 -> true
                b(0) == 'G'.code && b(1) == 'I'.code && b(2) == 'F'.code -> true
                b(0) == 'B'.code && b(1) == 'M'.code -> true
                b(0) == 'R'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == 'F'.code &&
                    b(8) == 'W'.code && b(9) == 'E'.code && b(10) == 'B'.code && b(11) == 'P'.code -> true
                else -> false
            }
        }
    }
}
