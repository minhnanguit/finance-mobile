package com.uit.finance.architecture

import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import kotlin.test.Test

/** ARCHITECTURE.md §6.2: presentation -> domain <- data; features are isolated; core never knows features. */
class LayerDependencyRulesTest {

    @Test
    fun `presentation does not depend on data`() {
        productionScope.files
            .filter { it.inPackageSegment("presentation") }
            .assertFalse { file ->
                file.hasImport { import -> import.name.startsWith(ROOT) && import.name.split('.').contains("data") }
            }
    }

    @Test
    fun `domain is pure Kotlin - no ktor, sqldelight, compose, koin, android, ui or data imports`() {
        val forbiddenPrefixes = listOf(
            "io.ktor.",
            "app.cash.sqldelight.",
            "androidx.",
            "android.",
            "org.jetbrains.compose.",
            "org.koin.",
            "platform.", // Kotlin/Native Apple frameworks
            "kotlinx.serialization.",
            "com.russhwolf.settings.",
        )
        productionScope.files
            .filter { it.inPackageSegment("domain") }
            .assertFalse { file ->
                file.hasImport { import ->
                    forbiddenPrefixes.any { import.name.startsWith(it) } ||
                        (import.name.startsWith(ROOT) && import.name.split('.').any { it == "data" || it == "presentation" })
                }
            }
    }

    @Test
    fun `feature modules never import other feature modules`() {
        productionScope.files
            .filter { it.packageName.startsWith(FEATURE_PREFIX) }
            .assertFalse { file ->
                val own = featureOf(file.packageName)
                file.hasImport { import -> featureOf(import.name)?.let { it != own } == true }
            }
    }

    @Test
    fun `core modules never depend on features`() {
        productionScope.files
            .filter { it.packageName.startsWith(CORE_PREFIX) }
            .assertFalse { file -> file.hasImport { it.name.startsWith(FEATURE_PREFIX) } }
    }

    @Test
    fun `generated OpenAPI client is only referenced inside core-network`() {
        productionScope.files
            .filter { !it.packageName.startsWith("$ROOT.core.network") }
            .assertFalse { file -> file.hasImport { it.name.startsWith(GENERATED_PREFIX) } }
    }

    @Test
    fun `only the network layer maps exceptions - no module outside core-network imports ApiException except data layers`() {
        productionScope.files
            .filter { !it.packageName.startsWith("$ROOT.core.network") && !it.inPackageSegment("data") }
            .assertFalse { file -> file.hasImport { it.name == "$ROOT.core.network.api.ApiException" } }
    }

    @Test
    fun `dispatchers are injected - kotlinx Dispatchers is only imported by DispatcherProvider and test support`() {
        productionScope.files
            .filter { file ->
                val path = file.path.replace('\\', '/')
                !path.endsWith("/DispatcherProvider.kt") && !path.contains("/core/testing/")
            }
            .assertFalse { file ->
                file.hasImport { it.name == "kotlinx.coroutines.Dispatchers" || it.name == "kotlinx.coroutines.IO" }
            }
    }

    // ADR-004: mọi thứ liên quan system browser nằm gọn trong core/auth, feature không tự mở browser.
    @Test
    fun `only core-auth touches the system browser APIs - Custom Tabs and ASWebAuthenticationSession`() {
        productionScope.files
            .filter { !it.packageName.startsWith("$ROOT.core.auth") }
            .assertFalse { file ->
                file.hasImport { it.name.startsWith("androidx.browser.") || it.name.startsWith("platform.AuthenticationServices.") }
            }
    }

    @Test
    fun `only core-notification touches local notification APIs`() {
        val notificationApis = listOf(
            "android.app.Notification",
            "android.app.NotificationChannel",
            "android.app.NotificationManager",
            "platform.UserNotifications.",
            // Đọc thông báo của app khác (AUTO-CAPTURE-PLAN L1): listener cũng phải nằm trong core/notification.
            "android.service.notification.",
        )
        productionScope.files
            .filter {
                !it.packageName.startsWith("$ROOT.core.notification") &&
                    !it.packageName.startsWith("$ROOT.architecture")
            }
            .assertFalse { file ->
                file.hasImport { import -> notificationApis.any { import.name.startsWith(it) } } ||
                    notificationApis.any { file.text.contains(it) }
            }
    }

    // VOICE-INPUT-PLAN S6: nhận giọng nói và micro chỉ nằm trong core/speech, để mọi chỗ dùng mic đi qua cùng
    // một chỗ xin quyền và dừng thu.
    @Test
    fun `only core-speech touches speech recognition and microphone APIs`() {
        val speechApis = listOf("android.speech.", "platform.Speech.", "platform.AVFAudio.")
        productionScope.files
            .filter {
                !it.packageName.startsWith("$ROOT.core.speech") &&
                    !it.packageName.startsWith("$ROOT.architecture")
            }
            .assertFalse { file ->
                file.hasImport { import -> speechApis.any { import.name.startsWith(it) } } ||
                    speechApis.any { file.text.contains(it) }
            }
    }

    // ADR-008 K1: khoá app (BiometricPrompt / LocalAuthentication) nằm gọn trong core/applock; feature không tự gọi
    // sinh trắc, nên mọi chỗ khoá đều đi qua cùng một máy trạng thái. Kiểm cả import lẫn tên đầy đủ trong code (gọi
    // `androidx.biometric.BiometricPrompt(...)` không cần import), và cả API cũ của nền tảng.
    @Test
    fun `only core-applock touches the device authentication APIs - BiometricPrompt and LocalAuthentication`() {
        val deviceAuthApis = listOf(
            "androidx.biometric.",
            "android.hardware.biometrics.",
            "android.hardware.fingerprint.",
            "androidx.core.hardware.fingerprint.",
            "platform.LocalAuthentication.",
        )
        // File luật này (và bản IDE chép ra `bin/`) chứa đúng các chuỗi bị cấm, giống LedgerDataRulesTest.
        productionScope.files
            .filter { !it.packageName.startsWith("$ROOT.core.applock") && !it.packageName.startsWith("$ROOT.architecture") }
            .assertFalse { file ->
                file.hasImport { import -> deviceAuthApis.any { import.name.startsWith(it) } } ||
                    deviceAuthApis.any { file.text.contains(it) } ||
                    file.text.contains("createConfirmDeviceCredentialIntent")
            }
    }

    // RFC 8252 + ADR-004: WebView cho phép app đọc được mật khẩu user gõ vào — cấm tuyệt đối.
    @Test
    fun `WebView is banned - sign-in must go through the system browser`() {
        productionScope.files.assertFalse { file ->
            file.hasImport { it.name.startsWith("android.webkit.") || it.name.startsWith("platform.WebKit.") }
        }
    }

    @Test
    fun `GlobalScope is banned`() {
        productionScope.files.assertFalse { it.hasImport { import -> import.name == "kotlinx.coroutines.GlobalScope" } }
    }
}
