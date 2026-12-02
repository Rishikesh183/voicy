package com.wisprflow.core

import android.content.Context
import com.wisprflow.core.audio.AudioCapture
import com.wisprflow.core.cleanup.CleanupPipeline
import com.wisprflow.core.cleanup.LocalLlm
import com.wisprflow.core.cleanup.RuleCleaner
import com.wisprflow.core.data.HistoryDatabase
import com.wisprflow.core.data.HistoryRepository
import com.wisprflow.core.data.SecretStore
import com.wisprflow.core.data.SettingsRepository
import com.wisprflow.core.models.ModelCatalog
import com.wisprflow.core.models.ModelManager
import com.wisprflow.core.models.SttBenchmark
import com.wisprflow.core.net.CloudApi
import com.wisprflow.core.net.NetworkMonitor
import com.wisprflow.core.stt.RecognizerProvider
import com.wisprflow.core.stt.SttRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Hand-wired dependency graph (one per process, owned by the Application). */
class AppGraph(context: Context) {
    val app: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val settings = SettingsRepository(app)
    val secrets = SecretStore(app)
    val history by lazy { HistoryRepository(HistoryDatabase.build(app).dictations()) }
    val models = ModelManager(app, ModelCatalog.load(app))
    val network = NetworkMonitor(app)
    val audio = AudioCapture(app)

    val recognizers = RecognizerProvider(models, scope)
    val cloud = CloudApi(http, settings, secrets)
    val router = SttRouter(models, recognizers, cloud, network, scope)

    val localLlm = LocalLlm(app, models, scope)
    val cleanup = CleanupPipeline(RuleCleaner(), localLlm, cloud, secrets, http, network)

    val controller by lazy {
        DictationController(scope, audio, settings, router, models, cleanup, localLlm, history)
    }
    val benchmark by lazy { SttBenchmark(models, recognizers) }
}

/** Implemented by the Application so services/workers can reach the graph. */
interface GraphProvider {
    val graph: AppGraph
}

val Context.graph: AppGraph get() = (applicationContext as GraphProvider).graph
