# 外部微服務日誌器監控配置指南（以 AuthService 為範例）

本文件以專案內建的 **`AuthService`** 為完整示範範例，說明如何為一個外部微服務（External Microservice）配置完整的 **API 呼叫日誌記錄（Recording）、效能耗時監控（SLA Duration）、業務異常偵測（Validation）與非同步告警擴充（EDA Hook）**。

---

## 1. 日誌監控全鏈路概覽

當業務層呼叫 `AuthServiceClientPort` 時，本模組透過 **AOP + ThreadLocal Context + Strategy Factory + EDA 非同步事件**，在不侵入任何業務程式碼的前提下，自動完成四階段監控記錄：

```mermaid
flowchart TB
    A["1. 呼叫 AuthServiceClientAdapter\n(@ExternalApiClient(system = 'AuthService'))"]
    B["2. RecordOutboundApiAspect 攔截\n呼叫 preExecutingOutboundApi()"]
    C["3. AuthServiceApiRequestHandlerAdapter\n解析參數 → 寫入 DB (狀態: PENDING)"]
    D["4. AuthFeignClient 發送請求\nRequestInterceptor 寫入 ContextHolder\n+ Feign Logger.Level.FULL 輸出 HTTP 日誌"]
    E{"5. 回應與檢核\nFeignErrorDecoder +\nAuthServiceResponseValidatorAdapter"}
    F["6a. 成功路徑\n發佈 OutboundApiSucceededEvent\n(含 durationMs, responseBody)"]
    G["6b. 失敗路徑\n發佈 OutboundApiFailedEvent\n(含 durationMs, errorMessage)"]
    H["7. OutboundApiEventHandler (@Async)\n→ OutboundApiRecordApplicationService\n→ AuthServiceApiResponseHandlerAdapter\n更新 DB (SUCCESS / FAILED) + 執行監控 Hook"]

    A --> B --> C --> D --> E
    E -- "HTTP 2xx 且業務檢核通過" --> F --> H
    E -- "HTTP 4xx/5xx 或業務檢核失敗" --> G --> H
```

---

## 2. 逐步配置指南（以 `AuthService` 為範本）

### 步驟 1：配置環境參數與日誌等級（`application.properties`）

在 [application.properties](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/resources/application.properties) 中設定外部微服務端點、認證資訊與 SLF4J / Feign 輸出等級：

```properties
# 1. AuthService 連線與憑證設定
auth.service.endpoint=http://localhost:8088
auth.service.endpoint.jwt.token=<YOUR_JWT_TOKEN>
auth.service.client-id=<CLIENT_ID>
auth.service.client-secret=<CLIENT_SECRET>

# 2. 日誌輸出等級（Feign FULL 日誌需開啟 DEBUG 等級才會輸出）
logging.level.com.example.demo=DEBUG
logging.level.feign.Logger=DEBUG
```

> [!TIP]
> 若只需針對特定 Feign Client 開啟傳輸層完整日誌（避免其他 Client 產生過多 Log），可精準指定類別路徑：
> `logging.level.com.example.demo.infra.outbound.feign.client.AuthFeignClient=DEBUG`

---

### 步驟 2：定義專屬業務出站 Port（`application/port/out`）

為 `AuthService` 定義專屬的業務合約 [AuthServiceClientPort.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/application/port/out/AuthServiceClientPort.java)，隔離外部微服務介面與應用層核心邏輯：

```java
public interface AuthServiceClientPort {
    JwTokenGottenResult getJwToken(GetJwTokenFromAuthCommand command);
    PermissionGottenResult getPermissionList(GetPermissionListFromAuthQuery query);
}
```

---

### 步驟 3：配置 Feign Client 與上下文攔截器（`config` & `infra/outbound/feign`）

監控日誌需要記錄實際發送的 **HTTP Method、完整 URL 與 API Path**，這些資訊由 [AuthFeignConfiguration.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/config/AuthFeignConfiguration.java) 中的 `RequestInterceptor` 於請求發送前注入至 `ContextHolder`（ThreadLocal）：

