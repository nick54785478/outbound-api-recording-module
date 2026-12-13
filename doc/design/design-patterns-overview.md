# 專案設計模式應用總覽（Design Patterns Overview）

本文件盤點本模組在實際程式碼中落地的核心 **Design Patterns（設計模式）**，說明每個模式所解決的架構痛點、對應的類別位置、結構關係與設計取捨，作為團隊架構共識與後續擴充的參考指南。

---

## 1. 設計模式全景一覽表

| 編號 | 設計模式 | 分類 | 專案內核心類別 | 解決的核心問題 |
| :---: | :--- | :--- | :--- | :--- |
| 1 | **策略工廠模式** (Strategy + Factory Registry) | 行為 / 建立 | `OutboundApiRequestHandlerFactory`、`OutboundApiResponseHandlerFactory`、`OutboundApiResponseValidatorFactory`、`ApiResponseValidationStrategyFactory`、`ExternalExceptionMapperFactory` | 消除多外部微服務的 `if-else` 分支，達成 $O(1)$ 動態路由與 OCP 零修改擴充。 |
| 2 | **空物件單例模式** (Null Object + Singleton) | 行為 / 建立 | `OutboundApiResponseValidatorFactory.DEFAULT_VALIDATOR` | 未註冊檢核策略時安全放行，消除呼叫端 `null` 檢查並避免重複建立物件。 |
| 3 | **模板方法模式** (Template Method) | 行為 | `AbstractOutboundApiResponseHandlerAdapter`、`AuthServiceApiResponseHandlerAdapter` | 固定標準 DB 結案流程，同時透過 `afterSuccess` / `afterFailure` Hook 保留各微服務客製彈性。 |
| 4 | **適配器與防腐層** (Adapter + ACL) | 結構 | `infra/adapter/*`、`AuthResourceAssembler` | 隔離 OpenFeign、JPA、Jackson、Spring Event 等技術細節與外部廠商 DTO。 |
| 5 | **代理與攔截器** (Proxy / AOP / Interceptor) | 結構 / 行為 | `RecordOutboundApiAspect`、`AuthFeignConfiguration#requestTokenInterceptor`、`ContextHolderClearInterceptor` | 非侵入式橫切處理 API 紀錄、計時、Header 注入與 ThreadLocal 清理。 |
| 6 | **觀察者 / 事件驅動** (Observer / Pub-Sub) | 行為 | `EventPublisherPort`、`SpringEventPublisherAdapter`、`OutboundApiEventHandler` | 透過 `@Async` 非同步發佈/訂閱事件，讓 DB 結案與告警不阻塞主流程。 |
| 7 | **命令模式** (Command / CQRS Intent) | 行為 | `GetJwTokenCommand`、`GetJwTokenFromAuthCommand`、`Record*Command`、`GetPermissionListQuery` | 將業務操作封裝為不可變 Java `record`，區隔 Inbound 與 Outbound 意圖。 |
| 8 | **靜態工廠與建造者** (Static Factory & Builder) | 建立 | `OutboundApiRecord.create(...)`、`OutboundApiRequestInfo.builder()` | 保證實體建立時即處於合法狀態（`PENDING`），並流暢組裝多欄位上下文物件。 |
| 9 | **執行緒上下文** (ThreadLocal Context) | 併發 / 結構 | `ContextHolder` | 在同一請求鏈路中跨層傳遞 HTTP Method / URL / API Path，不污染業務方法簽名。 |

---

## 2. 核心設計模式深度解析

### 2.1 策略工廠模式（Strategy + Factory Registry Pattern）

本模組最核心的擴充引擎。將「依外部微服務切換行為」拆分為 **Strategy（策略介面）** 與 **Factory Registry（啟動期建表、執行期 $O(1)$ 查找）**，徹底消滅 `if (system.equals("AuthService"))` 式的分支判斷。

#### 專案內的兩大變體

1. **Application 層 Pure Java 策略工廠（延遲組裝）**：
   - 類別：`OutboundApiRequestHandlerFactory`、`OutboundApiResponseHandlerFactory`、`OutboundApiResponseValidatorFactory`
   - 特點：工廠本身為純 Java POJO（不標註 `@Component`），由 `config/OutboundApiFactoryConfig` 透過 Spring `@Bean` 注入 `List<Port>`，建構時以 `Collectors.toUnmodifiableMap(Port::supportSystem, Function.identity())` 建立不可變索引表，啟動期即 Fail-Fast 攔截重複註冊。
