package com.uit.finance.feature.transactions.di

import com.uit.finance.feature.transactions.domain.usecase.DeleteTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveCategoriesUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTodayUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionFormDataUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionHistoryUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionTotalsUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.SaveCategoryUseCase
import com.uit.finance.feature.transactions.domain.usecase.SaveTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.SetCategoryArchivedUseCase
import com.uit.finance.feature.transactions.presentation.categories.CategoriesViewModel
import com.uit.finance.feature.transactions.presentation.categoryeditor.CategoryEditorViewModel
import com.uit.finance.feature.transactions.presentation.editor.TransactionEditorViewModel
import com.uit.finance.feature.transactions.presentation.editor.VoiceDeps
import com.uit.finance.feature.transactions.domain.usecase.AnswerVoiceConsentUseCase
import com.uit.finance.feature.transactions.domain.usecase.CheckVoiceQuotaUseCase
import com.uit.finance.feature.transactions.domain.usecase.InterpretVoiceUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsSpeechAvailableUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsVoiceConsentNeededUseCase
import com.uit.finance.feature.transactions.domain.usecase.ListenSpeechUseCase
import com.uit.finance.feature.transactions.domain.usecase.OpenMicSettingsUseCase
import com.uit.finance.feature.transactions.domain.usecase.RequestMicPermissionUseCase
import com.uit.finance.feature.transactions.domain.usecase.StopListeningUseCase
import com.uit.finance.feature.transactions.presentation.history.HistoryViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Cần trong graph: repository của `coreLedgerModule`, use case sync của `coreSyncModule`, `Clock` (core/common),
 * `TransactionItemFormatter` (core/ui), `MoneyFormatter` (core/presentation).
 */
val transactionsFeatureModule: Module = module {
    // domain
    factoryOf(::ObserveTransactionHistoryUseCase)
    factoryOf(::ObserveTransactionTotalsUseCase)
    factory { ObserveTodayUseCase(clock = get()) }
    factoryOf(::ObserveTransactionFormDataUseCase)
    factoryOf(::ObserveTransactionUseCase)
    factoryOf(::SaveTransactionUseCase)
    factoryOf(::DeleteTransactionUseCase)
    factoryOf(::ObserveCategoriesUseCase)
    factoryOf(::SaveCategoryUseCase)
    factoryOf(::SetCategoryArchivedUseCase)
    // nhập bằng giọng nói: cần coreVoiceModule + coreSpeechModule
    factoryOf(::InterpretVoiceUseCase)
    factoryOf(::IsVoiceConsentNeededUseCase)
    factoryOf(::AnswerVoiceConsentUseCase)
    factoryOf(::ListenSpeechUseCase)
    factoryOf(::StopListeningUseCase)
    factoryOf(::IsSpeechAvailableUseCase)
    factoryOf(::RequestMicPermissionUseCase)
    factoryOf(::OpenMicSettingsUseCase)
    factoryOf(::CheckVoiceQuotaUseCase)
    factoryOf(::VoiceDeps)

    // presentation
    viewModel { params ->
        HistoryViewModel(
            args = params.get(),
            observeHistory = get(),
            observeTotals = get(),
            observeFormData = get(),
            observeToday = get(),
            observeSync = get(),
            deleteTransaction = get(),
            syncNow = get(),
            acknowledgeSyncIssues = get(),
            formatter = get(),
            money = get(),
        )
    }
    viewModel { params ->
        TransactionEditorViewModel(
            args = params.get(),
            observeFormData = get(),
            observeTransaction = get(),
            saveTransaction = get(),
            deleteTransaction = get(),
            clock = get(),
            voiceDeps = get(),
            money = get(),
        )
    }
    viewModel { params -> CategoriesViewModel(args = params.get(), observeCategories = get(), setArchived = get()) }
    viewModel { params -> CategoryEditorViewModel(args = params.get(), observeCategories = get(), saveCategory = get()) }
}
