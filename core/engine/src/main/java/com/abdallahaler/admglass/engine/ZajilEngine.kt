package com.abdallahaler.admglass.engine

import android.content.Context
import io.github.motalim_ai.zajil.engine.Downloads
import io.github.motalim_ai.zajil.engine.EngineException as ZajilException
import io.github.motalim_ai.zajil.engine.Listener
import io.github.motalim_ai.zajil.engine.Problem
import io.github.motalim_ai.zajil.engine.Tls
import io.github.motalim_ai.zajil.engine.Tuning

/**
 * [DownloadEngine] backed by Zajil's Rust engine (crates/zajil-android, GPL-3.0,
 * Copyright motalim-ai and contributors) through UniFFI + JNA.
 *
 * The native library must be loaded and the platform TLS verifier initialised once per
 * process before any HTTPS request; [create] does both.
 */
class ZajilEngine private constructor() : DownloadEngine {
    @Volatile private var sink: (EngineEvent) -> Unit = {}
    private val downloads: Downloads

    init {
        downloads = Downloads(object : Listener {
            override fun started(id: Long, file: String, stateFile: String, total: ULong?, from: ULong) =
                emit(EngineEvent.Started(id, file, stateFile, total?.toLong(), from.toLong()))
            override fun progress(id: Long, done: ULong, total: ULong?) =
                emit(EngineEvent.Progress(id, done.toLong(), total?.toLong()))
            override fun finished(id: Long, file: String, bytes: ULong) =
                emit(EngineEvent.Finished(id, file, bytes.toLong()))
            override fun paused(id: Long, stateFile: String?) = emit(EngineEvent.Paused(id, stateFile))
            override fun failed(id: Long, problem: Problem, detail: String, stateFile: String?) =
                emit(EngineEvent.Failed(id, problem.toFailure(), detail, stateFile))
        })
    }

    private fun emit(event: EngineEvent) {
        // Never let an app exception unwind into the engine's threads.
        runCatching { sink(event) }
    }

    override fun setListener(listener: (EngineEvent) -> Unit) { sink = listener }

    override fun start(run: Long, url: String, dir: String, tune: Tune) =
        downloads.startTuned(run, url, dir, tune.toTuning())

    override fun resume(run: Long, stateFile: String, tune: Tune) =
        downloads.resumeTuned(run, stateFile, tune.toTuning())

    override fun pause(run: Long) = downloads.pause(run)
    override fun isRunning(run: Long): Boolean = downloads.isRunning(run)

    override fun setSpeedLimit(bytesPerSecond: Long?) =
        downloads.setSpeedLimit(bytesPerSecond?.takeIf { it > 0 }?.toULong())

    override fun probe(url: String, tune: Tune): LinkInfo = try {
        val info = downloads.probeTuned(url, tune.toTuning())
        LinkInfo(info.name, info.size?.toLong(), info.resumable, info.contentType, info.isPage)
    } catch (e: ZajilException.Probe) {
        throw EngineException(e.problem.toFailure(), e.detail)
    } catch (e: ZajilException.Setup) {
        throw EngineException(Failure.OTHER, e.detail)
    }

    override fun refreshLink(stateFile: String, url: String) = try {
        downloads.refreshLink(stateFile, url)
    } catch (e: ZajilException.Setup) {
        throw EngineException(Failure.OTHER, e.detail)
    } catch (e: ZajilException.Probe) {
        throw EngineException(e.problem.toFailure(), e.detail)
    }

    companion object {
        @Volatile private var instance: ZajilEngine? = null

        /** Loads libzajil_android.so, initialises TLS with the app context, creates the engine once. */
        fun isolated(): ZajilEngine { checkNotNull(instance); return ZajilEngine() }

        fun create(context: Context): ZajilEngine = synchronized(this) {
            instance ?: run {
                System.loadLibrary("zajil_android")
                Tls.init(context.applicationContext)
                ZajilEngine().also { instance = it }
            }
        }

        private fun Tune.toTuning() = Tuning(
            name = name,
            userAgent = userAgent,
            connections = connections?.coerceIn(1, 32)?.toUInt(),
            requestSize = null,
            cookies = null,
            cookieUrl = null,
            referrer = referrer,
        )

        private fun Problem.toFailure() = when (this) {
            Problem.NETWORK -> Failure.NETWORK
            Problem.SERVER -> Failure.SERVER
            Problem.NOT_ENOUGH_SPACE -> Failure.NO_SPACE
            Problem.CERTIFICATE -> Failure.CERTIFICATE
            Problem.BAD_LINK -> Failure.BAD_LINK
            Problem.REFUSED -> Failure.REFUSED
            Problem.OTHER -> Failure.OTHER
        }
    }
}