2. **Infrastructure 層雙層路由與 Fallback 工廠**：
   - **`ApiResponseValidationStrategyFactory`**：以 `system:api`（例如 `AuthService:/api/v1/login`）作為複合 Key，與 Application 層的 `OutboundApiResponseValidatorFactory` 組成 **「系統 → API 路徑」雙層策略路由**。
   - **`ExternalExceptionMapperFactory`**：透過 `supports(system)` 掃描專屬 Mapper（如 `AuthServiceExceptionMapper`），若皆不匹配則由 `DefaultExternalExceptionMapper` 接手作為保底防線。

```mermaid
classDiagram
    class OutboundApiRequestHandlerFactory {
        -Map~String, OutboundApiRequestHandlerPort~ handlerMap
        +getHandler(String system) OutboundApiRequestHandlerPort
    }
    class OutboundApiRequestHandlerPort {
        <<interface>>
        +supportSystem() String
        +resolveRequest(target, method, args) RecordOutboundApiRequestCommand
    }
    class AuthServiceApiRequestHandlerAdapter {
        +supportSystem() String
        +resolveRequest(target, method, args) RecordOutboundApiRequestCommand
    }
    class OrderServiceApiRequestHandlerAdapter {
        +supportSystem() String
        +resolveRequest(target, method, args) RecordOutboundApiRequestCommand
    }

    OutboundApiRequestHandlerFactory o--> OutboundApiRequestHandlerPort : O(1) lookup by system
    OutboundApiRequestHandlerPort <|.. AuthServiceApiRequestHandlerAdapter
    OutboundApiRequestHandlerPort <|.. OrderServiceApiRequestHandlerAdapter
```

> 延伸閱讀：[Outbound Port / Factory / Adapter 架構設計分析](outbound-port-factory-adapter-design.md)

---

### 2.2 空物件單例模式（Null Object + Singleton Pattern）

- **應用位置**：`OutboundApiResponseValidatorFactory.DEFAULT_VALIDATOR`
- **解決痛點**：並非所有外部微服務都需要自訂業務回應檢核。若查無 Validator 時回傳 `null`，所有呼叫端（`OutboundApiRecordApplicationService`、`FeignErrorDecoder`）都必須撰寫防禦性的 `if (validator != null)`。
- **實作設計**：
  - 定義一個不做任何事、直接放行的 `private static final OutboundApiResponseValidatorPort DEFAULT_VALIDATOR` 單例常數。
  - `getValidator(system)` 使用 `validatorMap.getOrDefault(system, DEFAULT_VALIDATOR)`，保證永遠回傳非空物件，同時避免每次查詢重複實例化匿名類造成 GC 壓力。

---

### 2.3 模板方法模式（Template Method Pattern）

- **應用位置**：`AbstractOutboundApiResponseHandlerAdapter` → `AuthServiceApiResponseHandlerAdapter`
- **解決痛點**：本架構要求每個外部微服務獨立客製專屬的 Response Handler Adapter；但大多數微服務的結案流程都包含相同的「查詢 DB → 呼叫 `markSuccess`/`markFailed` → 儲存」。若每個微服務都重寫一次，會產生大量樣板碼。
- **實作設計**：
  - 抽象父類將 `handleSuccess` 與 `handleFailure` 宣告為 `final`，鎖定標準持久化骨架。
  - 暴露 `protected void afterSuccess(record, command)` 與 `protected void afterFailure(record, command)` 兩個空實作 **Hook Methods**，讓個別外部微服務（如 `AuthServiceApiResponseHandlerAdapter`）可按需覆寫，加入 SLA 慢回應警示、Slack 通知或補償機制。

```mermaid
classDiagram
    class AbstractOutboundApiResponseHandlerAdapter {
        <<abstract>>
        +handleSuccess(cmd) final
        +handleFailure(cmd) final
        #afterSuccess(record, cmd) void
        #afterFailure(record, cmd) void
    }
    class AuthServiceApiResponseHandlerAdapter {
        +supportSystem() String
        #afterSuccess(record, cmd) void
        #afterFailure(record, cmd) void
    }
    AbstractOutboundApiResponseHandlerAdapter <|-- AuthServiceApiResponseHandlerAdapter
```

---

### 2.4 適配器與防腐層模式（Adapter + Anti-Corruption Layer）

- **應用位置**：
  - Outbound Adapters：`infra/adapter/*`（全數採 package-private 封裝）
  - Inbound Assembler：`iface/assembler/AuthResourceAssembler`
