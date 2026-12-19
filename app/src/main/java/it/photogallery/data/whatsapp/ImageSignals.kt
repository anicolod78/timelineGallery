package it.photogallery.data.whatsapp

/**
 * Misure sulla miniatura in scala di grigi che non riguardano il colore.
 * Logica pura: si puo' provare con i test unitari.
 */
object ImageSignals {

    /** Salto di luminosita' oltre il quale si parla di bordo netto. */
    private const val EDGE = 40

    /** Quanti bordi netti deve avere una riga per sembrare una riga di testo. */
    private const val EDGES_PER_ROW = 8

    /**
     * Riconosce una fascia di scritte sovrapposta all'immagine: e' quello che distingue
     * una cartolina di auguri da una fotografia di fiori.
     *
     * Il testo produce righe fitte di bordi netti, concentrate in poche righe vicine.
     * Il criterio e' proprio questo contrasto: tanti bordi in una fascia, calma intorno.
     * Un'immagine piena di dettaglio ovunque (una foto) non lo fa scattare, perche'
     * li' le righe fitte sono quasi tutte.
     */
    fun hasTextBand(gray: IntArray, w: Int, h: Int): Boolean {
        if (w < 16 || h < 16 || gray.size < w * h) return false

        var highRows = 0
        var longestRun = 0
        var run = 0

        for (y in 0 until h) {
            var edges = 0
            val base = y * w
            for (x in 0 until w - 1) {
                val d = gray[base + x + 1] - gray[base + x]
                if (d > EDGE || d < -EDGE) edges++
            }
            if (edges >= EDGES_PER_ROW) {
                highRows++
                run++
                if (run > longestRun) longestRun = run
            } else {
                run = 0
            }
        }

        val frac = highRows.toFloat() / h
        return frac in 0.05f..0.40f && longestRun >= 3
    }
}
