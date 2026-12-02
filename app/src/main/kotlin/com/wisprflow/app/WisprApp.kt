package com.wisprflow.app

import android.app.Application
import com.wisprflow.core.AppGraph
import com.wisprflow.core.GraphProvider
import kotlinx.coroutines.launch

class WisprApp : Application(), GraphProvider {
    override val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // Apply the history auto-delete setting on every cold start.
        graph.scope.launch {
            runCatching { graph.history.prune(graph.settings.current().historyRetentionDays) }
        }
    }
}