```java
@Slf4j
@Configuration
public class AuthFeignConfiguration {

    @Value("${auth.service.endpoint}")
    private String endpoint;

    @Value("${auth.service.endpoint.jwt.token}")
    private String token;

    @Bean
    public RequestInterceptor requestTokenInterceptor() {
        return requestTemplate -> {
            String method = requestTemplate.method(); // GET / POST / ...
            String url = requestTemplate.url();       // 相對路徑，例如 /api/v1/login

            // 1. 建立對外 API 呼叫上下文（供後續日誌紀錄、Validator 與 ErrorDecoder 使用）
            OutboundApiRequestInfo context = OutboundApiRequestInfo.builder()
                    .system("AuthService")
                    .httpMethod(method)
                    .url(String.format("%s%s", endpoint, url))
                    .api(url)
                    .build();

            log.info("Outbound AuthService API Context: {}, Method:{}, Url:{}", context, method, url);

            // 2. 存入 ThreadLocal（將於 AOP finally 區塊自動清除，避免記憶體洩漏）
            ContextHolder.setFeignContext(context);

            // 3. 注入授權 Header
            requestTemplate.header(JwtConstants.JWT_HEADER.getValue(),
                    JwtConstants.JWT_PREFIX.getValue() + token);
        };
    }

    // 開啟 OpenFeign 完整傳輸日誌（記錄 Headers、Request/Response Body 與耗時）
    @Bean
    public Logger.Level authFeignLoggerLevel() {
        return Logger.Level.FULL;
    }
}
```

並於 [AuthFeignClient.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/outbound/feign/client/AuthFeignClient.java) 綁定此組態：

```java
@FeignClient(
    value = "AuthFeignClient",
    url = "${auth.service.endpoint}",
    configuration = AuthFeignConfiguration.class
)
public interface AuthFeignClient {
    @PostMapping(value = "/api/v1/login")
    JwTokenGottenFromAuthData getJwToken(@RequestBody GetJwTokenFromAuthCommand command);

    @GetMapping(value = "/api/v1/auth/permissions")
    PermissionGottenFromAuthData getPermissionList(@RequestParam String username);
}
```

---

### 步驟 4：掛載 AOP 自動監控切入點（`@ExternalApiClient`）

在 [AuthServiceClientAdapter.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/adapter/AuthServiceClientAdapter.java) 類別上標註 `@ExternalApiClient(system = "AuthService")`：

```java
@Component
@AllArgsConstructor
@ExternalApiClient(system = "AuthService")
class AuthServiceClientAdapter implements AuthServiceClientPort {

    private final AuthFeignClient client;

    @Override
    public JwTokenGottenResult getJwToken(GetJwTokenFromAuthCommand command) {
        JwTokenGottenFromAuthData data = client.getJwToken(command);
        return data != null ? new JwTokenGottenResult(data.getToken()) : null;
    }
}
```

標註後，[RecordOutboundApiAspect.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/iface/aspect/RecordOutboundApiAspect.java) 會自動攔截該類別所有方法並執行：
1. **呼叫前**：建立初始 `PENDING` 紀錄並取得 `recordId`。
2. **計時監控**：記錄 `startTime`，於呼叫完成或拋出例外時精準計算 `durationMs`（毫秒）。
3. **呼叫後 / 例外**：觸發業務回應檢核並發佈成功或失敗領域事件。
4. **資源清理**：於 `finally` 區塊執行 `ContextHolder.clear()` 防止執行緒池污染。

> [!WARNING]
> `@ExternalApiClient` **必須標註在 Adapter 實作類**（而非 Port 介面或 FeignClient 介面），且 `system` 值必須與後續所有策略實作完全一致。

---

### 步驟 5：配置請求解析與回應結案日誌器（Request & Response Handler Adapters）

