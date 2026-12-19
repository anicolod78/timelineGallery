package it.photogallery.data.whatsapp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Distingue le foto vere dalle immagini che girano su WhatsApp: meme, cartoline di
 * buongiorno e buonanotte, scritte su sfondo piatto.
 *
 * E' tutta logica pura, senza dipendenze da Android, per due motivi: si puo' provare
 * con i test unitari, e le misure sull'immagine (fatte da ImageProbe) restano separate
 * dalle regole con cui si decide.
 *
 * Nessuna euristica e' infallibile: il punteggio serve a proporre una scelta, non a
 * imporla. L'utente vede sempre cosa verrebbe scartato e con quale motivo.
 */

/** Quanto deve essere severo il filtro. */
enum class ImportStrictness(val label: String, val threshold: Int, val hint: String) {
    PRUDENTE("Prudente", 72, "Scarta solo i casi evidenti: rischi qualche meme in piu'"),
    NORMALE("Normale", 52, "Compromesso consigliato"),
    AGGRESSIVO("Aggressivo", 38, "Scarta di piu': controlla che non sparisca qualche foto")
}

/** Un indizio che ha spostato il punteggio, con la spiegazione da mostrare. */
data class Signal(val label: String, val delta: Int)

/**
 * Le misure fatte su un'immagine. Tutti i valori di colore vengono da una miniatura
 * ridotta (circa 96 px di lato), non dall'immagine intera: costa poco e basta.
 */
data class ImageFacts(
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    /** ora locale in cui il file e' arrivato sul telefono, 0..23 */
    val receivedHour: Int,
    /** true se sta nella sottocartella "Sent": l'hai mandata tu */
    val fromSentFolder: Boolean,
    /** colori distinti nella miniatura, quantizzati a 5 bit per canale */
    val distinctColors: Int,
    /** quota di pixel che cade nei 4 colori piu' frequenti (0..1) */
    val flatFraction: Float,
    /** quota di pixel quasi bianchi o quasi neri (0..1) */
    val extremeFraction: Float,
    /** saturazione media (0..1) */
    val meanSaturation: Float,
    /** true se il bordo esterno e' praticamente di un colore solo */
    val uniformBorder: Boolean,
    /** true se c'e' una fascia di scritte sovrapposta */
    val textBand: Boolean = false,
    /** tag EXIF Software, se presente */
    val editorSoftware: String? = null,
    /** true se ci sono marca/modello della fotocamera nei metadati */
    val hasExifCamera: Boolean = false
) {
    val megapixel: Double get() = width.toDouble() * height / 1_000_000.0

    /** bit per pixel: la grafica piatta comprime molto piu' di una fotografia */
    val bitsPerPixel: Double
        get() = if (width <= 0 || height <= 0) 0.0 else sizeBytes * 8.0 / (width.toDouble() * height)

    /** rapporto fra lato lungo e lato corto, sempre >= 1 */
    val ratio: Double
        get() {
            if (width <= 0 || height <= 0) return 1.0
            val a = max(width, height).toDouble()
            val b = min(width, height).toDouble()
            return a / b
        }
}

data class Judgement(
    val score: Int,
    val keep: Boolean,
    /** gli indizi che la fanno sembrare un meme o una cartolina */
    val reasonDiscard: String,
    /** gli indizi che la fanno sembrare una fotografia */
    val reasonKeep: String,
    val signals: List<Signal>
) {
    /** La motivazione da mostrare, coerente con la decisione presa. */
    val reason: String get() = if (keep) reasonKeep else reasonDiscard
}

object ImportClassifier {

    /** Programmi di grafica: se hanno toccato l'immagine, non e' uno scatto. */
    private val DESIGN_APPS = listOf(
        "picsart", "photoshop", "canva", "pixlr", "gimp", "meitu", "photogrid",
        "instasize", "phonto", "textart", "quotes", "poster", "collage", "photolayers"
    )

    /** Fasce in cui circolano gli auguri del mattino e della sera. */
    private fun greetingHour(h: Int): Boolean = h in 5..9 || h in 21..23 || h == 0

