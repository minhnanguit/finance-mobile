package com.uit.finance.core.speech.di

import com.uit.finance.core.speech.SpeechInput
import com.uit.finance.core.speech.SpeechPermission
import com.uit.finance.core.speech.ios.IosSpeechInput
import com.uit.finance.core.speech.ios.IosSpeechPermission
import org.koin.core.module.Module
import org.koin.dsl.module

internal actual fun platformSpeechModule(): Module = module {
    single<SpeechInput> { IosSpeechInput() }
    single<SpeechPermission> { IosSpeechPermission() }
}
