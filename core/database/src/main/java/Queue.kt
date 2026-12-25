package com.abdallahaler.admglass.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class State {
    QUEUED, ANALYZING, DOWNLOADING, PAUSED, WAITING_NETWORK, MERGING, VERIFYING, COMPLETED, FAILED, CANCELLED;

    fun allows(next: State): Boolean = when (this) {
        COMPLETED, CANCELLED -> false
        PAUSED, FAILED -> next == QUEUED || next == CANCELLED
        else -> next in setOf(PAUSED, FAILED, CANCELLED) || when (this) {
            QUEUED -> next in setOf(ANALYZING, WAITING_NETWORK, DOWNLOADING)
            ANALYZING -> next in setOf(DOWNLOADING, WAITING_NETWORK)
            DOWNLOADING -> next in setOf(WAITING_NETWORK, VERIFYING, MERGING)
            WAITING_NETWORK -> next == QUEUED
            MERGING -> next == VERIFYING
            VERIFYING -> next == COMPLETED
        }
    }
}

@Entity(indices = [Index("url")])
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String, val name: String, val state: State = State.QUEUED,
    val bytes: Long = 0, val total: Long? = null, val tag: String? = null,
    val modified: String? = null, val uri: String? = null, val sha256: String? = null,
    val revision: Long = 0,
    /** Engine attempt counter. Engine events of other attempts are ignored. */
    @ColumnInfo(defaultValue = "0") val attempt: Long = 0,
    /** Private engine file and its resume state (Zajil's own format, never edited here). */
    val file: String? = null,
    val stateFile: String? = null,
    /** Last stop reason: NETWORK, SERVER, ... or interrupted / publish:..., null when none. */
    val problem: String? = null,
    @ColumnInfo(defaultValue = "0") val retries: Int = 0,
    @ColumnInfo(defaultValue = "0") val created: Long = 0,
    val thumbnail: String? = null,
    val platform: String? = null,
    val formatLabel: String? = null,
    /** Non-null when routed to YtDlpEngine (e.g. "bestvideo[height<=1080]+bestaudio/best" or "audio:m4a"). */
    val formatSelector: String? = null,
    val durationSec: Long? = null,
    @ColumnInfo(defaultValue = "0") val subtitles: Boolean = false,
    // Room v6 provenance, engine separation, timing & integrity fields (auto-migrated safely from C12 v5)
    val sourcePageUrl: String? = null,
    val extractorId: String? = null,
    val transferEngineId: String? = null,
    val mimeType: String? = null,
    /** null = Unknown, 1 = Confirmed resumable, 0 = Server does not support Range resume. */
    val resumeSupported: Int? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val activeDurationMs: Long = 0L,
    val subtitleStatus: String? = null,
    // Room v7 Smart Batch Import, Series/Season Grouping, Storage Organization & Verified Tracks (auto-migrated safely from v6)
    val originalName: String? = null,
    val relativeSubPath: String? = null,
    val groupKey: String? = null,
    val groupTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val mediaCategory: String? = null,
    val tracksJson: String? = null,
    @ColumnInfo(defaultValue = "0") val tracksVerified: Int = 0,
    // Room v8 Real Filename Provenance (auto-migrated non-destructively from v7)
    val organizedName: String? = null,
    val displayName: String? = null,
    val filenameOrigin: String? = null,
)

@Entity(primaryKeys = ["task", "start"], foreignKeys = [
    ForeignKey(entity = Task::class, parentColumns = ["id"], childColumns = ["task"], onDelete = ForeignKey.CASCADE)
])
data class Segment(val task: Long, val start: Long, val endExclusive: Long, val saved: Long)

@Entity
data class Attempt(@PrimaryKey(autoGenerate = true) val id: Long = 0, val task: Long, val time: Long, val reason: String)

@Entity
data class Bookmark(@PrimaryKey val url: String, val title: String)

@Dao
abstract class QueueDao {
    @Query("SELECT * FROM Task ORDER BY id DESC") abstract fun observe(): Flow<List<Task>>
    @Query("SELECT * FROM Task ORDER BY id DESC") abstract suspend fun allTasksSnapshot(): List<Task>
    @Query("SELECT * FROM Task WHERE groupKey=:groupKey ORDER BY seasonNumber ASC, episodeNumber ASC, id ASC")
    abstract suspend fun tasksByGroup(groupKey: String): List<Task>
    @Query("SELECT * FROM Task WHERE id=:id") abstract fun observeById(id: Long): Flow<Task?>
    @Query("SELECT * FROM Attempt WHERE task=:task ORDER BY id DESC LIMIT 100") abstract fun observeAttempts(task: Long): Flow<List<Attempt>>
    @Query("SELECT * FROM Segment WHERE task=:task ORDER BY start") abstract fun observeSegments(task: Long): Flow<List<Segment>>
    @Insert(onConflict = OnConflictStrategy.ABORT) abstract suspend fun enqueue(task: Task): Long
    @Query("SELECT * FROM Task WHERE id=:id") abstract suspend fun get(id: Long): Task?
    @Query("SELECT * FROM Task WHERE url=:url ORDER BY id DESC") abstract suspend fun findByUrl(url: String): List<Task>
    @Query("SELECT name FROM Task") abstract suspend fun allNames(): List<String>
    @Query("SELECT * FROM Task WHERE state IN (:states) ORDER BY id")
    abstract suspend fun inStates(states: List<State>): List<Task>
    @Query("UPDATE Task SET state=:next, revision=revision+1 WHERE id=:id AND state=:old AND revision=:revision")
    protected abstract suspend fun change(id: Long, old: State, revision: Long, next: State): Int

