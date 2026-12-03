package com.uit.finance.core.speech

import kotlinx.coroutines.flow.Flow

/**
 * Chuyển giọng nói thành chữ bằng công cụ có sẵn của hệ điều hành (VOICE-INPUT-PLAN S1–S6): Android
 * `SpeechRecognizer`, iOS `SFSpeechRecognizer`. Không gửi âm thanh đi đâu ngoài dịch vụ của hệ điều
 * hành. Mọi API nhận giọng nói của nền tảng bị nhốt trong module này (Konsist).
 */
interface SpeechInput {
    /** Máy có dịch vụ nhận giọng nói không (máy ảo không có Google app thì không). */
    fun isAvailable(): Boolean

    /**
     * Nghe một câu. Phát [SpeechEvent.Partial] trong lúc nói, rồi kết thúc bằng đúng một [SpeechEvent.Final]
     * hoặc [SpeechEvent.Error]. Huỷ collect là dừng nghe.
     */
    fun listen(languageTag: String = VIETNAMESE): Flow<SpeechEvent>

    /** Người dùng bấm "Xong": dừng thu, vẫn chờ kết quả cuối. */
    fun stop()

    companion object {
        const val VIETNAMESE = "vi-VN"
    }
}

sealed interface SpeechEvent {
    data class Partial(val text: String) : SpeechEvent {
        override fun toString(): String = "Partial(length=${text.length})"
    }

    data class Final(val text: String) : SpeechEvent {
        override fun toString(): String = "Final(length=${text.length})"
    }

    data class Error(val kind: SpeechError) : SpeechEvent
}

enum class SpeechError {
    /** Không nghe được câu nào (im lặng, ồn). */
    NO_MATCH,

    /** Chưa có quyền micro / nhận dạng giọng nói. */
    NO_PERMISSION,

    /** Máy không có dịch vụ nhận giọng nói hoặc không hỗ trợ tiếng Việt. */
    NOT_AVAILABLE,

    /** Dịch vụ nhận dạng cần mạng mà máy đang mất mạng. */
    NETWORK,
    OTHER,
}

/** Quyền micro (Android) hoặc micro + nhận dạng giọng nói (iOS). */
interface SpeechPermission {
    suspend fun isGranted(): Boolean
    suspend fun request(): Boolean
    fun openSystemSettings()
}
