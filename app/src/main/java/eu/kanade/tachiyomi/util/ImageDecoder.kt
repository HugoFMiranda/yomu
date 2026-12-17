package eu.kanade.tachiyomi.util

import android.graphics.Bitmap
import java.io.IOException
import java.io.InputStream
import tachiyomi.decoder.ImageDecoder as NativeImageDecoder

/**
 * Used by extensions. Decodes images with the app's own image decoder, for formats Android can't
 * decode on every version (AVIF, JPEG XL, HEIF).
 */
@Suppress("UNUSED")
object ImageDecoder {

    /**
     * Decode an image, or the first frame of an animated one. Blocking; safe to call from
     * several threads.
     *
     * @since tachiyomix 1.7
     * @param stream the encoded image, read to the end. The caller closes it.
     * @return a new [Bitmap.Config.ARGB_8888] bitmap, recycled by the caller.
     * @throws IOException if the image can't be decoded.
     */
    fun decode(stream: InputStream): Bitmap {
        val decoder = NativeImageDecoder.newInstance(stream) ?: throw IOException("Unsupported image")
        return try {
            decoder.decode() ?: throw IOException("Failed to decode image")
        } finally {
            decoder.recycle()
        }
    }
}
