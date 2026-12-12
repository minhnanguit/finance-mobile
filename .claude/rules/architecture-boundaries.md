# Rule — Ranh giới kiến trúc (KMP + Clean Architecture)

Luôn áp dụng. Vi phạm là **fail** ở `make arch` (Konsist), không phải góp ý review.

## Chiều phụ thuộc

```
presentation ──► domain ◄── data
```

- `presentation` **không** biết `data` tồn tại.
- `domain` không biết cả hai, và không biết framework nào.
- `feature/*` không import `feature/*` khác.
- `core/*` không import `feature/*`.

Một feature = **một Gradle module** chứa cả ba package `domain/`, `data/`, `presentation/` (+ `di/`). Không tách thành 3 Gradle module.

## 31 luật Konsist (file `architecture-test/src/test/kotlin/…`)

### `LayerDependencyRulesTest`

| Luật | Ý nghĩa |
|---|---|
| presentation ↛ data | File trong package `presentation` không import package `data` cùng root |
| domain thuần Kotlin | Cấm import `io.ktor.`, `app.cash.sqldelight.`, `androidx.`, `android.`, `org.jetbrains.compose.`, `org.koin.`, `platform.`, `kotlinx.serialization.`, `com.russhwolf.settings.` và mọi package `data`/`presentation` |
| feature ↛ feature | Feature này không import feature khác |
| core ↛ feature | Core không import `…finance.feature.` |
| generated client bị nhốt | `…core.network.generated.*` chỉ được import trong `…core.network` |
| ApiException bị nhốt | Ngoài `core/network`, chỉ package `data` được import `ApiException` |
| Dispatchers bị nhốt | `kotlinx.coroutines.Dispatchers` / `IO` chỉ trong `DispatcherProvider.kt` và `core/testing` |
| Browser API bị nhốt | Chỉ `core/auth` được import `androidx.browser.` / `platform.AuthenticationServices.` (ADR-004) |
| Xác thực thiết bị bị nhốt | Chỉ `core/applock` được import `androidx.biometric.` / `platform.LocalAuthentication.` (ADR-008 K1). Module đã gỡ 2026-11-12, nên hiện tại không nơi nào được dùng |
| Notification API bị nhốt | Chỉ `core/notification` được import `android.app.Notification`, `NotificationChannel`, `NotificationManager`, `android.service.notification.` (listener đọc thông báo app khác) và `platform.UserNotifications.` |
| Speech API bị nhốt | Chỉ `core/speech` được dùng `android.speech.`, `platform.Speech.`, `platform.AVFAudio.` (VOICE-INPUT-PLAN S6) |
| Cấm WebView | `android.webkit.` / `platform.WebKit.` bị cấm mọi nơi — login phải qua system browser (RFC 8252) |
| Cấm `GlobalScope` | Tuyệt đối, mọi module |

### `NamingAndPlacementRulesTest`

| Luật | Ý nghĩa |
|---|---|
| `*UseCase` ở `..domain..` | Và phải có **đúng một** `operator fun invoke` |
| `*ViewModel` ở `..presentation..` | Và phải `internal` (trừ `MviViewModel` base) |
| `*RepositoryImpl` | `internal` + ở `..data..` |
| `*State` trong presentation | `data class`, mọi property là `val` |
| Koin module | Property tên kết thúc `Module` phải ở package `..di..` |
| `*Destination` | `@Serializable` và nằm trong package `..navigation..` (trừ enum `TopLevelDestination`) |
| NavGraph entry point | Mỗi feature `x` expose **đúng một** hàm public `NavGraphBuilder.xNavGraph(...)` |

### `LedgerDataRulesTest`

