plugins {
    alias(libs.plugins.finance.kmp.feature)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // Chỉ dùng package domain của core/ledger và core/sync; data của chúng là internal.
            implementation(projects.core.ledger)
            implementation(projects.core.sync)
            implementation(projects.core.ui)
            implementation(projects.core.voice) // hiểu câu nói (VOICE-INPUT-PLAN)
            implementation(projects.core.speech) // nhận giọng nói của hệ điều hành
            implementation(libs.compose.ui.backhandler) // hỏi khi bấm Back lúc còn khoản chưa lưu
        }
        commonTest.dependencies {
            implementation(projects.core.ledgerTesting)
        }
    }
}
