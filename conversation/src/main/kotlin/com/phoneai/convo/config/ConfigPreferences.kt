package com.phoneai.convo.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.phoneai.convo.accumulation.DailyDistillScheduler
import com.phoneai.convo.assist.FloatingBallController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*

/**
 * AppSettings' storage facade. Legacy UI setters and agent writes use the same validation,
 * encryption, revision, notification and durable transaction path.
 */
internal class ConfigPreferences private constructor(private val context: Context) :
    SharedPreferences {
    private val raw = context.getSharedPreferences("phoneai_llm", Context.MODE_PRIVATE)
    private val vault = CredentialVault(context)
    private val json = Json

    init {
        // Complete migration in one preferences commit, only after vault readback.
        // A failure leaves the original preferences intact for recovery.
        synchronized(lock) {
            val migrated = raw.all.mapValues { (key, value) -> protect(key, value) }
            val editor = raw.edit()
            migrated
                .filter { raw.all[it.key] != it.value }
                .forEach { (key, value) -> put(editor, key, value) }
            check(editor.commit()) { "Configuration migration failed" }
        }
    }

    private fun protect(key: String, value: Any?): Any? {
        if (key.startsWith("__") || value !is String || value.isEmpty()) return value
        if (CredentialVault.sensitive(key)) {
            if (value.startsWith(CredentialVault.PREFIX)) return value
            val previous = raw.getString(key, "").orEmpty()
            return if (
                previous.startsWith(CredentialVault.PREFIX) && vault.resolve(previous) == value
            )
                previous
            else vault.store(value)
        }
        if (key in structuredKeys) {
            if (value.startsWith(CredentialVault.PREFIX)) return value
            val parsed =
                runCatching { json.parseToJsonElement(value) }.getOrNull()
                    ?: return vault.store(value)
            val previous =
                raw.getString(key, null)?.let { stored ->
                    runCatching {
                            json.parseToJsonElement(
                                if (stored.startsWith(CredentialVault.PREFIX)) vault.resolve(stored)
                                else stored
                            )
                        }
                        .getOrNull()
                }
            return vault.transformJson(parsed, store = true, previous = previous).toString()
        }
        return value
    }

    private fun reveal(key: String, value: Any?): Any? {
        if (value !is String) return value
        if (CredentialVault.sensitive(key)) return vault.resolve(value)
        if (key in structuredKeys && value.isNotBlank()) {
            if (value.startsWith(CredentialVault.PREFIX)) return vault.resolve(value)
            return vault.transformJson(json.parseToJsonElement(value), store = false).toString()
        }
        return value
    }

    override fun getAll(): MutableMap<String, *> =
        raw.all.mapValues { reveal(it.key, it.value) }.toMutableMap()

    override fun getString(key: String?, defValue: String?): String? =
        reveal(key.orEmpty(), raw.getString(key, defValue)) as String?

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        raw.getStringSet(key, defValues)?.toMutableSet()

    override fun getInt(key: String?, defValue: Int) = raw.getInt(key, defValue)

    override fun getLong(key: String?, defValue: Long) = raw.getLong(key, defValue)

    override fun getFloat(key: String?, defValue: Float) = raw.getFloat(key, defValue)

    override fun getBoolean(key: String?, defValue: Boolean) = raw.getBoolean(key, defValue)

    override fun contains(key: String?) = raw.contains(key)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = raw.registerOnSharedPreferenceChangeListener(listener)

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = raw.unregisterOnSharedPreferenceChangeListener(listener)

    override fun edit(): SharedPreferences.Editor = Editor()

    private inner class Editor : SharedPreferences.Editor {
        private val changes = linkedMapOf<String, Any?>()
        private var clear = false

        override fun putString(key: String?, value: String?) = apply {
            changes[requireNotNull(key)] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            changes[requireNotNull(key)] = values?.toSet()
        }

        override fun putInt(key: String?, value: Int) = apply {
            changes[requireNotNull(key)] = value
        }

        override fun putLong(key: String?, value: Long) = apply {
            changes[requireNotNull(key)] = value
        }

        override fun putFloat(key: String?, value: Float) = apply {
            changes[requireNotNull(key)] = value
        }

        override fun putBoolean(key: String?, value: Boolean) = apply {
            changes[requireNotNull(key)] = value
        }

        override fun remove(key: String?) = apply { changes[requireNotNull(key)] = null }

        override fun clear() = apply { clear = true }

        override fun apply() {
            check(commit()) { "Configuration save failed" }
        }

        override fun commit(): Boolean =
            synchronized(lock) {
                changes.forEach { (key, value) ->
                    if (value != null) ConfigFields.byKey[key]?.validate(value)
                }
                val current = raw.all
                val protected = changes.mapValues { protect(it.key, it.value) }
                val changed = protected.filter { (key, value) -> current[key] != value }
                if (changed.isEmpty() && !clear) return@synchronized true
                if (!clear && changed.keys.none(ConfigFields::isUserPreference)) {
                    // Runtime cursors, test fingerprints and operation bookkeeping
                    // must not evict user history or invalidate a configuration draft.
                    val editor = raw.edit()
                    changed.forEach { (key, value) -> put(editor, key, value) }
                    return@synchronized editor.commit()
                }
                val revision = raw.getLong("__revision", 0) + 1
                val previous = snapshot()
                val history =
                    (runCatching {
                                json
                                    .parseToJsonElement(raw.getString("__history", "[]")!!)
                                    .jsonArray
                            }
                            .getOrNull() ?: JsonArray(emptyList()))
                        .takeLast(19)
                val record = buildJsonObject {
                    put("revision", revision)
                    put("timestamp", System.currentTimeMillis())
                    put("previous", previous)
                    put("keys", JsonArray(changed.keys.map(::JsonPrimitive)))
                }
                val editor = raw.edit()
                if (clear) editor.clear()
                changed.forEach { (key, value) -> put(editor, key, value) }
                editor
                    .putLong("__revision", revision)
                    .putString("__history", JsonArray(history + record).toString())
                if (!editor.commit()) return@synchronized false
                revisionState.value = revision
                changedEffects(context, changed.keys)
                true
            }
    }

    fun snapshot(): JsonObject = buildJsonObject {
        raw.all
            .filterKeys { !it.startsWith("__") }
            .forEach { (key, value) -> put(key, element(value)) }
    }

    companion object {
        val lock = Any()
        private val instances = mutableMapOf<String, ConfigPreferences>()
        private val structuredKeys =
            setOf("llm_profiles", "embedding_profiles", "mcp_servers", "extra_mcp_config_json")
        private val revisionState = MutableStateFlow(0L)
        val revisions = revisionState.asStateFlow()
        private val main = Handler(Looper.getMainLooper())
        private var pendingEffects: Runnable? = null
        private val pendingKeys = mutableSetOf<String>()

        fun open(context: Context): ConfigPreferences =
            synchronized(lock) {
                instances.getOrPut(context.applicationContext.packageName) {
                    ConfigPreferences(context.applicationContext)
                }
            }

        fun element(value: Any?): JsonElement =
            when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                else -> JsonPrimitive(value.toString())
            }

        fun put(editor: SharedPreferences.Editor, key: String, value: Any?) {
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> ->
                    editor.putStringSet(key, value.filterIsInstance<String>().toMutableSet())
                else -> error("Unsupported preference type")
            }
        }

        private fun changedEffects(context: Context, keys: Set<String>) {
            // Coalesce old UI's field-by-field saves before restarting services.
            pendingKeys.addAll(keys)
            pendingEffects?.let(main::removeCallbacks)
            pendingEffects =
                Runnable {
                        val changed =
                            synchronized(lock) { pendingKeys.toSet().also { pendingKeys.clear() } }
                        if (
                            changed.any {
                                it.startsWith("accumulation_") ||
                                    it == "recent_summary_turn_threshold"
                            }
                        ) {
                            DailyDistillScheduler.rescheduleFromSettings(
                                context,
                                reset =
                                    changed.any {
                                        it in
                                            setOf(
                                                "accumulation_time",
                                                "accumulation_weekday",
                                                "accumulation_mode",
                                            )
                                    },
                            )
                        }
                        if (
                            changed.any {
                                it.startsWith("short_term_memory_cloud_") ||
                                    it == "short_term_memory_embedding_provider"
                            }
                        ) {
                            val settings = com.phoneai.convo.llm.AppSettings(context)
                            if (settings.shortTermMemoryEnabled) {
                                com.phoneai.convo.store.ShortTermMemoryIndexWorker.enqueueRebuild(
                                    context
                                )
                            }
                        }
                        if (changed.any { it.startsWith("floating_ball_") }) {
                            val enabled = open(context).getBoolean("floating_ball_enabled", false)
                            if (enabled) FloatingBallController.start(context)
                            else FloatingBallController.stop(context)
                        }
                    }
                    .also { main.postDelayed(it, 350) }
        }
    }
}