#### 5.1 請求前解析器 — `AuthServiceApiRequestHandlerAdapter`
實作 `OutboundApiRequestHandlerPort`（[AuthServiceApiRequestHandlerAdapter.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/adapter/AuthServiceApiRequestHandlerAdapter.java)），預設委派給 [OutboundApiRequestResolver.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/outbound/resolver/OutboundApiRequestResolver.java)：
- 自動序列化請求參數為 JSON，超過 `3000` 字元自動截斷並附加 `...(truncated)`，避免超大 Payload 拖垮資料庫。
- 若 `AuthService` 含有機敏欄位（如 `password`、`clientSecret`）需要**遮罩脫敏**，可在此 Adapter 內客製覆寫解析邏輯，不影響其他微服務。

```java
@Component
@AllArgsConstructor
class AuthServiceApiRequestHandlerAdapter implements OutboundApiRequestHandlerPort {

    private final OutboundApiRequestResolver resolver;

    @Override
    public String supportSystem() {
        return "AuthService";
    }

    @Override
    public RecordOutboundApiRequestCommand resolveRequest(Object target, Method method, Object[] args) {
        return resolver.resolveRequest(target, method, args);
    }
}
```

#### 5.2 回應後結案與監控告警器 — `AuthServiceApiResponseHandlerAdapter`
繼承 [AbstractOutboundApiResponseHandlerAdapter.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/adapter/AbstractOutboundApiResponseHandlerAdapter.java)，即可自動複用標準 DB 結案流程（寫入 `SUCCESS` / `FAILED`、`response_body`、`error_message`、`duration_ms`）。

若需要針對 `AuthService` 加上**專屬監控告警（如 SLA 超時警示、失敗即時通知 Slack / Prometheus Metrics）**，只需覆寫 `afterSuccess` / `afterFailure` Hook 即可：

```java
@Slf4j
@Component
class AuthServiceApiResponseHandlerAdapter extends AbstractOutboundApiResponseHandlerAdapter {

    private static final long SLA_THRESHOLD_MS = 2000L;

    AuthServiceApiResponseHandlerAdapter(OutboundApiRecordRepository outboundApiRecordRepository) {
        super(outboundApiRecordRepository);
    }

    @Override
    public String supportSystem() {
        return "AuthService";
    }

    // 選填：客製成功後監控 Hook（例如 SLA 慢回應告警）
    @Override
    protected void afterSuccess(OutboundApiRecord record, RecordSuccessOutboundApiCommand command) {
        if (command.durationMs() != null && command.durationMs() > SLA_THRESHOLD_MS) {
            log.warn("[SLA Alert] AuthService API 耗時過長: api={}, durationMs={}ms",
                    command.apiPath(), command.durationMs());
        }
    }

    // 選填：客製失敗後監控 Hook（例如發送告警或計數錯誤指標）
    @Override
    protected void afterFailure(OutboundApiRecord record, RecordFailedOutboundApiCommand command) {
        log.error("[Failure Alert] AuthService API 呼叫失敗: recordId={}, api={}, error={}",
                command.savedId(), command.apiPath(), command.errorMessage());
    }
}
```

---

### 步驟 6：配置業務層級回應檢核與例外映射（防止假性成功）

許多微服務在業務失敗時仍會回傳 `HTTP 200 OK`。為了避免這類失敗被錯誤記錄為 `SUCCESS`，需配置以下三個元件：

1. **系統層級驗證橋接器** — [AuthServiceResponseValidatorAdapter.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/adapter/AuthServiceResponseValidatorAdapter.java)：
   - `supportSystem()` 回傳 `"AuthService"`，內部依 `(system, context.api())` 路由至單一 API 策略。
2. **單一 API 業務檢核策略** — [AuthServiceLoginValidationStrategy.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/outbound/validation/strategy/auth/AuthServiceLoginValidationStrategy.java)：
   - 針對 `/api/v1/login` 檢查回傳之 `token` 是否為空；若為空則拋出 `OutboundClientException`，觸發失敗事件並將日誌結案為 `FAILED`。
