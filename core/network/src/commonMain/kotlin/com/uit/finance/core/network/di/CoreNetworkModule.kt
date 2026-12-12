package com.uit.finance.core.network.di

import com.uit.finance.core.network.api.AssistantApi
import com.uit.finance.core.network.api.SyncApi
import com.uit.finance.core.network.api.UserApi
import com.uit.finance.core.network.api.internal.GeneratedBudgetPayloadCodec
import com.uit.finance.core.network.api.internal.GeneratedRecurringPayloadCodec
import com.uit.finance.core.network.api.internal.GeneratedAssistantApiAdapter
import com.uit.finance.core.network.api.internal.GeneratedSyncApiAdapter
import com.uit.finance.core.network.api.internal.GeneratedSyncPayloadCodec
import com.uit.finance.core.network.api.internal.GeneratedUserApiAdapter
import com.uit.finance.core.network.api.model.BudgetPayloadCodec
import com.uit.finance.core.network.api.model.RecurringPayloadCodec
import com.uit.finance.core.network.api.model.SyncPayloadCodec
import com.uit.finance.core.network.auth.DeletedAccountSignal
import com.uit.finance.core.network.auth.TokenCache
import com.uit.finance.core.network.client.KtorTokenCache
import com.uit.finance.core.network.client.NetworkConfig
import com.uit.finance.core.network.client.createHttpClient
import com.uit.finance.core.network.client.defaultJson
import com.uit.finance.core.network.client.platformHttpEngine
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.serialization.json.Json
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Cần có trong graph: [NetworkConfig] (app), `TokenProvider` (core/datastore), `TokenRefresher`
 * (core/auth), `UuidGenerator` + Kermit `Logger` (core/common).
 */
val coreNetworkModule: Module = module {
    single<Json> { defaultJson() }
    single { DeletedAccountSignal() }
    single<HttpClientEngine> { platformHttpEngine() }
    single<HttpClient> {
        createHttpClient(
            engine = get(),
            config = get(),
            json = get(),
            tokenProvider = get(),
            tokenRefresher = get(),
            uuidGenerator = get(),
            logger = get(),
            deletedAccountSignal = get(),
        )
    }
    single<TokenCache> { KtorTokenCache(get()) }
    single<UserApi> { GeneratedUserApiAdapter(baseUrl = get<NetworkConfig>().baseUrl, httpClient = get()) }
    single<SyncApi> { GeneratedSyncApiAdapter(baseUrl = get<NetworkConfig>().baseUrl, httpClient = get()) }
    single<AssistantApi> { GeneratedAssistantApiAdapter(baseUrl = get<NetworkConfig>().baseUrl, httpClient = get()) }
    single<SyncPayloadCodec> { GeneratedSyncPayloadCodec(json = get()) }
    single<BudgetPayloadCodec> { GeneratedBudgetPayloadCodec(json = get()) }
    single<RecurringPayloadCodec> { GeneratedRecurringPayloadCodec(json = get()) }
}
