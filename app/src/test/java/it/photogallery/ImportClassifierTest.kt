package it.photogallery

import it.photogallery.data.whatsapp.ImageFacts
import it.photogallery.data.whatsapp.ImageSignals
import it.photogallery.data.whatsapp.ImportClassifier
import it.photogallery.data.whatsapp.ImportStrictness
import it.photogallery.data.whatsapp.PerceptualHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I casi sono quelli veri che girano su WhatsApp. I numeri (colori, zone piatte,
 * peso) vengono da immagini reali di ciascun tipo: una foto compressa da WhatsApp,
 * una cartolina di buongiorno, un meme con scritta su fondo bianco.
 */
class ImportClassifierTest {

    private fun kb(n: Int) = n * 1024L

    // ---------------------------------------------------------------- foto vere

    private val fotoRicevuta = ImageFacts(
        width = 1600, height = 1200, sizeBytes = kb(140), receivedHour = 15,
        fromSentFolder = false, distinctColors = 1800, flatFraction = 0.10f,
        extremeFraction = 0.02f, meanSaturation = 0.35f, uniformBorder = false
    )

    private val fotoInviataDaMe = ImageFacts(
        width = 1080, height = 1920, sizeBytes = kb(160), receivedHour = 11,
        fromSentFolder = true, distinctColors = 1200, flatFraction = 0.12f,
        extremeFraction = 0.03f, meanSaturation = 0.30f, uniformBorder = false
    )

    @Test
    fun `una foto ricevuta viene tenuta a ogni livello`() {
        for (s in ImportStrictness.values()) {
            assertTrue("livello $s", ImportClassifier.judge(fotoRicevuta, s).keep)
        }
    }

    @Test
    fun `una foto che ho inviato io viene tenuta`() {
        assertTrue(ImportClassifier.judge(fotoInviataDaMe, ImportStrictness.AGGRESSIVO).keep)
    }

    @Test
    fun `la motivazione di una foto tenuta cita gli indizi giusti`() {
        val j = ImportClassifier.judge(fotoRicevuta, ImportStrictness.NORMALE)
        assertTrue(j.reason, j.reason.contains("fotocamera") || j.reason.contains("colori"))
    }

    // ------------------------------------------------------------ meme e auguri

    private val memeSuFondoBianco = ImageFacts(
        width = 1080, height = 1080, sizeBytes = kb(90), receivedHour = 13,
        fromSentFolder = false, distinctColors = 90, flatFraction = 0.74f,
        extremeFraction = 0.42f, meanSaturation = 0.20f, uniformBorder = true
    )

    private val buongiornoConFiori = ImageFacts(
        width = 800, height = 800, sizeBytes = kb(95), receivedHour = 7,
        fromSentFolder = false, distinctColors = 350, flatFraction = 0.52f,
        extremeFraction = 0.15f, meanSaturation = 0.62f, uniformBorder = true
    )

    private val buonanotteScura = ImageFacts(
        width = 720, height = 1280, sizeBytes = kb(60), receivedHour = 23,
        fromSentFolder = false, distinctColors = 60, flatFraction = 0.68f,
        extremeFraction = 0.38f, meanSaturation = 0.50f, uniformBorder = false
    )

    private val cartolinaMinuscola = ImageFacts(
        width = 400, height = 400, sizeBytes = kb(20), receivedHour = 6,
        fromSentFolder = false, distinctColors = 30, flatFraction = 0.80f,
        extremeFraction = 0.30f, meanSaturation = 0.45f, uniformBorder = true
    )

    @Test
    fun `il meme su fondo bianco viene scartato anche col filtro prudente`() {
        assertFalse(ImportClassifier.judge(memeSuFondoBianco, ImportStrictness.PRUDENTE).keep)
    }

    @Test
    fun `il buongiorno con i fiori viene scartato al livello normale`() {
        assertFalse(ImportClassifier.judge(buongiornoConFiori, ImportStrictness.NORMALE).keep)
    }

    @Test
    fun `il buonanotte scuro viene scartato al livello normale`() {
        assertFalse(ImportClassifier.judge(buonanotteScura, ImportStrictness.NORMALE).keep)
    }

    @Test
    fun `la cartolina piccola viene scartata`() {
        assertFalse(ImportClassifier.judge(cartolinaMinuscola, ImportStrictness.NORMALE).keep)
    }

