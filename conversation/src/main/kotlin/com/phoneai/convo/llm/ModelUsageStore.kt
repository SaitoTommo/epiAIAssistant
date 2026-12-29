package com.phoneai.convo.llm

import android.content.Context
import android.util.Log
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Local daily aggregates only; no keys, prompts or response text are persisted. */
internal object ModelUsageStore {
    private const val PREFS = "phoneai_model_usage"

    @Synchronized
    fun record(context: Context, response: JsonObject, embedding: Boolean = false) {
        // Accounting must not interrupt a valid model response.
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "${LocalDate.now()}:${if (embedding) "embedding" else "llm"}"
            val totals = read(prefs.getString(key, null)).add(ModelUsage.parse(response, embedding))
            prefs.edit().putString(key, totals.toJson().toString()).apply()
        }.onFailure { Log.w("PhoneAI-Usage", "Could not record model usage", it) }
    }

    @Synchronized
    fun summary(context: Context, period: UsagePeriod = UsagePeriod.TODAY, embedding: Boolean = false, day: LocalDate = LocalDate.now()): UsageTotals {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var date = period.start(day)
        var totals = UsageTotals()
        while (!date.isAfter(day)) {
            totals += read(prefs.getString("$date:${if (embedding) "embedding" else "llm"}", null))
            date = date.plusDays(1)
        }
        return totals
    }

    /** Wipes every locally stored daily aggregate; this cannot be undone. */
    @Synchronized
    fun resetAll(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun read(value: String?): UsageTotals = value?.let {
        UsageTotals.fromJson(Json.parseToJsonElement(it) as JsonObject)
    } ?: UsageTotals()
}