3. **專屬例外轉換器** — [AuthServiceExceptionMapper.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/infra/outbound/exception/mapper/impl/AuthServiceExceptionMapper.java)：
   - `supports("AuthService")` 回傳 `true`，將外部錯誤回應統一映射為 `OutboundClientException`（繼承自 `ExternalServiceException`）。

---

### 步驟 7：確認非同步事件寫入已啟用（`AsyncConfiguration`）

[OutboundApiEventHandler.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/iface/event/OutboundApiEventHandler.java) 的 `onSucceeded` 與 `handleFailed` 皆標註 `@Async`，確保寫入回應結果與執行監控告警不會阻塞業務主執行緒。

請確認 [AsyncConfiguration.java](file:///d:/桌面/ModuleWorkSpace/outbound-api-recording-module/src/main/java/com/example/demo/config/AsyncConfiguration.java) 已啟用 `@EnableAsync`（正式環境建議於此自訂 `ThreadPoolTaskExecutor`，避免使用預設無界執行緒池）。

---

## 3. 識別碼對齊檢核表（System & API Alignment Checklist）

配置新外部微服務監控時，最常見的失效原因是 **`system` 名稱或 `api` 路徑拼寫不一致**。請務必核對以下 6 處設定完全一致：

| 元件 | 設定位置 | `AuthService` 範例值 | 不一致時的影響 |
| :--- | :--- | :--- | :--- |
| **Client Adapter** | `@ExternalApiClient(system = ...)` | `"AuthService"` | AOP 切面傳入錯誤的 `system`，導致查無 Handler 拋出 `IllegalStateException`。 |
| **Feign Interceptor** | `OutboundApiRequestInfo.builder().system(...)` | `"AuthService"` | `FeignErrorDecoder` 無法匹配對應系統的 Validator。 |
| **Request Handler** | `supportSystem()` | `"AuthService"` | 啟動或呼叫前找不到 Request Handler，拋出 `IllegalStateException`。 |
| **Response Handler** | `supportSystem()` | `"AuthService"` | 非同步事件無法更新 DB 結案狀態，紀錄永久停留在 `PENDING`。 |
| **Response Validator** | `supportSystem()` | `"AuthService"` | 靜默退回 `DEFAULT_VALIDATOR` 放行，業務檢核不會生效。 |
| **Validation Strategy** | `system()` + `api()` | `"AuthService"` + `"/api/v1/login"` | 該 API 無法命中專屬檢核策略（需與 Feign `@PostMapping` / `@GetMapping` 路徑一致）。 |

---

## 4. 監控資料查詢與維運分析（SQL 範例）

所有監控日誌皆持久化於 `outbound_api_record` 資料表，並已針對 `system + status`（`idx_outbound_system_status`）與 `created_at`（`idx_outbound_created_at`）建立複合索引，可直接用於維運排查與 SLA 分析：

### 4.1 查詢最近失敗的 `AuthService` 呼叫紀錄
```sql
SELECT id, method, http_method, url, duration_ms, error_message, created_at
FROM outbound_api_record
WHERE system = 'AuthService'
  AND status = 'FAILED'
ORDER BY created_at DESC
LIMIT 50;
```

### 4.2 排查卡在 `PENDING` 狀態的異常呼叫（例如非同步任務遺失或主機重啟）
```sql
SELECT id, method, request_body, created_at
FROM outbound_api_record
WHERE system = 'AuthService'
  AND status = 'PENDING'
  AND created_at < CURRENT_TIMESTAMP - INTERVAL '5' MINUTE;
```

### 4.3 統計 `AuthService` 各方法成功率與平均 / 最大耗時（SLA 監控）
```sql
SELECT
    method,
    COUNT(*) AS total_calls,
    SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END) AS success_calls,
    SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) AS failed_calls,
    AVG(duration_ms) AS avg_duration_ms,
    MAX(duration_ms) AS max_duration_ms
FROM outbound_api_record
WHERE system = 'AuthService'
  AND created_at >= CURRENT_DATE
GROUP BY method;
```
