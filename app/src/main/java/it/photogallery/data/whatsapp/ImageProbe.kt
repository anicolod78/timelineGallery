package it.photogallery.data.whatsapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import it.photogallery.model.MediaItem
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Misura un'immagine per capire se e' una fotografia o una grafica: colori, zone piatte,
 * bordo, metadati. Produce anche le due impronte usate per non copiare doppioni.
 *
 * Il file viene letto una volta sola e tenuto in memoria: le immagini di WhatsApp pesano
 * poche centinaia di KB, e cosi' si evita di rileggere il file per l'hash.
 */
class ImageProbe(private val context: Context) {

    data class Result(
        val facts: ImageFacts,
        /** SHA-1 del contenuto: riconosce il file identico */
        val contentHash: String,
        /** impronta percettiva: riconosce la stessa immagine ricompressa */
        val perceptualHash: Long,
        /** miniatura 9x8 in scala di grigi: confronto affidabile anche sulle immagini piatte */
        val thumb: IntArray
    )

    companion object {
        /** lato della miniatura su cui si misurano i colori */
        private const val SAMPLE_SIDE = 96
        /** oltre questa dimensione si lavora a flusso invece che in memoria */
        private const val IN_MEMORY_LIMIT = 12L * 1024 * 1024
    }

    fun probe(item: MediaItem, fromSentFolder: Boolean): Result? {
        val bytes = if (item.size in 1..IN_MEMORY_LIMIT) readAll(item) else null

        // con inJustDecodeBounds la decodifica restituisce null per definizione:
        // quello che conta e' che lo stream ci sia, non il bitmap
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = openStream(item, bytes) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(w, h, SAMPLE_SIDE)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val smallStream = openStream(item, bytes) ?: return null
        val small = smallStream.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null

        val stats = try {
            colorStats(small)
        } finally {
            small.recycle()
        }

        val exif = readExif(item, bytes)

        val facts = ImageFacts(
            width = w,
            height = h,
            sizeBytes = item.size,
            receivedHour = hourOf(item.modified),
            fromSentFolder = fromSentFolder,
            distinctColors = stats.distinctColors,
            flatFraction = stats.flatFraction,
            extremeFraction = stats.extremeFraction,
            meanSaturation = stats.meanSaturation,
            uniformBorder = stats.uniformBorder,
            textBand = stats.textBand,
            editorSoftware = exif?.first,
            hasExifCamera = exif?.second ?: false
        )
        return Result(facts, sha1(item, bytes), stats.perceptualHash, stats.thumb)
    }

    // ------------------------------------------------------------------ misure

    private data class Stats(
        val distinctColors: Int,
        val flatFraction: Float,
        val extremeFraction: Float,
        val meanSaturation: Float,
        val uniformBorder: Boolean,
        val textBand: Boolean,
        val perceptualHash: Long,
        val thumb: IntArray
    )

    private fun colorStats(bm: Bitmap): Stats {
        val w = bm.width
        val h = bm.height
        val n = w * h
        if (n <= 0) return Stats(0, 0f, 0f, 0f, false, false, 0L, IntArray(0))

        val pixels = IntArray(n)
        bm.getPixels(pixels, 0, w, 0, 0, w, h)

        // istogramma sui colori quantizzati a 5 bit per canale (32768 possibili)
        val hist = HashMap<Int, Int>(1024)
        var extremes = 0
        var satSum = 0.0
        val gray = IntArray(n)

        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF

            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            hist[key] = (hist[key] ?: 0) + 1

            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            satSum += if (mx == 0) 0.0 else (mx - mn).toDouble() / mx

            val lum = (r * 299 + g * 587 + b * 114) / 1000
            gray[i] = lum
            if (lum >= 243 || lum <= 12) extremes++
        }

        val topFour = hist.values.sortedDescending().take(4).sum()
        val grid = grayGrid(bm)

