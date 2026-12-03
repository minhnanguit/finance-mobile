# Rule — Pin hợp đồng API

## Nguyên tắc

`api/openapi.yaml` là **bản copy nguyên văn** hợp đồng của `finance-backend`. `api/VERSION` giữ semver đang pin (hiện `2.5.0` = `info.version` của spec).

**Không bao giờ sửa tay `api/openapi.yaml` trong repo này.** Mọi thay đổi API bắt đầu ở repo backend, rồi mới re-pin ở đây.

## Client sinh ra bị nhốt

- `:core:network:openApiGenerate` sinh Kotlin client (openapi-generator 7.14, generator `kotlin`, library `multiplatform`, kotlinx-serialization) vào `core/network/build/generated/openapi`, package `com.uit.finance.core.network.generated.*`.
- `nonPublicApi=true` ⇒ mọi type generated là `internal`.
- **Chỉ** `core/network/src/commonMain/kotlin/.../api/internal/GeneratedApiAdapters.kt` được import package generated. Konsist chặn phần còn lại của repo.
- Module khác nhìn thấy: `UserApi`, `SyncApi`, `SyncPayloadCodec`, `BudgetPayloadCodec`, `RecurringPayloadCodec` (interface viết tay trong `core/network/api/`) + DTO trong `core/network/api/model/`. Không gì khác.
- Contract 2.0.0 không còn `/auth/*`: login, register, refresh token đều đi thẳng tới Keycloak qua `core/auth`, **không** qua generated client.

## Đừng đụng các cấu hình sau nếu không có lý do rõ ràng

Trong `core/network/build.gradle.kts` đã có comment giải thích; đọc trước khi đổi:

- `typeMappings` map `date-time` → `kotlin.time.Instant` (kotlinx-datetime 0.7+ chuyển Instant vào stdlib).
- `typeMappings` `AnyType` → `JsonElement` + `importMappings` (field `data` tự do của sync): mặc định generator sinh `Map<String, Any>` không serialize được.
- **Không** set `serializationLibrary` — `library=multiplatform` đã ngụ ý kotlinx-serialization; set thêm sẽ sinh `@Serializable` hai lần.
- `enumPropertyNaming=UPPERCASE`, `sourceFolder=src/commonMain/kotlin`.

## Quy ước hợp đồng (phải tuân theo khi gọi API)

| Chủ đề | Quy ước |
|---|---|
| Idempotency | Mọi POST/PUT/PATCH cần header `Idempotency-Key` (UUID). `IdempotencyKeyPlugin` tự gắn — đừng gắn tay |
| Lỗi | RFC 7807 → `ProblemDetails` → `ApiException` → `AppError` |
| Tiền | Integer minor units + ISO-4217, không float |
| Paging | Cursor-based |
| Version | Breaking change ⇒ backend lên major + `/api/v2`; `/v1` còn sống ít nhất 2 release |

## Khi cần API mới chưa có trong spec

Không tự thêm path vào `api/openapi.yaml`. Báo user: cần backend bổ sung endpoint và release contract mới, sau đó dùng skill `update-api-contract` để re-pin.

Sync (contract 2.1.0): `POST /api/v1/sync/push` (≤ 100 op) và `GET /api/v1/sync/pull` (≤ 500/trang). `core/sync` gọi qua `SyncApi`; payload ví/danh mục/giao dịch encode/decode qua `SyncPayloadCodec` (dùng model generated `AccountData`…). Contract 2.2.0 thêm entity `budget`: payload qua `BudgetPayloadCodec` (model generated `BudgetData`), tách riêng để core/ledger không phải biết ngân sách.

Tài khoản (contract 2.3.0, ADR-008): `DELETE /api/v1/me` → `202` + `AccountDeletionStatus`; token phải vừa đăng nhập lại (`OidcAuthenticator.reauthenticate`), không thì `403 identity.reauth_required`. Mọi endpoint có thể trả `403 identity.user_deleted` (validator báo `DeletedAccountSignal`, `UserSession` xoá dữ liệu máy). Pull có thể trả `410 sync.cursor_expired` (`core/sync` reset bản sao rồi tải lại). Mã lỗi gom ở `ApiErrorCodes`.

Trợ lý (contract 2.5.0, ADR-010): `POST /api/v1/assistant/parse-transaction` qua `AssistantApi` — gửi câu nói + danh mục + ví, nhận tối đa 5 giao dịch nháp; `503 assistant.unavailable` khi server chưa có khoá Gemini hoặc Gemini lỗi (app rơi về bộ đọc trên máy); `429 assistant.quota_exceeded` khi hết hạn mức ngày, app báo và khoá AI tới giờ mở lại, **không** tự dùng bộ đọc trên máy; số liệu ở `GET /api/v1/assistant/quota` (`VoiceQuotaRepository`).

Khoản định kỳ (contract 2.4.0, ADR-009): entity `recurring` (`RecurringPayloadCodec`, model `RecurringData` + `RecurrenceRevisionData`) và action `CREATE` (`SyncActionDto.CREATE`, `OutboxAction.CREATE`): server chỉ ghi khi id chưa có, đã có → `CONFLICT sync.already_exists`.
