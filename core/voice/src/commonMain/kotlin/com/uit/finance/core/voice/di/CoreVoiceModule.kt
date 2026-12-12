package com.uit.finance.core.voice.di

import co.touchlab.kermit.Logger
import com.uit.finance.core.common.coroutines.DispatcherProvider
import com.uit.finance.core.session.UserDataCleaner
import com.uit.finance.core.voice.data.DefaultVoiceInterpreter
import com.uit.finance.core.voice.data.VoiceQuotaRepositoryImpl
import com.uit.finance.core.voice.data.VoiceSettingsRepositoryImpl
import com.uit.finance.core.voice.data.VoiceUserDataCleaner
import com.uit.finance.core.voice.domain.VoiceInterpreter
import com.uit.finance.core.voice.domain.VoiceQuotaRepository
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.bind
import org.koin.dsl.module

/** Cần trong graph: `AssistantApi` (core/network), `Settings` (core/datastore), `UserSession` (core/session), `DispatcherProvider` (core/common). */
val coreVoiceModule = module {
    single<VoiceSettingsRepository> { VoiceSettingsRepositoryImpl(settings = get(), session = get()) }
    single { VoiceUserDataCleaner(settings = get()) } bind UserDataCleaner::class
    single {
        VoiceQuotaRepositoryImpl(
            api = get(),
            settings = get(),
            session = get(),
            voiceSettings = get(),
            clock = get(),
            scope = CoroutineScope(SupervisorJob() + get<DispatcherProvider>().default),
        )
    } bind VoiceQuotaRepository::class
    single<VoiceInterpreter> {
        DefaultVoiceInterpreter(
            api = get(),
            settings = get(),
            quotas = get(),
            scope = CoroutineScope(SupervisorJob() + get<DispatcherProvider>().default),
            logger = Logger.withTag("voice"),
        )
    }
}
