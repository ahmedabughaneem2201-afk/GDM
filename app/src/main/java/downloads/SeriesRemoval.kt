package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.db.State

internal data class RemovalPlan(val label: String, val entries: List<Task>)

internal fun canRemove(snapshot: Task, current: Task?, file: Boolean, others: List<Task>): Boolean {
    if (current == null || current.id != snapshot.id || current.url != snapshot.url ||
        current.uri != snapshot.uri || current.groupKey != snapshot.groupKey ||
        current.seasonNumber != snapshot.seasonNumber || current.attempt != snapshot.attempt) return false
    if (current.state in setOf(State.MERGING, State.VERIFYING, State.ANALYZING)) return false
    return !file || current.uri.isNullOrBlank() || others.none { it.id != current.id && it.uri == current.uri }
}
