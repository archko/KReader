package com.archko.reader.viewer.tts
import com.archko.reader.pdf.util.Logger
import com.archko.reader.pdf.entity.ReflowBean
import com.archko.reader.pdf.tts.SpeechService
import com.archko.reader.pdf.tts.TtsProgressListener
import com.archko.reader.pdf.tts.TtsTask
import com.archko.reader.pdf.tts.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kreader.composeapp.generated.resources.Res
import kreader.composeapp.generated.resources.tts_skip_unreadable
import kreader.composeapp.generated.resources.tts_default_voice_description
import org.jetbrains.compose.resources.getString

// 如果语音又不可以了,sudo killall com.apple.speech.speechsynthesisd或
//重启服务 sudo launchctl kickstart -k system/com.apple.audio.coreaudiod
@OptIn(DelicateCoroutinesApi::class)
class TtsQueueService : SpeechService {
    private var rate: Float = 0.20f
    private var volume: Float = 0.8f
    private var selectedVoice: String = "Tingting"

    // Flow for selected voice
    private val _selectedVoiceFlow = MutableStateFlow<Voice?>(null)
    val selectedVoiceFlow: StateFlow<Voice?> = _selectedVoiceFlow.asStateFlow()

    // Flow for speaking state
    private val _isSpeakingFlow = MutableStateFlow(false)
    override val isSpeakingFlow: StateFlow<Boolean> = _isSpeakingFlow.asStateFlow()

    private val taskQueue = mutableListOf<TtsTask>()
    private val queueMutex = Mutex()
    private val currentReflowBean = AtomicReference<ReflowBean?>(null)
    
    // TTS进度监听器
    private var progressListener: TtsProgressListener? = null

    @Volatile
    private var ttsWorker: TtsWorker? = null
    private val workerMutex = Mutex()

    private inner class TtsWorker(
        private val voice: String,
        private val rate: Float,
        private val volume: Float
    ) {
        private var isWindows = false

        @Volatile
        private var currentProcess: Process? = null
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        private val taskChannel = Channel<Unit>(Channel.UNLIMITED)

        init {
            isWindows = System.getProperty("os.name").lowercase().contains("windows")
            scope.launch {
                processLoop()
            }
        }

        private suspend fun processLoop() {
            while (scope.isActive) {
                // 1. 从外部队列获取任务
                val task = selectNextTask()
                if (task != null) {
                    currentReflowBean.set(task.reflowBean)
                    executeTask(task)
                    currentReflowBean.set(null)

                    // 检查队列是否为空，如果为空则重置状态
                    val queueSize = queueMutex.withLock { taskQueue.size }
                    if (queueSize == 0) {
                        _isSpeakingFlow.value = false
                        // 通知朗读完成
                        progressListener?.onFinish()
                    }
                    continue
                }

                // 2. 等待新任务通知
                try {
                    taskChannel.receive()
                } catch (_: Exception) {
                    break
                }
            }

            // 循环结束时重置状态
            _isSpeakingFlow.value = false
            currentReflowBean.set(null)
        }

        private suspend fun selectNextTask(): TtsTask? {
            return queueMutex.withLock {
                if (taskQueue.isNotEmpty()) {
                    taskQueue.sortByDescending { it.priority }
                    taskQueue.removeAt(0)
                } else {
                    null
                }
            }
        }

        private suspend fun executeTask(task: TtsTask) {
            try {
                _isSpeakingFlow.value = true
                
                // 通知开始朗读
                progressListener?.onStart(task.reflowBean)

                val text = task.reflowBean.data ?: ""
                val textVariants = listOf(
                    TtsUtils.cleanTextForTts(text),
                    text.replace(Regex("-{2,}"), "")
                        .replace(Regex("[^\\p{L}\\p{N}\\s，。！？:/.\\-]"), ""),
                    text.replace(Regex("[^\\u4e00-\\u9fff\\w\\s:/.\\-]"), ""),
                    TtsUtils.extractMeaningfulText(text),
                    getString(Res.string.tts_skip_unreadable)
                )

                for ((index, text) in textVariants.withIndex()) {
                    if (!scope.isActive) return
                    if (text.isBlank()) continue

                    try {
                        Logger.d("TTS", "Attempt ${index + 1} - text: ${text.take(50)}...")

                        val success = attemptSpeak(text)
                        if (success) {
                            Logger.d("TTS", "Successfully spoke text on attempt ${index + 1}")
                            
                            // 通知完成朗读
                            progressListener?.onDone(task.reflowBean)
                            return
                        }
                    } catch (e: Exception) {
                        Logger.d("TTS", "Attempt.error ${index + 1} error: ${e.message}")
                    }
                }

                Logger.d("TTS", "All attempts failed")
                // 即使失败也通知完成
                progressListener?.onDone(task.reflowBean)
            } finally {
                currentProcess = null
            }
        }

        private suspend fun attemptSpeak(text: String): Boolean {
            return try {
                val command = if (isWindows) {
                    TtsUtils.createWindowsCommand(text, voice, rate, volume)
                } else {
                    TtsUtils.createMacCommand(text, voice, rate)
                }

                currentProcess = TtsUtils.createManagedProcess(isWindows, command)
                Logger.d("TTS", "Process started for text: ${text.take(30)}...")

                // 等待进程完成，但定期检查协程是否被取消
                while (currentProcess?.isAlive == true && scope.isActive) {
                    delay(100) // 每100ms检查一次
                }

                // 检查进程退出状态
                val exitCode = if (scope.isActive && currentProcess?.isAlive == false) {
                    currentProcess?.exitValue() ?: -1
                } else {
                    // 协程被取消或进程仍在运行，强制终止
                    currentProcess?.destroyForcibly()
                    -1
                }

                Logger.d("TTS", "Process finished with exit code: $exitCode")
                exitCode == 0

            } catch (e: Exception) {
                Logger.d("TTS", "attemptSpeak error: ${e.message}")
                currentProcess?.destroyForcibly()
                false
            }
        }

        fun notifyNewTask() {
            taskChannel.trySend(Unit)
        }

        fun destroy() {
            Logger.d("TTS", "Destroying worker...")

            // 强制终止当前进程
            currentProcess?.destroyForcibly()

            // 取消协程作用域
            scope.cancel()

            // 强制终止所有TTS进程
            TtsUtils.forceKillAllTtsProcesses()
        }
    }