        return Stats(
            distinctColors = hist.size,
            flatFraction = topFour.toFloat() / n,
            extremeFraction = extremes.toFloat() / n,
            meanSaturation = (satSum / n).toFloat(),
            uniformBorder = borderIsUniform(pixels, w, h),
            textBand = ImageSignals.hasTextBand(gray, w, h),
            perceptualHash = PerceptualHash.dHash(grid),
            thumb = grid
        )
    }

    /**
     * Cornici e sfondi a tinta unita: tipici delle cartoline, rari in una foto.
     * Si guardano due anelli, il bordo esterno e uno leggermente rientrato, perche'
     * molte cartoline hanno la cornice staccata dal margine.
     */
    private fun borderIsUniform(pixels: IntArray, w: Int, h: Int): Boolean =
        ringIsUniform(pixels, w, h, 0) || ringIsUniform(pixels, w, h, (minOf(w, h) * 6) / 100)

    private fun ringIsUniform(pixels: IntArray, w: Int, h: Int, inset: Int): Boolean {
        if (w < 8 || h < 8) return false
        if (inset < 0 || inset * 2 >= minOf(w, h) - 2) return false
        val ring = ArrayList<Int>((w + h) * 2)
        for (x in inset until w - inset) {
            ring += pixels[inset * w + x]
            ring += pixels[(h - 1 - inset) * w + x]
        }
        for (y in inset until h - inset) {
            ring += pixels[y * w + inset]
            ring += pixels[y * w + w - 1 - inset]
        }
        if (ring.isEmpty()) return false

        val counts = HashMap<Int, Int>(64)
        for (p in ring) {
            val key = (((p shr 16 and 0xFF) shr 4) shl 8) or
                (((p shr 8 and 0xFF) shr 4) shl 4) or ((p and 0xFF) shr 4)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val dominant = counts.values.maxOrNull() ?: 0
        return dominant.toFloat() / ring.size >= 0.85f
    }

    /** Griglia 9x8 di luminosita' per l'impronta percettiva. */
    private fun grayGrid(bm: Bitmap): IntArray {
        val cols = PerceptualHash.COLS
        val rows = PerceptualHash.ROWS
        val grid = IntArray(cols * rows)
        val cellW = max(1, bm.width / cols)
        val cellH = max(1, bm.height / rows)
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                var sum = 0L
                var count = 0
                val x0 = x * cellW
                val y0 = y * cellH
                for (dy in 0 until cellH) {
                    val py = y0 + dy
                    if (py >= bm.height) break
                    for (dx in 0 until cellW) {
                        val px = x0 + dx
                        if (px >= bm.width) break
                        val p = bm.getPixel(px, py)
                        sum += ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                        count++
                    }
                }
                grid[y * cols + x] = if (count == 0) 0 else (sum / count).toInt()
            }
        }
        return grid
    }

    /** Software usato e presenza di marca/modello della fotocamera. */
    private fun readExif(item: MediaItem, bytes: ByteArray?): Pair<String?, Boolean>? = try {
        openStream(item, bytes)?.use { stream ->
            val ex = ExifInterface(stream)
            val software = ex.getAttribute(ExifInterface.TAG_SOFTWARE)
            val hasCamera = !ex.getAttribute(ExifInterface.TAG_MAKE).isNullOrBlank() ||
                !ex.getAttribute(ExifInterface.TAG_MODEL).isNullOrBlank()
            software to hasCamera
        }
    } catch (t: Throwable) {
        null
    }

    // ------------------------------------------------------------------ utilita'

    private fun sampleSizeFor(w: Int, h: Int, target: Int): Int {
        var sample = 1
        var side = min(w, h)
        while (side / 2 >= target) {
            side /= 2
            sample *= 2
        }
        return sample
    }

    private fun readAll(item: MediaItem): ByteArray? = try {
        rawStream(item)?.use { it.readBytes() }
    } catch (t: Throwable) {
        null
    }

    private fun openStream(item: MediaItem, bytes: ByteArray?): InputStream? =
        if (bytes != null) ByteArrayInputStream(bytes) else rawStream(item)

    /**
     * Apre il file per la lettura.
     *
     * L'uri viene prima del percorso, e non e' un dettaglio: per le cartelle aggiunte
     * col selettore di sistema l'indice conserva anche un percorso leggibile, comodo da
     * mostrare, che pero' non si puo' aprire (EACCES) perche' il permesso e' legato
     * all'uri e non al percorso. Il percorso resta come ripiego per le cartelle aggiunte
     * direttamente.
     */
    private fun rawStream(item: MediaItem): InputStream? {
        try {
            context.contentResolver.openInputStream(item.uri)?.let { return it }
        } catch (t: Throwable) {
            // si prova comunque con il percorso
        }
        val path = item.path ?: return null
        return try {
            if (File(path).isFile) FileInputStream(path) else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun sha1(item: MediaItem, bytes: ByteArray?): String = try {
        val digest = MessageDigest.getInstance("SHA-1")
        if (bytes != null) {
            digest.update(bytes)
        } else {
            rawStream(item)?.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
        }
        digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    } catch (t: Throwable) {
        ""
    }

    private fun hourOf(millis: Long): Int = try {
        Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.HOUR_OF_DAY)
    } catch (t: Throwable) {
        12
    }
}
