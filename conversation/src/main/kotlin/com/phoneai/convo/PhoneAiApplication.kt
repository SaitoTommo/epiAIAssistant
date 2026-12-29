package com.phoneai.convo

import android.app.Application
import android.webkit.WebView
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.store.ShortTermMemoryIndexWorker
import com.phoneai.convo.store.ShortTermMemoryStore

class PhoneAiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Must run before the first WebView is constructed. Screenshot exports
        // resize an off-screen WebView to the complete document height.
        WebView.enableSlowWholeDocumentDraw()
        if (AppSettings(this).shortTermMemoryEnabled && ShortTermMemoryStore.isModelAvailable(this)) {
            ShortTermMemoryIndexWorker.enqueueIncremental(this)
        }
    }
}
