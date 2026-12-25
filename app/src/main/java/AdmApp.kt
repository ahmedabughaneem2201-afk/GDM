package com.abdallahaler.admglass

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.abdallahaler.admglass.db.Store
import com.abdallahaler.admglass.downloads.CobaltEngine
import com.abdallahaler.admglass.downloads.DownloadCoordinator
import com.abdallahaler.admglass.downloads.NetworkMonitor
import com.abdallahaler.admglass.downloads.NewPipeEngine
import com.abdallahaler.admglass.downloads.Publisher
import com.abdallahaler.admglass.downloads.YtDlpEngine
import com.abdallahaler.admglass.engine.ZajilEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Process-level composition root for Room, ZajilEngine, YtDlpEngine, and DownloadCoordinator. */
class AdmApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var store: Store
        private set
    lateinit var engine: ZajilEngine
        private set
    lateinit var ytDlp: YtDlpEngine
        private set
    lateinit var newPipe: NewPipeEngine
        private set
    lateinit var cobalt: CobaltEngine
        private set
    lateinit var coordinator: DownloadCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        store = Room.databaseBuilder(this, Store::class.java, "adm.db").build()
        engine = ZajilEngine.create(this)
        ytDlp = YtDlpEngine(this)
        newPipe = NewPipeEngine()
        cobalt = CobaltEngine()
        appScope.launch {
            runCatching { newPipe.ensureInitialized() }
            ytDlp.ensureInitialized()
        }
        coordinator = DownloadCoordinator(
            context = this,
            dao = store.queue(),
            engine = engine,
            ytDlp = ytDlp,
            newPipe = newPipe,
            cobalt = cobalt,
            network = NetworkMonitor(this),
            publisher = Publisher(this),
        )
    }

    companion object {
        fun from(context: Context): AdmApp = context.applicationContext as AdmApp
    }
}
