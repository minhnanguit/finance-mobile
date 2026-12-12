package com.uit.finance.core.speech.di

import org.koin.core.module.Module
import org.koin.dsl.module

internal expect fun platformSpeechModule(): Module

/** Cung cấp `SpeechInput` + `SpeechPermission` theo nền tảng. Cần `DispatcherProvider` (core/common). */
val coreSpeechModule: Module = module {
    includes(platformSpeechModule())
}