    @Test
    fun `la motivazione di uno scarto e' leggibile e non vuota`() {
        val j = ImportClassifier.judge(memeSuFondoBianco, ImportStrictness.NORMALE)
        assertTrue(j.reason.length > 10)
        assertFalse(j.reason.contains("null"))
    }

    // ------------------------------------------------------- livelli di severita'

    @Test
    fun `il livello prudente tiene quello che aggressivo scarta`() {
        val prudente = ImportClassifier.judge(buonanotteScura, ImportStrictness.PRUDENTE)
        val aggressivo = ImportClassifier.judge(buonanotteScura, ImportStrictness.AGGRESSIVO)
        assertTrue(prudente.keep)
        assertFalse(aggressivo.keep)
        assertEquals("il punteggio non dipende dal livello", prudente.score, aggressivo.score)
    }

    @Test
    fun `l'orario da solo non basta a scartare una foto`() {
        val fotoAlleSette = fotoRicevuta.copy(receivedHour = 7)
        assertTrue(ImportClassifier.judge(fotoAlleSette, ImportStrictness.AGGRESSIVO).keep)
        assertEquals(
            "l'orario non deve spostare il punteggio di una foto",
            ImportClassifier.judge(fotoRicevuta, ImportStrictness.NORMALE).score,
            ImportClassifier.judge(fotoAlleSette, ImportStrictness.NORMALE).score
        )
    }

    @Test
    fun `l'orario degli auguri aggrava un'immagine gia' sospetta`() {
        val diPomeriggio = buonanotteScura.copy(receivedHour = 14)
        val diSera = buonanotteScura.copy(receivedHour = 22)
        assertTrue(ImportClassifier.judge(diSera, ImportStrictness.NORMALE).score >
            ImportClassifier.judge(diPomeriggio, ImportStrictness.NORMALE).score)
    }

    // ------------------------------------------------------------------ metadati

    @Test
    fun `i metadati della fotocamera salvano un'immagine dubbia`() {
        val dubbia = buongiornoConFiori.copy(hasExifCamera = true)
        assertTrue(ImportClassifier.judge(dubbia, ImportStrictness.NORMALE).keep)
    }

    @Test
    fun `un programma di grafica nei metadati fa scartare`() {
        val ritoccata = fotoRicevuta.copy(
            editorSoftware = "PicsArt 23.1", flatFraction = 0.50f, distinctColors = 300
        )
        val j = ImportClassifier.judge(ritoccata, ImportStrictness.NORMALE)
        assertTrue(j.score > ImportClassifier.judge(fotoRicevuta, ImportStrictness.NORMALE).score)
    }

    @Test
    fun `il punteggio resta nell'intervallo 0-100`() {
        val estrema = ImageFacts(
            width = 100, height = 100, sizeBytes = 900L, receivedHour = 6,
            fromSentFolder = false, distinctColors = 4, flatFraction = 0.99f,
            extremeFraction = 0.9f, meanSaturation = 0.9f, uniformBorder = true,
            editorSoftware = "Canva"
        )
        val j = ImportClassifier.judge(estrema, ImportStrictness.NORMALE)
        assertTrue(j.score in 0..100)
        assertFalse(j.keep)
    }

    @Test
    fun `un'immagine senza dimensioni non manda in errore il calcolo`() {
        val rotta = fotoRicevuta.copy(width = 0, height = 0)
        val j = ImportClassifier.judge(rotta, ImportStrictness.NORMALE)
        assertTrue(j.score in 0..100)
    }

    // -------------------------------------------------------- impronta percettiva

    @Test
    fun `due immagini identiche hanno la stessa impronta`() {
        val g = IntArray(72) { (it * 7) % 256 }
        assertEquals(PerceptualHash.dHash(g), PerceptualHash.dHash(g.copyOf()))
        assertEquals(0, PerceptualHash.distance(PerceptualHash.dHash(g), PerceptualHash.dHash(g)))
    }

    @Test
    fun `una ricompressione leggera resta riconoscibile`() {
        val originale = IntArray(72) { (it * 13) % 256 }
        // rumore da ricompressione: pochi livelli di differenza, stesso andamento
        val ricompressa = IntArray(72) { (originale[it] + if (it % 5 == 0) 3 else -2).coerceIn(0, 255) }
        assertTrue(
            PerceptualHash.similar(PerceptualHash.dHash(originale), PerceptualHash.dHash(ricompressa))
        )
    }

