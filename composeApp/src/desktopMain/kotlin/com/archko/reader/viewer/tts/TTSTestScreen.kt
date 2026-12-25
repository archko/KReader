package com.archko.reader.viewer.tts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.archko.reader.pdf.entity.ReflowBean
import com.archko.reader.pdf.tts.SpeechService
import com.archko.reader.pdf.tts.Voice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kreader.composeapp.generated.resources.Res
import kreader.composeapp.generated.resources.tts_test_sample_text
import kreader.composeapp.generated.resources.tts_test_text_label
import kreader.composeapp.generated.resources.tts_test_speak
import kreader.composeapp.generated.resources.tts_test_add_queue
import kreader.composeapp.generated.resources.tts_test_resume
import kreader.composeapp.generated.resources.tts_test_pause
import kreader.composeapp.generated.resources.tts_test_stop
import kreader.composeapp.generated.resources.tts_test_clear_queue
import kreader.composeapp.generated.resources.tts_test_rate
import kreader.composeapp.generated.resources.tts_test_voice
import kreader.composeapp.generated.resources.tts_test_none
import kreader.composeapp.generated.resources.tts_test_select_voice
import kreader.composeapp.generated.resources.tts_test_save_voice
import kreader.composeapp.generated.resources.tts_test_status
import kreader.composeapp.generated.resources.tts_test_status_speaking
import kreader.composeapp.generated.resources.tts_test_status_paused
import kreader.composeapp.generated.resources.tts_test_status_idle
import kreader.composeapp.generated.resources.tts_test_queue_size
import org.jetbrains.compose.resources.stringResource

@Composable
fun TtsTestScreen() {
    val scope = rememberCoroutineScope()
    val speechService: SpeechService = remember { TtsQueueService() }
    var isRunning by remember { mutableStateOf(true) }
    val initialText = stringResource(Res.string.tts_test_sample_text)
    var textToSpeak by remember { mutableStateOf(initialText) }
    var isSpeaking by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var queueSize by remember { mutableStateOf(0) }
    var rate by remember { mutableStateOf(0.25f) }
    var volume by remember { mutableStateOf(0.8f) }
    var availableVoices by remember { mutableStateOf(emptyList<Voice>()) }
    var selectedVoice by remember { mutableStateOf<Voice?>(null) }
    var showVoiceDropdown by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        availableVoices = speechService.getAvailableVoices()
    }

    // 观察语音变化
    val currentVoice by (speechService as TtsQueueService).selectedVoiceFlow.collectAsState()

    SideEffect(currentVoice) {
        currentVoice?.let { voice ->
            selectedVoice = voice
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            isRunning = false
            speechService.destroy()
        }
    }

    // 监听说话状态和队列状态
    LaunchedEffect(Unit) {
        while (isRunning) {
            isSpeaking = speechService.isSpeaking()
            isPaused = speechService.isPaused()
            queueSize = speechService.getQueueSize()
            delay(200)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        TextField(
            value = textToSpeak,
            onValueChange = { textToSpeak = it },
            label = { Text(stringResource(Res.string.tts_test_text_label)) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            Button(
                onClick = {
                    speechService.setRate(rate)
                    speechService.setVolume(volume)
                    selectedVoice?.let { speechService.setVoice(it.name) }
                    speechService.speak(
                        ReflowBean(
                            data = textToSpeak,
                            type = ReflowBean.TYPE_STRING,
                            page = "0"
                        )
                    )
                }
            ) {
                Text(stringResource(Res.string.tts_test_speak))
            }

            Button(
                onClick = {
                    speechService.setRate(rate)
                    speechService.setVolume(volume)
                    selectedVoice?.let { speechService.setVoice(it.name) }
                    speechService.addToQueue(
                        ReflowBean(
                            data = textToSpeak,
                            type = ReflowBean.TYPE_STRING,
                            page = "0"
                        )
                    )
                }
            ) {
                Text(stringResource(Res.string.tts_test_add_queue))
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            Button(
                onClick = {
                    if (isPaused) speechService.resume() else speechService.pause()
                },
                enabled = isSpeaking || isPaused
            ) {
                Text(stringResource(if (isPaused) Res.string.tts_test_resume else Res.string.tts_test_pause))
            }

            Button(
                onClick = {
                    speechService.stop()
                },
                enabled = isSpeaking || isPaused || queueSize > 0
            ) {
                Text(stringResource(Res.string.tts_test_stop))
            }

            Button(
                onClick = {
                    speechService.clearQueue()
                }
            ) {
                Text(stringResource(Res.string.tts_test_clear_queue))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(stringResource(Res.string.tts_test_rate).format("%.2f".format(rate)))
        Slider(
            value = rate,
            onValueChange = { rate = it },
            valueRange = 0.1f..1.0f,
            modifier = Modifier.fillMaxWidth()
        )

        /*Text("Volume: ${"%.2f".format(volume)}")
        Slider(
            value = volume,
            onValueChange = { volume = it },
            valueRange = 0.0f..1.0f,
            modifier = Modifier.fillMaxWidth()
        )*/

        Spacer(modifier = Modifier.height(16.dp))

        if (availableVoices.isNotEmpty()) {
            Text(stringResource(Res.string.tts_test_voice).format(selectedVoice?.name ?: stringResource(Res.string.tts_test_none)))
            Row {
                Box {
                    Button(
                        onClick = { showVoiceDropdown = true }
                    ) {
                        Text(stringResource(Res.string.tts_test_select_voice))
                    }

                    DropdownMenu(
                        expanded = showVoiceDropdown,
                        onDismissRequest = { showVoiceDropdown = false }
                    ) {
                        availableVoices.forEach { voice ->
                            DropdownMenuItem(
                                text = { Text(voice.toString()) },
                                onClick = {
                                    selectedVoice = voice
                                    speechService.setVoice(voice.name)
                                    showVoiceDropdown = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Button(
                    onClick = {
                        selectedVoice?.let { voice ->
                            val newVoice = Voice(
                                voice.name,
                                voice.countryCode,
                                voice.description,
                                rate = rate.absoluteValue,
                                volume = volume,
                            )
                            scope.launch { speechService.saveVoiceSetting(newVoice) }
                        }
                    }
                ) {
                    Text(stringResource(Res.string.tts_test_save_voice))
                }

            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 状态显示
        Column {
            Text(
                stringResource(Res.string.tts_test_status).format(
                    when {
                        isSpeaking -> stringResource(Res.string.tts_test_status_speaking)
                        isPaused -> stringResource(Res.string.tts_test_status_paused)
                        else -> stringResource(Res.string.tts_test_status_idle)
                    }
                ), color = MaterialTheme.colorScheme.primary
            )

            Text(stringResource(Res.string.tts_test_queue_size).format(queueSize))

            /*currentText?.let { text ->
                Text(
                    "Current: ${text.take(30)}${if (text.length > 30) "..." else ""}",
                    color = MaterialTheme.colorScheme.secondary
                )
            }*/
        }
    }
}