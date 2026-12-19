package it.photogallery.data

import android.content.Context
import android.content.SharedPreferences
import it.photogallery.data.whatsapp.ImportStrictness
import it.photogallery.model.GroupMode

class Prefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("gallery-prefs", Context.MODE_PRIVATE)

    companion object {
        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs =
            instance ?: synchronized(this) { instance ?: Prefs(context).also { instance = it } }
    }

    var useExif: Boolean
        get() = sp.getBoolean("use_exif", true)
        set(v) = sp.edit().putBoolean("use_exif", v).apply()

    var useVideoMetadata: Boolean
        get() = sp.getBoolean("use_video_meta", false)
        set(v) = sp.edit().putBoolean("use_video_meta", v).apply()

    var showHidden: Boolean
        get() = sp.getBoolean("show_hidden", true)
        set(v) = sp.edit().putBoolean("show_hidden", v).apply()

    var columns: Int
        get() = sp.getInt("columns", 3)
        set(v) = sp.edit().putInt("columns", v.coerceIn(2, 8)).apply()

    var groupMode: GroupMode
        get() = runCatching { GroupMode.valueOf(sp.getString("group_mode", GroupMode.MONTH.name)!!) }
            .getOrDefault(GroupMode.MONTH)
        set(v) = sp.edit().putString("group_mode", v.name).apply()

    /** Dimensione minima in KB: scarta miniature e sticker se impostata. */
    var minSizeKb: Int
        get() = sp.getInt("min_size_kb", 0)
        set(v) = sp.edit().putInt("min_size_kb", v).apply()

    var lastScan: Long
        get() = sp.getLong("last_scan", 0L)
        set(v) = sp.edit().putLong("last_scan", v).apply()

    /** Se attivo, l'eliminazione sposta nel cestino invece di cancellare subito. */
    var useTrash: Boolean
        get() = sp.getBoolean("use_trash", true)
        set(v) = sp.edit().putBoolean("use_trash", v).apply()

    /** Giorni dopo i quali il cestino si svuota da solo. 0 = mai. */
    var trashRetentionDays: Int
        get() = sp.getInt("trash_days", 30)
        set(v) = sp.edit().putInt("trash_days", v.coerceIn(0, 365)).apply()

    var confirmDelete: Boolean
        get() = sp.getBoolean("confirm_delete", true)
        set(v) = sp.edit().putBoolean("confirm_delete", v).apply()

    /** Schema delle sottocartelle create dal riordino automatico. */
    var organizePattern: String
        get() = sp.getString("organize_pattern", "yyyy/MM - MMMM")!!
        set(v) = sp.edit().putString("organize_pattern", v).apply()

    var scanOnStart: Boolean
        get() = sp.getBoolean("scan_on_start", true)
        set(v) = sp.edit().putBoolean("scan_on_start", v).apply()

    // ------------------------------------------- importazione da WhatsApp

    /** Quanto severo e' il filtro su meme e cartoline di auguri. */
    var importStrictness: ImportStrictness
        get() = runCatching {
            ImportStrictness.valueOf(sp.getString("wa_strictness", ImportStrictness.NORMALE.name)!!)
        }.getOrDefault(ImportStrictness.NORMALE)
        set(v) = sp.edit().putString("wa_strictness", v.name).apply()

    var importIncludeVideo: Boolean
        get() = sp.getBoolean("wa_video", false)
        set(v) = sp.edit().putBoolean("wa_video", v).apply()

    /** Se attivo, le foto importate finiscono in sottocartelle per anno e mese. */
    var importOrganize: Boolean
        get() = sp.getBoolean("wa_organize", true)
        set(v) = sp.edit().putBoolean("wa_organize", v).apply()

    /** Destinazione scelta, serializzata: "dir:percorso" oppure "saf:tree|docId|etichetta". */
    var importDest: String?
        get() = sp.getString("wa_dest", null)
        set(v) = sp.edit().putString("wa_dest", v).apply()
}
