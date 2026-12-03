package com.uit.finance.core.speech.di

import com.uit.finance.core.speech.SpeechInput
import com.uit.finance.core.speech.SpeechPermission
import com.uit.finance.core.speech.android.AndroidSpeechInput
import com.uit.finance.core.speech.android.AndroidSpeechPermission
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

internal actual fun platformSpeechModule(): Module = module {
    single<SpeechInput> { AndroidSpeechInput(androidContext(), get()) }
    single<SpeechPermission> { AndroidSpeechPermission(androidContext()) }
}
