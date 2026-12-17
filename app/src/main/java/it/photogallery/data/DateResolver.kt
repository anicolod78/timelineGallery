package it.photogallery.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import it.photogallery.model.DateSource
import java.io.InputStream
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.regex.Pattern

data class ResolvedDate(val millis: Long, val source: DateSource)

/**
 * Ricava la data di scatto di un file.
 *
 * Ordine: nome file -> EXIF (immagini) -> metadati (video, opzionale) -> data di modifica.
 *
 * Il nome file viene prima dell'EXIF di proposito: i file di WhatsApp/Telegram/Signal hanno
 * l'EXIF rimosso ma conservano la data nel nome (IMG-20231225-WA0001.jpg), e la data di
 * modifica viene persa a ogni copia o backup. Per le foto della fotocamera i due valori
 * coincidono comunque.
 */
object DateResolver {

    private const val MIN_YEAR = 1990

    private class NamePattern(regex: String, val hasTime: Boolean) {
        val pattern: Pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE)
    }

    // I gruppi sono sempre: 1=anno 2=mese 3=giorno [4=ora 5=min 6=sec]
    private val patterns = listOf(
        // WhatsApp: IMG-20231225-WA0001.jpg / VID-20231225-WA0002.mp4 / PTT-...
        NamePattern("""(?:IMG|VID|AUD|PTT|STK|DOC)-(\d{4})(\d{2})(\d{2})-WA\d+""", false),
        // Telegram: photo_2023-12-25_10-11-12.jpg
        NamePattern("""(\d{4})-(\d{2})-(\d{2})[_ ](\d{2})-(\d{2})-(\d{2})""", true),
        // Signal: signal-2023-12-25-101112.jpg
        NamePattern("""signal[-_](\d{4})-(\d{2})-(\d{2})-(\d{2})(\d{2})(\d{2})""", true),
        // Pixel: PXL_20231225_101112345.jpg
        NamePattern("""PXL_(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})(\d{2})""", true),
        // IMG_20231225_101112 / VID_20231225_101112 / 20231225_101112 / Screenshot_20231225-101112
        NamePattern("""(?:^|[^\d])(\d{4})(\d{2})(\d{2})[_\-. T](\d{2})(\d{2})(\d{2})""", true),
        // 2023-12-25 10.11.12 (iOS/Dropbox) e 2023-12-25_10.11.12
        NamePattern("""(\d{4})-(\d{2})-(\d{2})[ _T](\d{2})[.:\-](\d{2})[.:\-](\d{2})""", true),
        // Solo data: IMG-20231225 / 2023-12-25 / 20231225
        NamePattern("""(?:^|[^\d])(\d{4})-(\d{2})-(\d{2})(?:[^\d]|$)""", false),
        NamePattern("""(?:^|[^\d])(\d{4})(\d{2})(\d{2})(?:[^\d]|$)""", false)
    )

    // Timestamp unix in millisecondi dentro al nome (es. 1703502672000.jpg di certi backup)
    private val epochPattern = Pattern.compile("""(?:^|[^\d])(1[0-9]{12})(?:[^\d]|$)""")

    fun fromName(name: String): Long? {
        for (p in patterns) {
            val m = p.pattern.matcher(name)
            if (!m.find()) continue
            val year = m.group(1)!!.toInt()
            val month = m.group(2)!!.toInt()
            val day = m.group(3)!!.toInt()
            var hour = 0; var min = 0; var sec = 0
            if (p.hasTime && m.groupCount() >= 6) {
                hour = m.group(4)!!.toInt(); min = m.group(5)!!.toInt(); sec = m.group(6)!!.toInt()
            }
            val millis = toMillis(year, month, day, hour, min, sec) ?: continue
            return millis
        }
        val em = epochPattern.matcher(name)
        if (em.find()) {
            val v = em.group(1)!!.toLong()
            if (isSane(v)) return v
        }
        return null
    }

    private fun toMillis(year: Int, month: Int, day: Int, h: Int, mi: Int, s: Int): Long? {
        if (year < MIN_YEAR || year > 2100) return null
        if (month !in 1..12 || day !in 1..31) return null
        if (h !in 0..23 || mi !in 0..59 || s !in 0..59) return null
        val cal = GregorianCalendar()
        cal.isLenient = false
        return try {
            cal.clear()
            cal.set(year, month - 1, day, h, mi, s)
            val t = cal.timeInMillis
            if (isSane(t)) t else null
        } catch (e: Exception) {
            null
        }
    }

    private fun isSane(t: Long): Boolean {
        val min = GregorianCalendar(MIN_YEAR, 0, 1).timeInMillis
        val max = System.currentTimeMillis() + 2L * 365 * 24 * 3600 * 1000
        return t in min..max
    }

    /** EXIF DateTimeOriginal, letto da uno stream (funziona sia per file che per SAF). */
    fun fromExif(stream: InputStream): Long? = try {
        val exif = ExifInterface(stream)
        val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
        raw?.let { parseExifDate(it) }
    } catch (e: Throwable) {
        null
    }

    private fun parseExifDate(raw: String): Long? {
        // formato "yyyy:MM:dd HH:mm:ss"
        val t = raw.trim()
        if (t.length < 19) return null
        return try {
            toMillis(
                t.substring(0, 4).toInt(),
                t.substring(5, 7).toInt(),
                t.substring(8, 10).toInt(),
                t.substring(11, 13).toInt(),
                t.substring(14, 16).toInt(),
                t.substring(17, 19).toInt()
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Metadati del contenitore video (lento: usato solo se abilitato nelle impostazioni). */
    fun fromVideoMetadata(context: Context, uri: Uri): Long? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            val raw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE) ?: return null
            // formato "20231225T101112.000Z"
            if (raw.length < 15) return null
            val cal = GregorianCalendar(TimeZone.getTimeZone("UTC"))
            cal.clear()
            cal.set(
                raw.substring(0, 4).toInt(),
                raw.substring(4, 6).toInt() - 1,
                raw.substring(6, 8).toInt(),
                raw.substring(9, 11).toInt(),
                raw.substring(11, 13).toInt(),
                raw.substring(13, 15).toInt()
            )
            val t = cal.timeInMillis
            if (isSane(t)) t else null
        } catch (e: Throwable) {
            null
        } finally {
            try { mmr.release() } catch (e: Exception) { }
        }
    }

    fun yearOf(millis: Long): Int = calendarOf(millis).get(Calendar.YEAR)
    fun monthOf(millis: Long): Int = calendarOf(millis).get(Calendar.MONTH) + 1
    fun dayOf(millis: Long): Int = calendarOf(millis).get(Calendar.DAY_OF_MONTH)

    private val cal = ThreadLocal.withInitial { GregorianCalendar() }
    private fun calendarOf(millis: Long): Calendar {
        val c = cal.get()!!
        c.timeInMillis = millis
        return c
    }
}