    @Test
    fun `due immagini diverse non vengono scambiate per doppioni`() {
        val a = IntArray(72) { (it * 11) % 256 }
        val b = IntArray(72) { (255 - (it * 11) % 256) }
        assertFalse(PerceptualHash.similar(PerceptualHash.dHash(a), PerceptualHash.dHash(b)))
    }

    @Test
    fun `l'impronta vuota non viene mai considerata simile`() {
        assertFalse(PerceptualHash.similar(0L, 0L))
        assertFalse(PerceptualHash.similar(0L, 12345L))
    }

    // ------------------------------------------- confronto fra miniature

    @Test
    fun `la stessa immagine ricompressa ha miniature quasi uguali`() {
        val a = IntArray(72) { (it * 3) % 256 }
        val b = IntArray(72) { (a[it] + if (it % 3 == 0) 5 else -4).coerceIn(0, 255) }
        assertTrue(PerceptualHash.sameImage(a, b))
    }

    @Test
    fun `due immagini diverse hanno miniature lontane`() {
        val a = IntArray(72) { 250 }
        val b = IntArray(72) { if (it % 2 == 0) 250 else 30 }
        assertFalse(PerceptualHash.sameImage(a, b))
    }

    @Test
    fun `su un'immagine quasi piatta il confronto fra miniature regge`() {
        // caso vero: un meme su fondo bianco, ricompresso e rimpicciolito.
        // I bit dell'impronta ballano perche' i pixel vicini sono quasi uguali,
        // la miniatura invece resta la stessa.
        val bianco = IntArray(72) { if (it in 30..40) 20 else 252 }
        val ricompresso = IntArray(72) { (bianco[it] + if (it % 2 == 0) 2 else -3).coerceIn(0, 255) }
        assertTrue(PerceptualHash.sameImage(bianco, ricompresso))
    }

    @Test
    fun `la miniatura sopravvive al salvataggio nell'indice`() {
        val g = IntArray(72) { (it * 3) % 256 }
        val round = PerceptualHash.decode(PerceptualHash.encode(g))
        assertEquals(g.toList(), round.toList())
    }

    @Test
    fun `una miniatura mancante o rotta non fa mai dichiarare un doppione`() {
        val g = IntArray(72) { 100 }
        assertFalse(PerceptualHash.sameImage(g, PerceptualHash.decode(null)))
        assertFalse(PerceptualHash.sameImage(g, PerceptualHash.decode("xyz")))
        assertFalse(PerceptualHash.sameImage(g, IntArray(0)))
        assertEquals(255, PerceptualHash.meanAbsDiff(g, IntArray(10)))
    }

    // ------------------------------------------- fascia di scritte

    /** Costruisce una miniatura: sfondo calmo e, nelle righe indicate, testo fitto. */
    private fun conTesto(w: Int, h: Int, righeTesto: IntRange?): IntArray {
        val g = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                g[y * w + x] = if (righeTesto != null && y in righeTesto && (x / 2) % 2 == 0) 250 else 60
            }
        }
        return g
    }

    @Test
    fun `una fascia di scritte viene riconosciuta`() {
        assertTrue(ImageSignals.hasTextBand(conTesto(64, 64, 28..36), 64, 64))
    }

    @Test
    fun `un'immagine calma senza scritte non la fa scattare`() {
        assertFalse(ImageSignals.hasTextBand(conTesto(64, 64, null), 64, 64))
    }

    @Test
    fun `una foto piena di dettaglio ovunque non viene scambiata per testo`() {
        // qui le righe fitte sono tutte: e' trama, non una scritta
        assertFalse(ImageSignals.hasTextBand(conTesto(64, 64, 0..63), 64, 64))
    }

    @Test
    fun `una miniatura troppo piccola o incompleta non manda in errore`() {
        assertFalse(ImageSignals.hasTextBand(IntArray(10), 4, 4))
        assertFalse(ImageSignals.hasTextBand(IntArray(10), 64, 64))
    }

    @Test
    fun `la fascia di scritte da sola non basta a scartare una foto`() {
        val fotoConCartello = fotoRicevuta.copy(textBand = true)
        assertTrue(ImportClassifier.judge(fotoConCartello, ImportStrictness.NORMALE).keep)
    }

    @Test
    fun `la fascia di scritte aggrava una cartolina`() {
        val senza = buongiornoConFiori.copy(textBand = false)
        val con = buongiornoConFiori.copy(textBand = true)
        assertTrue(
            ImportClassifier.judge(con, ImportStrictness.NORMALE).score >
                ImportClassifier.judge(senza, ImportStrictness.NORMALE).score
        )
    }
}
