package com.example.litertserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CompletableDeferred
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class InferenceService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())
    private var server: ApplicationEngine? = null
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private val inferenceMutex = Mutex()
    private var wakeLock: PowerManager.WakeLock? = null

    private var startTimeMillis: Long = 0L

    companion object {
        const val ACTION_START = "com.example.litertserver.ACTION_START"
        const val ACTION_STOP = "com.example.litertserver.ACTION_STOP"
        const val EXTRA_MODEL_PATH = "extra_model_path"
        const val EXTRA_BACKEND = "extra_backend"
        const val EXTRA_PORT = "extra_port"

        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "litert_server_foreground"

        private val _isRunning = MutableStateFlow(false)
        val isRunning = _isRunning.asStateFlow()

        private val _isEngineReady = MutableStateFlow(false)
        val isEngineReady = _isEngineReady.asStateFlow()

        private val _activeModelPath = MutableStateFlow("")
        val activeModelPath = _activeModelPath.asStateFlow()

        private val _activeBackend = MutableStateFlow("GPU")
        val activeBackend = _activeBackend.asStateFlow()

        private val _serverPort = MutableStateFlow(8080)
        val serverPort = _serverPort.asStateFlow()

        private val _statusMessage = MutableStateFlow("Stopped")
        val statusMessage = _statusMessage.asStateFlow()

        fun startService(context: Context, modelPath: String? = null, backend: String = "GPU", port: Int = 8080) {
            val intent = Intent(context, InferenceService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODEL_PATH, modelPath)
                putExtra(EXTRA_BACKEND, backend)
                putExtra(EXTRA_PORT, port)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, InferenceService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LogManager.info("Stop action received. Shutting down server...")
            stopSelf()
            return START_NOT_STICKY
        }

        val requestedModelPath = intent?.getStringExtra(EXTRA_MODEL_PATH)
        val requestedBackend = intent?.getStringExtra(EXTRA_BACKEND) ?: "GPU"
        val requestedPort = intent?.getIntExtra(EXTRA_PORT, 8080) ?: 8080

        _serverPort.value = requestedPort
        _activeBackend.value = requestedBackend
        _statusMessage.value = "Starting HTTP Server..."
        _isRunning.value = true
        _isEngineReady.value = false

        startForegroundNotification("Starting LiteRT-LM Server on port $requestedPort...")
        startTimeMillis = System.currentTimeMillis()

        // 1. Immediately spin up HTTP server so /health and APIs respond
        startHttpServer(requestedPort)
        LogManager.info("HTTP Server listening on port $requestedPort")

        // 2. Load model asynchronously
        serviceScope.launch {
            try {
                val modelPath = if (!requestedModelPath.isNullOrBlank() && File(requestedModelPath).exists()) {
                    requestedModelPath
                } else {
                    val available = ModelScanner.scanAvailableModels(this@InferenceService)
                    available.firstOrNull()?.path ?: "/sdcard/Download/model.litertlm"
                }

                _activeModelPath.value = modelPath
                _statusMessage.value = "Loading model..."
                LogManager.info("Selected model: $modelPath")

                initializeEngineWithFallback(modelPath, requestedBackend)

                if (_isEngineReady.value) {
                    _statusMessage.value = "Running on port $requestedPort (${_activeBackend.value})"
                    updateNotification("Ready on port $requestedPort (${_activeBackend.value})")
                    LogManager.info("LiteRT Engine READY on http://0.0.0.0:$requestedPort (${_activeBackend.value})")
                }
            } catch (e: Exception) {
                LogManager.error("Fatal error loading model: ${e.message}")
                _statusMessage.value = "Error: ${e.message}"
                _isEngineReady.value = false
            }
        }

        return START_STICKY
    }

    private suspend fun initializeEngineWithFallback(modelPath: String, preferredBackend: String) {
        val modelFile = File(modelPath)
        if (!modelFile.exists()) {
            val error = "Model file not found at: $modelPath"
            LogManager.error(error)
            _statusMessage.value = "Model not found"
            _isEngineReady.value = false
            return
        }

        if (!ModelScanner.isModelCompatible(modelFile)) {
            val error = "Model is incompatible with this device (e.g. Tensor G5 NPU build on Tensor G4). Please select a compatible GPU/CPU model."
            LogManager.error(error)
            _statusMessage.value = "Incompatible model"
            _isEngineReady.value = false
            updateNotification("Error: Incompatible model build")
            return
        }

        LogManager.info("Loading model (${ModelScanner.formatSize(modelFile.length())})...")
        val backendsToTry = mutableListOf<Pair<String, Backend>>()

        when (preferredBackend.uppercase()) {
            "GPU" -> {
                backendsToTry.add("GPU" to Backend.GPU())
                backendsToTry.add("CPU" to Backend.CPU())
            }
            "NPU" -> {
                backendsToTry.add("NPU" to Backend.NPU(nativeLibraryDir = applicationInfo.nativeLibraryDir))
                backendsToTry.add("GPU" to Backend.GPU())
                backendsToTry.add("CPU" to Backend.CPU())
            }
            else -> {
                backendsToTry.add("CPU" to Backend.CPU())
                backendsToTry.add("GPU" to Backend.GPU())
            }
        }

        var initialized = false
        for ((backendName, backendInstance) in backendsToTry) {
            try {
                LogManager.info("Attempting initialization with backend: $backendName...")
                inferenceMutex.withLock {
                    conversation?.close()
                    engine?.close()

                    val config = EngineConfig(
                        modelPath = modelPath,
                        backend = backendInstance,
                        maxNumTokens = 8192,
                        cacheDir = modelFile.parentFile?.absolutePath ?: cacheDir.absolutePath
                    )
                    val newEngine = Engine(config)
                    newEngine.initialize()
                    val newConversation = newEngine.createConversation()

                    engine = newEngine
                    conversation = newConversation
                    _activeBackend.value = backendName
                    _isEngineReady.value = true
                    initialized = true
                    LogManager.info("LiteRT Engine successfully initialized with $backendName!")
                }
                break
            } catch (e: Throwable) {
                LogManager.warn("Backend $backendName initialization failed: ${e.message}. Trying fallback...")
            }
        }

        if (!initialized) {
            LogManager.error("All backends failed for $modelPath.")
            _isEngineReady.value = false
            _statusMessage.value = "Init Failed"
        }
    }

    private suspend fun runInference(
        prompt: String,
        temperature: Double = 0.6,
        topK: Int = 40,
        topP: Double = 0.95
    ): String {
        val eng = engine ?: return "Engine not ready"
        val deferred = kotlinx.coroutines.CompletableDeferred<String>()
        val sb = StringBuilder()

        try {
            // Re-create a clean conversation per completion to prevent state accumulation & context overflow
            val samplerConfig = SamplerConfig(
                topK = topK,
                topP = topP,
                temperature = temperature,
                seed = 0
            )
            val convConfig = ConversationConfig(samplerConfig = samplerConfig)
            conversation?.close()
            val conv = eng.createConversation(convConfig)
            conversation = conv

            conv.sendMessageAsync(
                prompt,
                object : com.google.ai.edge.litertlm.MessageCallback {
                    override fun onMessage(message: Message) {
                        try {
                            val contentList = message.contents?.contents
                            if (!contentList.isNullOrEmpty()) {
                                for (content in contentList) {
                                    if (content is Content.Text) {
                                        sb.append(content.text)
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }

                    override fun onDone() {
                        val result = sb.toString().trim()
                        deferred.complete(if (result.isNotEmpty()) result else "No output generated")
                    }

                    override fun onError(throwable: Throwable) {
                        LogManager.error("Inference callback error: ${throwable.message}")
                        deferred.completeExceptionally(throwable)
                    }
                }
            )
            return deferred.await()
        } catch (e: Exception) {
            LogManager.error("Inference failed: ${e.message}")
            return "Error during inference: ${e.message}"
        }
    }

    private fun startHttpServer(port: Int) {
        server?.stop(500, 1000)

        server = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(CORS) {
                anyHost()
                allowHeader(io.ktor.http.HttpHeaders.ContentType)
                allowHeader(io.ktor.http.HttpHeaders.Authorization)
                allowMethod(io.ktor.http.HttpMethod.Get)
                allowMethod(io.ktor.http.HttpMethod.Post)
                allowMethod(io.ktor.http.HttpMethod.Options)
            }

            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    encodeDefaults = true
                    prettyPrint = true
                })
            }

            routing {
                // Health Check
                get("/health") {
                    val uptimeSec = (System.currentTimeMillis() - startTimeMillis) / 1000
                    val runtime = Runtime.getRuntime()
                    val usedMemMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)

                    val response = HealthResponse(
                        status = if (_isEngineReady.value) "ready" else if (_isRunning.value) "loading" else "stopped",
                        isReady = _isEngineReady.value,
                        activeModel = File(_activeModelPath.value).name,
                        modelPath = _activeModelPath.value,
                        backend = _activeBackend.value,
                        port = port,
                        uptimeSeconds = uptimeSec,
                        memoryUsageMb = usedMemMb
                    )
                    call.respond(response)
                }

                get("/status") {
                    val uptimeSec = (System.currentTimeMillis() - startTimeMillis) / 1000
                    val runtime = Runtime.getRuntime()
                    val usedMemMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)

                    val response = HealthResponse(
                        status = if (_isEngineReady.value) "ready" else if (_isRunning.value) "loading" else "stopped",
                        isReady = _isEngineReady.value,
                        activeModel = File(_activeModelPath.value).name,
                        modelPath = _activeModelPath.value,
                        backend = _activeBackend.value,
                        port = port,
                        uptimeSeconds = uptimeSec,
                        memoryUsageMb = usedMemMb
                    )
                    call.respond(response)
                }

                // Simple /generate endpoint
                post("/generate") {
                    val req = try {
                        call.receive<ChatRequest>()
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.BadRequest, GenericResponse(false, "Invalid JSON: ${e.message}"))
                        return@post
                    }

                    if (!_isEngineReady.value || engine == null) {
                        call.respond(
                            HttpStatusCode.ServiceUnavailable,
                            ChatResponse("Engine is still initializing model, please wait a few seconds...")
                        )
                        return@post
                    }

                    val startMs = System.currentTimeMillis()
                    val promptPreview = req.prompt.take(40).replace("\n", " ")
                    LogManager.info("Prompt received: \"$promptPreview...\"")

                    val formattedPrompt = if (req.prompt.contains("<start_of_turn>")) {
                        req.prompt
                    } else {
                        "<start_of_turn>user\n${req.prompt.trim()}<end_of_turn>\n<start_of_turn>model\n"
                    }

                    val resultText = try {
                        inferenceMutex.withLock {
                            runInference(formattedPrompt)
                        }
                    } catch (e: Exception) {
                        LogManager.error("Inference failed: ${e.message}")
                        "Error during inference: ${e.message}"
                    }

                    val latency = System.currentTimeMillis() - startMs
                    LogManager.request("Generated response in ${latency}ms", latencyMs = latency)

                    call.respond(
                        ChatResponse(
                            response = resultText,
                            latencyMs = latency,
                            tokensGenerated = resultText.split("\\s+".toRegex()).size
                        )
                    )
                }

                // OpenAI Compatible /v1/chat/completions endpoint
                post("/v1/chat/completions") {
                    val req = try {
                        call.receive<ChatCompletionRequest>()
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.BadRequest, GenericResponse(false, "Invalid JSON: ${e.message}"))
                        return@post
                    }

                    if (!_isEngineReady.value || engine == null) {
                        call.respond(
                            HttpStatusCode.ServiceUnavailable,
                            GenericResponse(false, "Engine is still loading model, please retry shortly.")
                        )
                        return@post
                    }

                    val fullPrompt = buildString {
                        for (msg in req.messages) {
                            val role = when (msg.role.lowercase()) {
                                "assistant", "model" -> "model"
                                "system" -> "user"
                                else -> "user"
                            }
                            append("<start_of_turn>$role\n${msg.content.trim()}<end_of_turn>\n")
                        }
                        append("<start_of_turn>model\n")
                    }

                    val startMs = System.currentTimeMillis()
                    LogManager.info("OpenAI Chat Completion request (${req.messages.size} msgs)")

                    val temp = (req.temperature?.toDouble() ?: 0.6).coerceIn(0.0, 2.0)
                    val resultText = try {
                        inferenceMutex.withLock {
                            runInference(fullPrompt, temperature = temp)
                        }
                    } catch (e: Exception) {
                        LogManager.error("Inference error: ${e.message}")
                        "Error during inference: ${e.message}"
                    }

                    val latency = System.currentTimeMillis() - startMs
                    val completionTokens = resultText.split("\\s+".toRegex()).size
                    val promptTokens = fullPrompt.split("\\s+".toRegex()).size

                    LogManager.request("Chat completion finished in ${latency}ms", latencyMs = latency)

                    val response = ChatCompletionResponse(
                        id = "chatcmpl-${UUID.randomUUID()}",
                        created = System.currentTimeMillis() / 1000,
                        model = req.model,
                        choices = listOf(
                            ChatCompletionChoice(
                                index = 0,
                                message = ChatMessage(role = "assistant", content = resultText),
                                finishReason = "stop"
                            )
                        ),
                        usage = ChatCompletionUsage(
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            totalTokens = promptTokens + completionTokens
                        )
                    )

                    call.respond(response)
                }

                // List available models
                get("/v1/models") {
                    val models = ModelScanner.scanAvailableModels(this@InferenceService)
                    call.respond(ModelListResponse(data = models))
                }

                // Dynamically select / switch model
                post("/api/model/select") {
                    val req = try {
                        call.receive<SelectModelRequest>()
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.BadRequest, GenericResponse(false, "Invalid request: ${e.message}"))
                        return@post
                    }

                    serviceScope.launch {
                        _statusMessage.value = "Switching model..."
                        initializeEngineWithFallback(req.modelPath, req.backend ?: _activeBackend.value)
                        _activeModelPath.value = req.modelPath
                        _statusMessage.value = "Running (${_activeBackend.value})"
                    }

                    call.respond(GenericResponse(true, "Model switch initiated for ${req.modelPath}"))
                }

                // Reset conversation history
                post("/api/conversation/reset") {
                    try {
                        inferenceMutex.withLock {
                            conversation?.close()
                            conversation = engine?.createConversation()
                        }
                        LogManager.info("Conversation session reset")
                        call.respond(GenericResponse(true, "Conversation context reset"))
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.InternalServerError, GenericResponse(false, "Reset failed: ${e.message}"))
                    }
                }
            }
        }.start(wait = false)
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiteRTServer::WakeLockTag").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L) // 12 hours max
            }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
    }

    private fun startForegroundNotification(initialText: String) {
        val notification = buildNotification(initialText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val notification = buildNotification(text)
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(text: String): Notification {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, InferenceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LiteRT-LM Server")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop Server", stopIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        LogManager.info("Stopping LiteRT Inference Service...")
        _isRunning.value = false
        _isEngineReady.value = false
        _statusMessage.value = "Stopped"

        server?.stop(500, 1000)
        conversation?.close()
        engine?.close()
        releaseWakeLock()
        serviceScope.cancel()

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