    suspend fun move(snapshot: Task, next: State): Boolean {
        require(snapshot.state.allows(next))
        return change(snapshot.id, snapshot.state, snapshot.revision, next) == 1
    }

    /** User intent or queue decision: QUEUED to DOWNLOADING with a fresh attempt. */
    @Query("UPDATE Task SET state='DOWNLOADING', attempt=:attempt, problem=NULL, revision=revision+1 " +
        "WHERE id=:id AND state='QUEUED' AND revision=:revision")
    abstract suspend fun begin(id: Long, revision: Long, attempt: Long): Int

    @Query("UPDATE Task SET file=:file, stateFile=:stateFile, total=COALESCE(:total,total), bytes=:from " +
        "WHERE id=:id AND attempt=:attempt AND state='DOWNLOADING'")
    abstract suspend fun started(id: Long, attempt: Long, file: String, stateFile: String, total: Long?, from: Long): Int

    @Query("UPDATE Task SET bytes=:done, total=COALESCE(:total,total) WHERE id=:id AND attempt=:attempt AND state='DOWNLOADING'")
    abstract suspend fun progress(id: Long, attempt: Long, done: Long, total: Long?): Int

    /** Keeps the engine's resume file even if the user already moved the task. */
    @Query("UPDATE Task SET stateFile=:stateFile WHERE id=:id AND attempt=:attempt")
    abstract suspend fun keepState(id: Long, attempt: Long, stateFile: String): Int

    /** Engine-originated transition, valid only for the current attempt and state. */
    @Query("UPDATE Task SET state=:next, problem=:problem, revision=revision+1 WHERE id=:id AND attempt=:attempt AND state=:old")
    abstract suspend fun end(id: Long, attempt: Long, old: State, next: State, problem: String?): Int

    @Query("UPDATE Task SET state=:next, problem=:problem, revision=revision+1 WHERE id=:id AND state=:old AND revision=:revision")
    abstract suspend fun moveWith(id: Long, old: State, revision: Long, next: State, problem: String?): Int

    @Query("UPDATE Task SET state='COMPLETED', uri=:uri, sha256=:sha256, bytes=:bytes, total=:bytes, file=NULL, stateFile=NULL, " +
        "problem=NULL, revision=revision+1 WHERE id=:id AND state='VERIFYING'")
    abstract suspend fun complete(id: Long, uri: String, sha256: String?, bytes: Long): Int

    @Query("UPDATE Task SET retries=:retries WHERE id=:id") abstract suspend fun retries(id: Long, retries: Int)
    @Query("UPDATE Task SET url=:url, revision=revision+1, retries=0, problem=NULL, tag=:tag, modified=:modified, " +
        "total=:total, resumeSupported=:supported, mimeType=:mime, " +
        "file=CASE WHEN :restart THEN NULL ELSE file END, stateFile=CASE WHEN :restart THEN NULL ELSE stateFile END, " +
        "bytes=CASE WHEN :restart THEN 0 ELSE bytes END, attempt=attempt+1 " +
        "WHERE id=:id AND revision=:revision AND state IN ('PAUSED','FAILED')")
    abstract suspend fun relink(id: Long, revision: Long, url: String, tag: String?, modified: String?,
        total: Long?, supported: Int?, mime: String?, restart: Boolean): Int
    @Query("DELETE FROM Segment WHERE task=:id") abstract suspend fun clearSegmentsForRestart(id: Long)
    @Query("UPDATE Task SET name=:name, total=COALESCE(total,:total) WHERE id=:id") abstract suspend fun describe(id: Long, name: String, total: Long?)
    @Query("UPDATE Task SET name=:name, displayName=:name, filenameOrigin='USER_MANUAL', updatedAt=:updatedAt WHERE id=:id")
    abstract suspend fun rename(id: Long, name: String, updatedAt: Long)

    /** Safe metadata repair preserving id, url, state, bytes, total, file, stateFile, resume info, and attempts. */
    @Query(
        "UPDATE Task SET name=:name, originalName=:originalName, organizedName=:organizedName, displayName=:displayName, " +
            "filenameOrigin=:filenameOrigin, relativeSubPath=:relativeSubPath, groupKey=:groupKey, groupTitle=:groupTitle, " +
            "seasonNumber=:seasonNumber, episodeNumber=:episodeNumber, mediaCategory=:mediaCategory, " +
            "formatLabel=COALESCE(:formatLabel,formatLabel), mimeType=COALESCE(:mimeType,mimeType), updatedAt=:updatedAt " +
            "WHERE id=:id"
    )
    abstract suspend fun repairMetadata(
        id: Long,
        name: String,
        originalName: String?,
        organizedName: String?,
        displayName: String?,
        filenameOrigin: String?,
        relativeSubPath: String?,
        groupKey: String?,
        groupTitle: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        mediaCategory: String?,
        formatLabel: String?,
        mimeType: String?,
        updatedAt: Long,
    ): Int