    init {
        // 初始化语音设置
        GlobalScope.launch {
            initializeVoiceSetting()
        }
        // 添加 JVM 关闭钩子，确保应用退出时清理 TTS 进程
        Runtime.getRuntime().addShutdownHook(Thread {
            Logger.d("TTS", "JVM shutdown hook triggered, cleaning up...")
            TtsUtils.forceKillAllTtsProcesses()
        })
    }

    private suspend fun initializeVoiceSetting() {
        try {
            // 尝试加载保存的语音设置
            val savedVoice = getVoiceSetting()
            selectedVoice = savedVoice.name
            rate = savedVoice.rate
            volume = savedVoice.volume
            _selectedVoiceFlow.value = savedVoice
            Logger.d("TTS", "Loaded saved voice: ${savedVoice.name} with rate=${savedVoice.rate}, volume=${savedVoice.volume}")
        } catch (e: Exception) {
            Logger.d("TTS", "Failed to initialize voice setting: ${e.message}")
        }
    }

    private suspend fun ensureWorker(): TtsWorker {
        return workerMutex.withLock {
            if (ttsWorker == null) {
                Logger.d("TTS", "Creating new worker...")
                ttsWorker = TtsWorker(selectedVoice, rate, volume)
            }
            ttsWorker!!
        }
    }

    private suspend fun destroyWorker() {
        workerMutex.withLock {
            ttsWorker?.destroy()
            ttsWorker = null
        }
    }

    override fun speak(reflowBean: ReflowBean) {
        val text = reflowBean.data ?: ""
        Logger.d("TTS", "Speak requested: ${text.take(50)}...")

        GlobalScope.launch {
            // 完全重启：先销毁旧的工作器
            destroyWorker()

            // 清空队列并添加新任务
            clearQueueSync()
            queueMutex.withLock {
                taskQueue.add(TtsTask(reflowBean, priority = 1))
            }

            // 创建并启动新工作器
            val worker = ensureWorker()
            worker.notifyNewTask()

            Logger.d("TTS", "Speak task added and worker started")
        }
    }

    override fun addToQueue(reflowBean: ReflowBean) {
        val text = reflowBean.data ?: ""
        if (text.isBlank()) return

        GlobalScope.launch {
            //var queueSize = 0
            queueMutex.withLock {
                taskQueue.add(TtsTask(reflowBean, priority = 0))
                //queueSize = taskQueue.size
            }

            // 确保工作器存在并通知有新任务
            val worker = ensureWorker()
            worker.notifyNewTask()

            //Logger.d("TTS", "Added to queue: ${text.take(50)}... (Queue size: $queueSize)")
        }
    }

