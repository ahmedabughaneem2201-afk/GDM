package com.abdallahaler.admglass.engine

/**
 * ADM Glass' only view of a transfer engine. Room and the UI never see engine types.
 *
 * Every transfer attempt has its own [run] id (see [RunId]); events of an older attempt
 * carry an older id, so callers can drop them without races.
 */
interface DownloadEngine {
    fun setListener(listener: (EngineEvent) -> Unit)
    /** Starts [url] into the private folder [dir]. No effect if [run] is already running. */
    fun start(run: Long, url: String, dir: String, tune: Tune = Tune())
    /** Resumes from the engine's own state file. Only bytes committed there are reused. */
    fun resume(run: Long, stateFile: String, tune: Tune = Tune())
    /** Asks [run] to stop; [EngineEvent.Paused] follows once nothing of it runs. */
    fun pause(run: Long)
    fun isRunning(run: Long): Boolean
    /** Shared limit for all transfers; null or 0 means unlimited. */
    fun setSpeedLimit(bytesPerSecond: Long?)
    /** Headers only, at most 20 s. Blocking: call off the main thread. */
    fun probe(url: String, tune: Tune = Tune()): LinkInfo
    /** Gives a stopped transfer a new link to the same resource. Blocking. */
    fun refreshLink(stateFile: String, url: String)
}

data class Tune(
    val name: String? = null,
    val connections: Int? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val directLimitBps: Long? = null,
)

data class LinkInfo(
    val name: String,
    val size: Long?,
    val resumable: Boolean,
    val contentType: String?,
    val isPage: Boolean,
)

enum class Failure { NETWORK, SERVER, NO_SPACE, CERTIFICATE, BAD_LINK, REFUSED, OTHER }

class EngineException(val failure: Failure, message: String) : Exception(message)

sealed interface EngineEvent {
    val run: Long
    data class Started(override val run: Long, val file: String, val stateFile: String, val total: Long?, val from: Long) : EngineEvent
    data class Progress(override val run: Long, val done: Long, val total: Long?) : EngineEvent
    data class Finished(override val run: Long, val file: String, val bytes: Long) : EngineEvent
    data class Paused(override val run: Long, val stateFile: String?) : EngineEvent
    data class Failed(override val run: Long, val failure: Failure, val detail: String, val stateFile: String?) : EngineEvent
}

/** Packs a task id and its attempt counter into one engine id. */
object RunId {
    private const val BITS = 24
    private const val MASK = (1L shl BITS) - 1
    fun of(task: Long, attempt: Long): Long {
        require(task in 1..(Long.MAX_VALUE ushr BITS)) { "task id out of range" }
        return (task shl BITS) or (attempt and MASK)
    }
    fun task(run: Long): Long = run ushr BITS
    fun attempt(run: Long): Long = run and MASK
}
