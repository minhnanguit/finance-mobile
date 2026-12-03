@file:OptIn(ExperimentalForeignApi::class)

package com.uit.finance.core.speech.ios

import com.uit.finance.core.speech.SpeechError
import com.uit.finance.core.speech.SpeechEvent
import com.uit.finance.core.speech.SpeechInput
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.setActive
import platform.Foundation.NSLocale
import platform.Speech.SFSpeechAudioBufferRecognitionRequest
import platform.Speech.SFSpeechRecognitionTask
import platform.Speech.SFSpeechRecognizer

/**
 * `SFSpeechRecognizer` + `AVAudioEngine`. Nhận dạng trên máy khi iOS hỗ trợ cho tiếng Việt, không thì
 * dùng dịch vụ của Apple (S2). Mọi API `platform.Speech` / `platform.AVFAudio` chỉ được dùng ở đây.
 */
internal class IosSpeechInput : SpeechInput {

    private var engine: AVAudioEngine? = null
    private var request: SFSpeechAudioBufferRecognitionRequest? = null

    override fun isAvailable(): Boolean =
        SFSpeechRecognizer(locale = NSLocale(localeIdentifier = SpeechInput.VIETNAMESE)).isAvailable()

    override fun listen(languageTag: String): Flow<SpeechEvent> = callbackFlow {
        val recognizer = SFSpeechRecognizer(locale = NSLocale(localeIdentifier = languageTag))
        if (!recognizer.isAvailable()) {
            trySend(SpeechEvent.Error(SpeechError.NOT_AVAILABLE))
            close()
            awaitClose { }
            return@callbackFlow
        }
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryRecord, error = null)
        session.setMode(AVAudioSessionModeMeasurement, error = null)
        session.setActive(true, error = null)

        val recognitionRequest = SFSpeechAudioBufferRecognitionRequest()
        recognitionRequest.shouldReportPartialResults = true
        if (recognizer.supportsOnDeviceRecognition) recognitionRequest.requiresOnDeviceRecognition = true
        request = recognitionRequest

        val audioEngine = AVAudioEngine()
        engine = audioEngine
        val input = audioEngine.inputNode
        val format = input.outputFormatForBus(0u)
        input.installTapOnBus(0u, bufferSize = 1024u, format = format) { buffer, _ ->
            if (buffer != null) recognitionRequest.appendAudioPCMBuffer(buffer)
        }
        audioEngine.prepare()
        if (!audioEngine.startAndReturnError(null)) {
            trySend(SpeechEvent.Error(SpeechError.OTHER))
            close()
        }

        val task: SFSpeechRecognitionTask = recognizer.recognitionTaskWithRequest(recognitionRequest) { result, error ->
            if (result != null) {
                val text = result.bestTranscription.formattedString.trim()
                if (result.isFinal()) {
                    trySend(if (text.isEmpty()) SpeechEvent.Error(SpeechError.NO_MATCH) else SpeechEvent.Final(text))
                    close()
                } else if (text.isNotEmpty()) {
                    trySend(SpeechEvent.Partial(text))
                }
            } else if (error != null) {
                trySend(SpeechEvent.Error(SpeechError.NO_MATCH))
                close()
            }
        }

        awaitClose {
            audioEngine.stop()
            input.removeTapOnBus(0u)
            recognitionRequest.endAudio()
            task.cancel()
            session.setActive(false, error = null)
            engine = null
            request = null
        }
    }

    override fun stop() {
        engine?.stop()
        request?.endAudio()
    }
}