    override fun clearQueue() {
        GlobalScope.launch {
            clearQueueSync()
        }
    }

    private suspend fun clearQueueSync() {
        queueMutex.withLock {
            taskQueue.clear()
        }
        Logger.d("TTS", "Queue cleared")
    }

    override fun stop() {
        GlobalScope.launch {
            // 完全销毁工作器，这会立即停止所有朗读
            destroyWorker()

            // 重置状态标志
            _isSpeakingFlow.value = false
            currentReflowBean.set(null)

            // 清空队列
            clearQueueSync()
            
            // 通知朗读完成
            progressListener?.onFinish()

            Logger.d("TTS", "Stopped")
        }
    }

    override fun pause() {
        GlobalScope.launch {
            // 暂停也是完全销毁工作器
            destroyWorker()

            // 重置状态标志
            _isSpeakingFlow.value = false
            currentReflowBean.set(null)

            Logger.d("TTS", "Paused")
        }
    }

    override fun resume() {
    }

    override fun setRate(rate: Float) {
        this.rate = rate.coerceIn(0.1f, 1.0f)
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0.0f, 1.0f)
    }

    override fun setVoice(voiceId: String) {
        this.selectedVoice = voiceId
        // 更新 Flow
        GlobalScope.launch {
            val availableVoices = getAvailableVoices()
            val voice = availableVoices.find { it.name == voiceId }
            _selectedVoiceFlow.value = voice
        }
    }

    override fun getAvailableVoices(): List<Voice> {
        val isWindows = System.getProperty("os.name").lowercase().contains("windows")
        return try {
            val allVoices = if (isWindows) {
                TtsUtils.getWindowsVoices()
            } else {
                TtsUtils.getMacVoices()
            }
            // 只保留中文和英文语音
            TtsUtils.filterChineseAndEnglishVoices(allVoices)
        } catch (e: Exception) {
            Logger.d("Get voices error", "${e.message}")
            emptyList()
        }
    }

    override fun isSpeaking(): Boolean {
        return _isSpeakingFlow.value
    }

    override fun isPaused(): Boolean {
        return ttsWorker == null
    }

    override fun getQueueSize(): Int {
        return runBlocking {
            queueMutex.withLock { taskQueue.size }
        }
    }

    override fun getQueue(): List<TtsTask> {
        return runBlocking {
            queueMutex.withLock { taskQueue }
        }
    }

    override fun getCurrentReflowBean(): ReflowBean? {
        return currentReflowBean.get()
    }

    override suspend fun getDefaultVoice(): Voice {
        val availableVoices = getAvailableVoices()
        val isMacOS = System.getProperty("os.name").lowercase().contains("mac")
        var voice: Voice? = null
        if (isMacOS) {
            // 对于 macOS，优先查找 Ting-ting 或 Tingting
            voice = availableVoices.find { voice ->
                voice.name.equals("Ting-ting", ignoreCase = true) ||
                        voice.name.equals("Tingting", ignoreCase = true)
            }
        }

        if (null == voice && availableVoices.isNotEmpty()) {
            voice = availableVoices.first()
        }
        if (null == voice) {
            voice = Voice(selectedVoice, "zh_CN", getString(Res.string.tts_default_voice_description), rate, volume)
        }
        return voice
    }

    fun destroy() {
        Logger.d("TTS", "Service destroy requested")

        runBlocking {
            destroyWorker()
        }

        // 强制终止所有可能的 TTS 进程
        TtsUtils.forceKillAllTtsProcesses()

        Logger.d("TTS", "Service destroyed")
    }

    override suspend fun saveVoiceSetting(voice: Voice) = withContext(Dispatchers.IO) {
        TtsUtils.saveVoiceSetting(voice)
    }

    override suspend fun getVoiceSetting(): Voice = withContext(Dispatchers.IO) {
        try {
            val configFile = File(TtsUtils.getConfigFilePath())
            if (!configFile.exists()) {
                Logger.d("TTS", "No voice setting file found")
                return@withContext getDefaultVoice()
            }

            val jsonString = configFile.readText()
            val json = Json { ignoreUnknownKeys = true }
            val voice = json.decodeFromString<Voice>(jsonString)

            Logger.d("TTS", "Voice setting loaded from ${configFile.absolutePath}")
            return@withContext voice
        } catch (e: Exception) {
            Logger.d("TTS", "Failed to load voice setting: ${e.message}")
        }
        return@withContext getDefaultVoice()
    }
    
    override fun setProgressListener(listener: TtsProgressListener?) {
        progressListener = listener
    }
}