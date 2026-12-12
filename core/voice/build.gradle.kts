plugins {
    alias(libs.plugins.finance.kmp.library)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.common)
            implementation(projects.core.ledger) // model ví, danh mục
            implementation(projects.core.network) // AssistantApi (contract 2.5.0)
            implementation(projects.core.datastore) // cài đặt bật/tắt AI
            implementation(projects.core.session) // cài đặt theo user, UserDataCleaner
            implementation(libs.koin.core)
        }
        commonTest.dependencies {
            implementation(projects.core.testing)
        }
        androidUnitTest.dependencies {
            implementation(libs.kotlinx.serialization.json) // bộ câu mẫu dùng chung với backend
        }
    }
}