    fun judge(f: ImageFacts, strictness: ImportStrictness): Judgement {
        val s = ArrayList<Signal>(12)

        // --- colore: e' qui che si vede la differenza fra una scena e una grafica ---
        when {
            f.flatFraction >= 0.70f -> s += Signal("grandi zone di colore piatto", 26)
            f.flatFraction >= 0.58f -> s += Signal("molte zone di colore piatto", 20)
            f.flatFraction >= 0.45f -> s += Signal("parecchie zone di colore piatto", 13)
            f.flatFraction <= 0.18f -> s += Signal("colori distribuiti come in una scena", -14)
        }
        when {
            f.distinctColors in 1..40 -> s += Signal("pochissimi colori diversi", 20)
            f.distinctColors in 41..120 -> s += Signal("pochi colori diversi", 14)
            f.distinctColors >= 600 -> s += Signal("gamma di colori ampia", -12)
        }
        when {
            f.extremeFraction >= 0.35f -> s += Signal("molto bianco o nero pieno, come dietro a una scritta", 22)
            f.extremeFraction >= 0.20f -> s += Signal("fondo chiaro o scuro uniforme", 10)
        }
        if (f.uniformBorder) s += Signal("bordo o cornice a tinta unita", 12)
        if (f.textBand) s += Signal("una fascia di scritte sopra all'immagine", 16)
        if (f.meanSaturation >= 0.55f && f.flatFraction >= 0.38f) {
            s += Signal("colori molto accesi su fondo piatto", 10)
        }
        // le cartoline di auguri sono sgargianti come nessuna fotografia
        if (f.meanSaturation >= 0.62f) s += Signal("colori da cartolina, piu' accesi di una foto", 12)

        // --- geometria: le fotocamere non fanno quadrati ---
        val r = f.ratio
        when {
            r <= 1.04 -> s += Signal("immagine quadrata", 22)
            isCameraRatio(r) -> s += Signal("proporzioni da fotocamera", -12)
            r >= 2.3 -> s += Signal("formato molto allungato", 10)
        }
        when {
            f.megapixel < 0.12 -> s += Signal("risoluzione molto bassa", 22)
            f.megapixel < 0.35 -> s += Signal("risoluzione bassa", 13)
            f.megapixel >= 1.2 -> s += Signal("risoluzione da scatto", -12)
        }

        // --- peso del file rispetto ai pixel: indizio debole, pesa poco ---
        val bpp = f.bitsPerPixel
        when {
            bpp in 0.0001..0.12 -> s += Signal("file troppo leggero per una foto", 12)
            bpp >= 0.75 -> s += Signal("file denso come una fotografia", -8)
        }

        // --- metadati ---
        val sw = f.editorSoftware?.lowercase()
        if (sw != null && DESIGN_APPS.any { sw.contains(it) }) {
            s += Signal("creata con un programma di grafica", 26)
        }
        if (f.hasExifCamera) s += Signal("metadati della fotocamera presenti", -24)

        // --- contesto ---
        if (f.fromSentFolder) s += Signal("l'hai inviata tu", -10)

        var score = s.sumOf { it.delta }

        // L'orario da solo non dice niente: conta solo se l'immagine e' gia' sospetta.
        if (score >= 32 && greetingHour(f.receivedHour)) {
            val sig = Signal("arrivata nell'orario degli auguri", 12)
            s += sig
            score += sig.delta
        }

        score = score.coerceIn(0, 100)
        val keep = score < strictness.threshold
        return Judgement(score, keep, summarize(s, discard = true), summarize(s, discard = false), s)
    }

    /** 4:3, 3:2, 16:9 e i loro verticali, con un po' di tolleranza. */
    private fun isCameraRatio(r: Double): Boolean =
        listOf(4.0 / 3, 3.0 / 2, 16.0 / 9, 5.0 / 4).any { abs(r - it) <= 0.035 }

    /** I due indizi che hanno pesato di piu', nella direzione richiesta. */
    private fun summarize(signals: List<Signal>, discard: Boolean): String {
        val picked = if (discard) {
            signals.filter { it.delta > 0 }.sortedByDescending { it.delta }
        } else {
            signals.filter { it.delta < 0 }.sortedBy { it.delta }
        }.take(2).map { it.label }

        if (picked.isEmpty()) return if (discard) "piu' indizi insieme" else "nessun indizio di meme"
        return picked.joinToString(", ")
    }
}
