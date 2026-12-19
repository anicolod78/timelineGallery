package it.photogallery.data.whatsapp

/**
 * Impronta percettiva (dHash) per riconoscere la stessa immagine anche quando i byte
 * sono diversi: su WhatsApp una cartolina inoltrata viene ricompressa a ogni giro, e
 * il confronto esatto non la riconoscerebbe piu'.
 *
 * Confronta la luminosita' di pixel adiacenti su una griglia 9x8: quello che conta e'
 * l'andamento chiaro/scuro, che resta lo stesso dopo ricompressione e ridimensionamento.
 */
object PerceptualHash {

    const val COLS = 9
    const val ROWS = 8

    /**
     * @param gray luminosita' 0..255 di una griglia COLS x ROWS, riga per riga.
     * @return 64 bit di impronta, 0 se l'input non ha la dimensione attesa.
     */
    fun dHash(gray: IntArray): Long {
        if (gray.size != COLS * ROWS) return 0L
        var hash = 0L
        var bit = 0
        for (y in 0 until ROWS) {
            for (x in 0 until COLS - 1) {
                val left = gray[y * COLS + x]
                val right = gray[y * COLS + x + 1]
                if (left > right) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    /** Quanti bit differiscono: 0 = identiche, oltre 10 = immagini diverse. */
    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * Soglia volutamente stretta: meglio copiare un doppione in piu' che buttare
     * una foto diversa scambiandola per una gia' vista.
     */
    fun similar(a: Long, b: Long, maxDistance: Int = 5): Boolean {
        if (a == 0L || b == 0L) return false
        return distance(a, b) <= maxDistance
    }

    /**
     * Differenza media fra due miniature in scala di grigi, 0..255.
     *
     * Serve dove l'impronta a bit non e' affidabile: in un'immagine quasi tutta bianca
     * i pixel vicini sono praticamente uguali, e il confronto "piu' chiaro o piu' scuro"
     * finisce per misurare il rumore della compressione invece del contenuto.
     */
    fun meanAbsDiff(a: IntArray, b: IntArray): Int {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 255
        var sum = 0L
        for (i in a.indices) {
            val d = a[i] - b[i]
            sum += if (d < 0) -d else d
        }
        return (sum / a.size).toInt()
    }

    /** Due miniature cosi' vicine possono venire solo dalla stessa immagine. */
    fun sameImage(a: IntArray, b: IntArray, maxDiff: Int = 8): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return meanAbsDiff(a, b) <= maxDiff
    }

    /** La miniatura si salva nell'indice come stringa esadecimale. */
    fun encode(gray: IntArray): String {
        val sb = StringBuilder(gray.size * 2)
        for (v in gray) sb.append(java.lang.String.format(java.util.Locale.ROOT, "%02x", v.coerceIn(0, 255)))
        return sb.toString()
    }

    fun decode(s: String?): IntArray {
        if (s.isNullOrEmpty() || s.length % 2 != 0) return IntArray(0)
        return try {
            IntArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) }
        } catch (t: Throwable) {
            IntArray(0)
        }
    }
}