- **解決痛點**：防止第三方 API 的原生欄位結構（`JwTokenGottenFromAuthData`）、HTTP Client（OpenFeign）、ORM 實體（`OutboundApiRecord`）與框架 API（`ApplicationEventPublisher`、`ObjectMapper`）滲透至應用核心層。
- **實作設計**：
  - 所有基礎設施技術皆透過 `infra/adapter` 轉接為 `application/port/out` 介面。
  - 表現層的 `Resource` 維持純資料載體，透過 `AuthResourceAssembler` 執行表現層與應用層的雙向轉換。

---

### 2.5 代理與攔截器模式（Proxy / AOP / Interceptor Pattern）

本模組在三個不同層級運用攔截機制，將橫切關注點（Cross-Cutting Concerns）與業務邏輯徹底解耦：

| 層級 | 類別 | 攔截機制 | 職責 |
| :--- | :--- | :--- | :--- |
| **業務邊界層** | `RecordOutboundApiAspect` | Spring AOP (`@Around` + `@within(@ExternalApiClient)`) | 自動執行前置紀錄、呼叫計時、後置檢核、例外捕捉與 `ContextHolder.clear()`。 |
| **HTTP 傳輸層** | `AuthFeignConfiguration#requestTokenInterceptor` | OpenFeign `RequestInterceptor` | 攔截外發請求，注入 JWT Header 並將 URL / Method / API Path 寫入 `ContextHolder`。 |
| **Web 請求層** | `ContextHolderClearInterceptor` | Spring MVC `HandlerInterceptor` | 請求完成後二次保障清理 ThreadLocal，防止執行緒池污染。 |

---

### 2.6 觀察者 / 事件驅動模式（Observer / Pub-Sub Pattern）

- **應用位置**：`EventPublisherPort` → `SpringEventPublisherAdapter` → `OutboundApiEventHandler`
- **解決痛點**：若外部 API 呼叫完成後在主執行緒同步更新資料庫或發送告警通知，會增加前台 API 回應延遲，甚至因日誌寫入異常而拖垮主業務。
- **實作設計**：
  - `OutboundApiRecordApplicationService` 僅透過抽象 `EventPublisherPort` 發佈不可變的 `OutboundApiSucceededEvent` / `OutboundApiFailedEvent`。
  - `OutboundApiEventHandler` 透過 `@Async @EventListener` 非同步訂閱事件並回調應用服務完成結案。未來若需跨進程擴展，僅需替換 `EventPublisherPort` 的 Adapter 為 Kafka / RabbitMQ 即可。

---

### 2.7 命令模式（Command Pattern）與靜態工廠 / 建造者模式

- **命令模式（Command / Query Records）**：
  - 全數採用 Java 21 `record`（不可變值載體），並嚴格區分 Inbound（`GetJwTokenCommand`、`GetPermissionListQuery`）與 Outbound（`GetJwTokenFromAuthCommand`、`GetPermissionListFromAuthQuery`），打破內外部意圖直拋的耦合。
- **靜態工廠方法（Static Factory Method）**：
  - `OutboundApiRecord.create(RecordOutboundApiRequestCommand)`：封裝實體建構細節，確保每筆紀錄誕生時即強制初始化為 `PENDING` 狀態與正確時間戳記，避免外部透過 `new` + setter 產生不合法狀態。
- **建造者模式（Builder Pattern）**：
  - `OutboundApiRequestInfo.builder()`：在 `RequestInterceptor` 中以語意化鏈式呼叫組裝多欄位的不可變上下文物件。

---

## 3. 模式協同運作總結

本模組並非孤立地套用單一設計模式，而是讓各模式在一次外部 API 呼叫生命週期中環環相扣：

1. **AOP Proxy** 攔截標註 `@ExternalApiClient` 的 **Adapter**。
2. 透過 **Strategy Factory** 選出該微服務專屬的 Request Handler，組裝 **Command** 並透過 **Static Factory** 建立 `PENDING` 實體。
3. **RequestInterceptor** 透過 **Builder** 建立請求資訊存入 **ThreadLocal Context**。
4. 回應階段透過 **Strategy Factory（雙層路由）** 執行檢核；未註冊時由 **Null Object Singleton** 安全放行。
5. 透過 **Observer（EDA）** 非同步派送事件，最終交由 **Template Method** 基底類完成 DB 結案並觸發個別微服務的客製告警 Hook。