| Luật | Ý nghĩa |
|---|---|
| Bảng ledger bị nhốt | Chỉ `core/ledger` (và `core/database` nơi sinh code + backfill trong migration) được dùng query/row class của `account`, `category`, `ledger_transaction`, `LedgerSearch.sq`, `LedgerReport.sq` — mọi chỗ khác đi qua repository của `core/ledger` |
| Log không chứa dữ liệu tiền | Lời gọi log không được nhắc `amount`, `note`, `payee`, `query`, `keyword`, `searchText`, `filter`, và nội dung tin ngân hàng `rawText`, `description`, `accountHint`, `balanceAfter*` (B8, AUTO-CAPTURE S1). Payload sync và `TransactionFilter` có `toString()` đã che |

### `BudgetDataRulesTest`

| Luật | Ý nghĩa |
|---|---|
| Bảng budget bị nhốt | Chỉ `core/budget` được dùng `budgetQueries` / row class `Budget` — mọi chỗ khác đi qua `BudgetRepository` (ADR-007 §8) |

### `CaptureDataRulesTest`

| Luật | Ý nghĩa |
|---|---|
| Bảng capture bị nhốt | Chỉ `core/capture` được dùng `captureQueries` / row class `Capture_*` — nháp đi qua `LedgerOccurrenceWriter` |

### `RecurringDataRulesTest`

| Luật | Ý nghĩa |
|---|---|
| Bảng recurring bị nhốt | Chỉ `core/recurring` được dùng `recurringQueries` / row class `Recurring*` — giao dịch của kỳ đi qua `LedgerOccurrenceWriter` (ADR-009 §8) |
| Thông báo không có số tiền | `ReminderNotification(...)` không được mang `amount*` (R15) |

### `DesignSystemRulesTest`

| Luật | Ý nghĩa |
|---|---|
| Thư viện icon bị nhốt | Chỉ `core/designsystem` import `com.composables.icons`; nơi khác dùng `FinanceIcons` |
| Thư viện biểu đồ bị nhốt | Chỉ `core/designsystem` import `com.patrykandpatrick.vico`; nơi khác dùng `DonutChart` / `TrendBarChart` (docs/REPORTS-PLAN.md L3) |
| Feature không viết mã màu | File trong `feature/*` không có `Color(0x…)`; màu lấy từ `MaterialTheme` / `FinanceTheme` |

## Visibility

| Thứ | Visibility |
|---|---|
| Koin module của Gradle module (`authFeatureModule`, `coreNetworkModule`) | `public` — **đúng một cái mỗi module** |
| Use case, domain model, repository interface (domain) | `public` trong feature module |
| `*RepositoryImpl`, remote data source, mapper, `*ViewModel`, `*Screen`, `*Route` | `internal` |
| Class generated từ OpenAPI | `internal` (đã ép bằng `nonPublicApi=true`) |

## Wiring giữa module

- Feature expose điểm vào navigation là **một hàm** `NavGraphBuilder.<feature>NavGraph(...)` nhận callback điều hướng; `composeApp` quyết định đi đâu, feature quyết định khi nào (mẫu `authNavGraph`).
- Destination là `@Serializable data object/class` trong `presentation/navigation` của feature.
- Feature **không** khai báo destination của feature khác. Muốn mở màn của feature khác thì expose ý định (callback hoặc enum kiểu `HomeTarget`), `composeApp` map sang destination thật.
- Tab bottom bar khai báo ở `composeApp/.../navigation/TopLevelDestination.kt`. Chuyển tab bằng `navigateToTopLevel`, mở màn con bằng `navigateSingleTop` (`NavControllerExtensions.kt`). Bottom bar chỉ hiện ở màn là tab.
- Feature chưa có module thì đặt destination + màn tạm ở `composeApp/.../navigation/placeholder/`; tạo feature thật xong thì xoá placeholder tương ứng.
- `composeApp` là nơi duy nhất biết tất cả feature. Composition root là `initKoin()` trong `composeApp/src/commonMain/.../di/KoinInit.kt` — thêm Koin module mới ở đúng đây (Android gọi từ `FinanceApplication`, iOS từ `startKoinIos()`).

## Khi cần phá luật

Không tự sửa `architecture-test`. Nêu vấn đề cho user kèm đề xuất; thay đổi luật kiến trúc là quyết định của họ.