    /** Updates partial file path ONLY when the task is not actively writing. */
    @Query("UPDATE Task SET file=:newFile, updatedAt=:updatedAt WHERE id=:id AND state NOT IN ('DOWNLOADING','VERIFYING','MERGING')")
    abstract suspend fun updatePartialFilePath(id: Long, newFile: String, updatedAt: Long): Int

    @Query("UPDATE Task SET sha256=:sha256, updatedAt=:updatedAt WHERE id=:id") abstract suspend fun updateSha256(id: Long, sha256: String, updatedAt: Long)
    @Query("UPDATE Task SET startedAt=COALESCE(startedAt,:startedAt), transferEngineId=COALESCE(:transferEngineId,transferEngineId), updatedAt=:startedAt WHERE id=:id")
    abstract suspend fun markStartedMeta(id: Long, startedAt: Long, transferEngineId: String?)
    @Query("UPDATE Task SET completedAt=:completedAt, updatedAt=:completedAt, mimeType=COALESCE(:mimeType,mimeType), activeDurationMs=activeDurationMs+:deltaMs WHERE id=:id")
    abstract suspend fun markCompletedMeta(id: Long, completedAt: Long, mimeType: String?, deltaMs: Long)
    @Query("UPDATE Task SET subtitleStatus=:status, updatedAt=:updatedAt WHERE id=:id")
    abstract suspend fun updateSubtitleStatus(id: Long, status: String, updatedAt: Long)
    @Query("UPDATE Task SET resumeSupported=:supported, updatedAt=:updatedAt WHERE id=:id")
    abstract suspend fun updateResumeSupported(id: Long, supported: Int, updatedAt: Long)
    @Query("UPDATE Task SET tracksJson=:tracksJson, tracksVerified=:verified, updatedAt=:updatedAt WHERE id=:id")
    abstract suspend fun updateTracksMeta(id: Long, tracksJson: String?, verified: Int, updatedAt: Long)
    @Query("UPDATE Task SET tag=COALESCE(:tag,tag), modified=COALESCE(:modified,modified), total=COALESCE(:total,total), resumeSupported=COALESCE(:resumeSupported,resumeSupported), mimeType=COALESCE(:mimeType,mimeType), updatedAt=:updatedAt WHERE id=:id")
    abstract suspend fun updateHeadersMeta(id: Long, tag: String?, modified: String?, total: Long?, resumeSupported: Int?, mimeType: String?, updatedAt: Long)
    @Query("UPDATE Task SET file=NULL, stateFile=NULL, bytes=0 WHERE id=:id") abstract suspend fun forgetFiles(id: Long)
    @Query("DELETE FROM Task WHERE id=:id") abstract suspend fun delete(id: Long)

    @Insert abstract suspend fun log(attempt: Attempt)
    @Query("SELECT * FROM Attempt ORDER BY id ASC") abstract suspend fun allAttemptsSnapshot(): List<Attempt>
    @Query("SELECT * FROM Segment WHERE task=:task ORDER BY start") abstract suspend fun segments(task: Long): List<Segment>
    @Query("SELECT * FROM Segment ORDER BY task ASC, start ASC") abstract suspend fun allSegmentsSnapshot(): List<Segment>
    @Upsert abstract suspend fun save(parts: List<Segment>)

    @Query("SELECT * FROM Bookmark ORDER BY title ASC") abstract fun bookmarks(): Flow<List<Bookmark>>
    @Query("SELECT * FROM Bookmark ORDER BY title ASC") abstract suspend fun allBookmarksSnapshot(): List<Bookmark>
    @Upsert abstract suspend fun saveBookmark(bookmark: Bookmark)
    @Query("DELETE FROM Bookmark WHERE url=:url") abstract suspend fun deleteBookmark(url: String)
    @Query("DELETE FROM Attempt") abstract suspend fun clearRestoredAttempts()
    @Query("DELETE FROM Task") abstract suspend fun deleteAllTasksForRestore()
    @Query("DELETE FROM Bookmark") abstract suspend fun deleteAllBookmarksForRestore()

    @Query("SELECT * FROM PlaylistCache WHERE url=:url LIMIT 1") abstract suspend fun getPlaylistCache(url: String): PlaylistCache?
    @Upsert abstract suspend fun savePlaylistCache(cache: PlaylistCache)
    @Query("DELETE FROM PlaylistCache WHERE url=:url") abstract suspend fun deletePlaylistCache(url: String)
}

@Entity
data class PlaylistCache(
    @PrimaryKey val url: String,
    val title: String,
    val author: String?,
    val platform: String,
    val itemsJson: String,
    val cachedAt: Long,
)

@Database(
    entities = [Task::class, Segment::class, Attempt::class, Bookmark::class, PlaylistCache::class],
    version = 8,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
    ],
)
abstract class Store : RoomDatabase() {
    abstract fun queue(): QueueDao
}

