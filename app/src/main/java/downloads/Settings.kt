package com.abdallahaler.admglass.downloads

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.downloadSettings by preferencesDataStore("downloads")

data class DownloadPrefs(
    val parallel: Int = 3,
    val connections: Int = 8,
    /** KiB/s, 0 = unlimited. */
    val limitKib: Int = 0,
    /** Saved prior speed limit before Gaming Mode activated (-1 = none saved). */
    val previousLimitKib: Int = -1,
    val wifiOnly: Boolean = false,
    val smart: Boolean = true,
    /** SAF tree URI; null publishes to MediaStore Download/ADM Glass. */
    val tree: String? = null,
    val hash: Boolean = true,
    val enableNewPipe: Boolean = true,
    val enableYtDlp: Boolean = true,
    /** Disabled by default for privacy: only enabled when user sets their own Cobalt instance. */
    val enableCobalt: Boolean = false,
    val cobaltUrl: String = "",
    /** "AUTO", "NEWPIPE", "YTDLP", or "COBALT". */
    val preferredEngine: String = "AUTO",
    /** false = Decimal MB (Android Files match), true = Binary MiB. */
    val thumbnails: Boolean = true,
    val binaryUnits: Boolean = false,
    /** "SMART", "ULTRA", "STABLE", "DATA_SAVER", or "MANUAL". */
    val transferMode: String = "SMART",
    /** "AUTO" (Zajil default), "ZAJIL", or "OKHTTP". */
    val directTransport: String = "AUTO",
)

object PrefKeys {
    val parallel = intPreferencesKey("parallel")
    val connections = intPreferencesKey("connections")
    val limit = intPreferencesKey("limit_kib")
    val previousLimit = intPreferencesKey("previous_limit_kib")
    val wifiOnly = booleanPreferencesKey("wifi_only")
    val smart = booleanPreferencesKey("smart")
    val tree = stringPreferencesKey("tree")
    val hash = booleanPreferencesKey("hash")
    val enableNewPipe = booleanPreferencesKey("engine_newpipe")
    val enableYtDlp = booleanPreferencesKey("engine_ytdlp")
    val enableCobalt = booleanPreferencesKey("engine_cobalt")
    val cobaltUrl = stringPreferencesKey("engine_cobalt_url")
    val preferredEngine = stringPreferencesKey("engine_preferred")
    val thumbnails = booleanPreferencesKey("load_thumbnails")
    val binaryUnits = booleanPreferencesKey("binary_units")
    val transferMode = stringPreferencesKey("transfer_mode")
    val directTransport = stringPreferencesKey("direct_transport")
}

fun Context.downloadPrefs(): Flow<DownloadPrefs> = downloadSettings.data.map { p ->
    val legacySmart = p[PrefKeys.smart] ?: true
    val mode = p[PrefKeys.transferMode]?.takeIf { it in setOf("SMART", "ULTRA", "STABLE", "DATA_SAVER", "MANUAL") }
        ?: if (legacySmart) "SMART" else "MANUAL"
    val transport = p[PrefKeys.directTransport]?.takeIf { it in setOf("AUTO", "ZAJIL", "OKHTTP") } ?: "AUTO"
    DownloadPrefs(
        parallel = (p[PrefKeys.parallel] ?: 3).coerceIn(1, 6),
        connections = (p[PrefKeys.connections] ?: 8).coerceIn(1, 16),
        limitKib = (p[PrefKeys.limit] ?: 0).coerceAtLeast(0),
        previousLimitKib = p[PrefKeys.previousLimit] ?: -1,
        wifiOnly = p[PrefKeys.wifiOnly] ?: false,
        smart = mode == "SMART",
        tree = p[PrefKeys.tree],
        hash = p[PrefKeys.hash] ?: true,
        enableNewPipe = p[PrefKeys.enableNewPipe] ?: true,
        enableYtDlp = p[PrefKeys.enableYtDlp] ?: true,
        enableCobalt = p[PrefKeys.enableCobalt] ?: false,
        cobaltUrl = p[PrefKeys.cobaltUrl] ?: "",
        preferredEngine = p[PrefKeys.preferredEngine] ?: "AUTO",
        thumbnails = p[PrefKeys.thumbnails] ?: true,
        binaryUnits = p[PrefKeys.binaryUnits] ?: false,
        transferMode = mode,
        directTransport = transport,
    )
}
