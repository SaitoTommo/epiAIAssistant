package com.phoneai.convo.accumulation

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Structured audit trail of distillation runs (newest first, capped) — the
 *  backing store for the settings status/history card and per-action undo.
 *  Mechanics mirror scheduler/AgentTaskStore: lock + atomic temp-file rename. */
object AccumulationRunStore {
    private const val TAG = "PhoneAI-Distill"
    private const val MAX_RUNS = 30
    private val lock = ReentrantLock()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class RunDocument(
        val version: Int = 1,
        val runs: List<DistillRun> = emptyList(),
    )

    /** Newest first. */
    fun list(context: Context): List<DistillRun> = lock.withLock { read(context).runs }

    fun get(context: Context, id: String): DistillRun? = list(context).firstOrNull { it.id == id }

    fun latest(context: Context): DistillRun? = list(context).firstOrNull()

    /** Inserts a RUNNING record at the head, trimming to [MAX_RUNS]. */
    fun start(context: Context, run: DistillRun): DistillRun = lock.withLock {
        val runs = (listOf(run) + read(context).runs).take(MAX_RUNS)
        write(context, RunDocument(runs = runs))
        Log.i(TAG, "run started: ${run.date} id=${run.id.take(8)} manual=${run.manual}")
        run
    }

    /** Patches one run under the lock; null when the id is gone (e.g. trimmed). */
    fun finish(context: Context, id: String, patch: (DistillRun) -> DistillRun): DistillRun? = lock.withLock {
        val runs = read(context).runs.toMutableList()
        val index = runs.indexOfFirst { it.id == id }
        if (index < 0) return@withLock null
        val updated = patch(runs[index])
        runs[index] = updated
        write(context, RunDocument(runs = runs))
        updated
    }

    fun markActionUndone(context: Context, runId: String, actionId: String, undone: Boolean, note: String?): DistillAction? {
        var outcome: DistillAction? = null
        finish(context, runId) { run ->
            val actions = run.actions.map {
                if (it.id == actionId) {
                    outcome = it.copy(undone = undone, undoNote = note)
                    outcome
                } else it
            }
            if (outcome == null) run else run.copy(actions = actions)
        }
        return outcome
    }

    private fun read(context: Context): RunDocument {
        val file = storeFile(context)
        if (!file.exists()) return RunDocument()
        return try {
            json.decodeFromString<RunDocument>(file.readText())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read accumulation run store", e)
            RunDocument()
        }
    }

    private fun write(context: Context, document: RunDocument) {
        val target = storeFile(context)
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(json.encodeToString(document))
        runCatching {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.recoverCatching {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.getOrThrow()
    }

    private fun storeFile(context: Context) = File(context.applicationContext.filesDir, "accumulation_runs.json")
}
