package com.phoneai.convo.scheduler

import android.content.Context
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object AgentTaskStore {
    private const val TAG = "PhoneAI-AgentTask"
    private val lock = ReentrantLock()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class TaskDocument(
        val version: Int = 1,
        val tasks: List<AgentTask> = emptyList(),
    )

    fun list(context: Context): List<AgentTask> = lock.withLock {
        readDocument(context).tasks
    }

    fun get(context: Context, id: String): AgentTask? =
        list(context).firstOrNull { it.id == id }

    fun put(context: Context, task: AgentTask): AgentTask = lock.withLock {
        val tasks = readDocument(context).tasks.toMutableList()
        val index = tasks.indexOfFirst { it.id == task.id }
        if (index >= 0) tasks[index] = task else tasks.add(task)
        writeDocument(context, TaskDocument(tasks = tasks))
        task
    }

    fun remove(context: Context, id: String): AgentTask? = lock.withLock {
        val tasks = readDocument(context).tasks.toMutableList()
        val removed = tasks.firstOrNull { it.id == id } ?: return@withLock null
        tasks.removeAll { it.id == id }
        writeDocument(context, TaskDocument(tasks = tasks))
        removed
    }

    fun removeWhere(context: Context, predicate: (AgentTask) -> Boolean): List<AgentTask> = lock.withLock {
        val tasks = readDocument(context).tasks
        val removed = tasks.filter(predicate)
        if (removed.isNotEmpty()) {
            writeDocument(context, TaskDocument(tasks = tasks.filterNot(predicate)))
        }
        removed
    }

    fun updateIf(
        context: Context,
        id: String,
        predicate: (AgentTask) -> Boolean,
        transform: (AgentTask) -> AgentTask,
    ): AgentTask? = lock.withLock {
        val tasks = readDocument(context).tasks.toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0 || !predicate(tasks[index])) return@withLock null
        val updated = transform(tasks[index])
        tasks[index] = updated
        writeDocument(context, TaskDocument(tasks = tasks))
        updated
    }

    private fun storeFile(context: Context) = File(context.filesDir, "agent_tasks.json")

    private fun readDocument(context: Context): TaskDocument {
        val file = storeFile(context)
        if (!file.exists()) return TaskDocument()
        return try {
            json.decodeFromString<TaskDocument>(file.readText())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read task store", e)
            TaskDocument()
        }
    }

    private fun writeDocument(context: Context, document: TaskDocument) {
        val target = storeFile(context)
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(json.encodeToString(document))
        runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }.recoverCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }.getOrThrow()
    }
}
