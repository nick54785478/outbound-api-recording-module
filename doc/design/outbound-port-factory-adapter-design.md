# Outbound Port / Factory / Adapter 架構設計分析文件

本文件針對本模組中 `application/port/out`、`application/factory` 與 `infra/adapter` 三大套件（以及負責組裝的 `config/OutboundApiFactoryConfig`）進行完整的架構解析，闡述其設計理念、設計模式應用、執行期資料流、擴充方式，以及客觀的架構評析與演進建議。

---

## 1. 整體架構定位與設計理念

這三個套件共同構成了本模組在 **Clean Architecture（六角形架構 / Ports & Adapters）** 中的 **出站核心骨架（Outbound Backbone）**，解決了「多外部系統介接」與「業務流程與技術細節解耦」兩大核心問題。

### 1.1 依賴反轉與分層關係

```mermaid
flowchart TB
    subgraph Config["Configuration Layer (Dirtiest Layer - 組裝層)"]
        FactoryCfg["OutboundApiFactoryConfig (@Configuration)"]
    end

    subgraph App["Application Layer (核心應用層 - Pure Java Factory)"]
        AppSvc["OutboundApiRecordApplicationService"]
        subgraph Factories["application/factory"]
            ReqF["OutboundApiRequestHandlerFactory"]
            ResF["OutboundApiResponseHandlerFactory"]
            ValF["OutboundApiResponseValidatorFactory"]
        end
        subgraph Ports["application/port/out"]
            direction LR
            P_Req["OutboundApiRequestHandlerPort"]
            P_Res["OutboundApiResponseHandlerPort"]
            P_Val["OutboundApiResponseValidatorPort"]
            P_Client["AuthServiceClientPort"]
            P_Log["OutboundApiRecordLoggerPort"]
            P_Evt["EventPublisherPort"]
            P_Json["JsonSerializerPort"]
        end
    end

    subgraph Infra["Infrastructure Layer (基礎設施層 - infra/adapter)"]
        A_Req["AuthServiceApiRequestHandlerAdapter"]
        A_Res["AuthServiceApiResponseHandlerAdapter"]
        A_Val["AuthServiceResponseValidatorAdapter"]
        A_Client["AuthServiceClientAdapter (@ExternalApiClient)"]
        A_Log["OutboundApiRecordLoggerAdapter"]
        A_Evt["SpringEventPublisherAdapter"]
        A_Json["JacksonJsonSerializerAdapter"]
    end

    AppSvc --> ReqF
    AppSvc --> ResF
    AppSvc --> ValF
    AppSvc --> P_Log
    AppSvc --> P_Evt
    AppSvc --> P_Json

    ReqF --> P_Req
    ResF --> P_Res
    ValF --> P_Val

    FactoryCfg -. "@Bean 注入 List&lt;Port&gt;" .-> Factories

    A_Req -. implements .-> P_Req
    A_Res -. implements .-> P_Res
    A_Val -. implements .-> P_Val
    A_Client -. implements .-> P_Client
    A_Log -. implements .-> P_Log
    A_Evt -. implements .-> P_Evt
    A_Json -. implements .-> P_Json
```

### 1.2 核心設計原則

| 設計原則 | 具體落實方式 |
| :--- | :--- |
| **依外部微服務獨立客製 (Per-Microservice Customization)** | 凡以 `AuthService*` 命名的介面與實作，皆屬於**針對個別外部微服務（此處以 `AuthService` 為例）所客製化定義的專屬契約與適配器**。每介接一個新的外部微服務，皆應以該微服務為邊界獨立定義專屬的 Client Port（如 `ErpServiceClientPort`）與對應的 Adapters，避免各外部服務耦合於單一泛用介面，確保契約與邏輯可獨立演進。 |
| **依賴反轉原則 (DIP)** | Application 層定義所有 `Port` 介面並僅依賴介面；Infrastructure 層的 `Adapter` 反向實作 `Port`，徹底隔離 JPA、Spring Event、Jackson、OpenFeign 等技術框架。 |
| **開閉原則 (OCP)** | 新增外部微服務（如 `ERP`、`PAYMENT`）時，只需新增該微服務專屬的 `Port` 與 `Adapter` Bean，Spring 會自動收集策略型實作至 `List<Port>` 並註冊進 Factory，**無須修改既有的 Application Service 與 Factory 程式碼**。 |
| **Pure Java 與延遲組裝 (Deferred Wiring)** | `application/factory` 下的三個 Factory 完全不標註 `@Component` / `@Service`，而是透過 `config/OutboundApiFactoryConfig` 以 `@Bean` 裝配，避免 Spring 框架註解侵入核心層，同時大幅簡化單元測試。 |
| **最小暴露原則 (Package-Private Encapsulation)** | 多數 Adapter（如 `AuthServiceClientAdapter`、`SpringEventPublisherAdapter`）採用 package-private 宣告，強制外層只能透過 `Port` 介面互動，杜絕誤耦合具體實作類。 |

---

## 2. 三大套件職責與類別清冊

### 2.1 `application/port/out` — 應用層出站契約（Ports）

依照架構角色與擴充維度，7 個 Outbound Port 可清晰劃分為三大類別：

#### A. 個別外部微服務專屬業務 Port（Per-Microservice Client Port）
> [!IMPORTANT]
> 本類別介面**以個別外部微服務為邊界獨立客製定義**（本專案以 `AuthService` 作為示範實作）。每對接一個外部微服務，皆應為其定義專屬的 `<Microservice>ClientPort` 及專屬的 Outbound Command / Query / Result，嚴禁多個外部微服務混用同一個 Client Port，以維持清晰的防腐邊界（Bounded Context）。

| Port 介面 | 所屬外部微服務 | 核心方法 | 職責說明 |
| :--- | :--- | :--- | :--- |
| `AuthServiceClientPort` | `AuthService`（範例） | `getJwToken(cmd)` / `getPermissionList(query)` | `AuthService` 專屬業務出站合約：以專屬 Outbound Command/Query 與 Result DTO 隔離外部認證微服務。 |

#### B. 策略型多實作 Port（Multi-Implementation Strategy Ports）
此類 Port 定義跨微服務的標準生命週期掛鉤，皆透過 `String supportSystem()` 宣告所屬外部微服務代碼，供對應 Factory 建立 $O(1)$ 索引並路由至**各外部微服務客製的 Adapter 實作**：

| Port 介面 | 核心方法 | 職責說明 |
| :--- | :--- | :--- |
| `OutboundApiRequestHandlerPort` | `resolveRequest(target, method, args)` | 請求前階段：依個別外部微服務特性解析攔截到的方法呼叫，組裝為 `RecordOutboundApiRequestCommand`。 |
| `OutboundApiResponseHandlerPort` | `handleSuccess(cmd)` / `handleFailure(cmd)` | 回應後階段（EDA 消費端）：依個別外部微服務策略更新 API 呼叫紀錄狀態或執行客製化副作用。 |
| `OutboundApiResponseValidatorPort` | `validate(response, context)` | 回應檢核階段：對個別外部微服務回傳結果執行專屬的業務邏輯驗證，失敗時拋出例外。 |

#### C. 模組共用基礎設施 Port（Shared Infrastructure Ports）
此類 Port 為整個模組共用的底層技術能力抽象，不隨外部微服務數量增加而新增：

| Port 介面 | 核心方法 | 職責說明 |
| :--- | :--- | :--- |
| `OutboundApiRecordLoggerPort` | `save(RecordOutboundApiRequestCommand)` | 持久化能力：寫入初始 `PENDING` 狀態的 API 呼叫紀錄，回傳主鍵 `Long recordId`。 |
| `EventPublisherPort` | `publish(BaseEvent)` | 事件發佈能力：隔離 Spring `ApplicationEventPublisher`，未來可無痛替換為 Kafka / RabbitMQ。 |
| `JsonSerializerPort` | `serialize(Object)` | 序列化能力：隔離底層 Jackson 實作細節。 |

---

### 2.2 `application/factory` — 策略路由工廠（Factories）

三個 Factory 皆採用 **Registry + Strategy Pattern**，於啟動期將注入的 `List<Port>` 轉換為 `Map<String, Port>`，達到執行期 $O(1)$ 查找效能。但在「重複 Key 處理」與「查無策略行為」上，依據業務語意採取了不同的設計策略：

| Factory 類別 | 管理目標 Port | 索引建立方式 | 查無對應 `system` 之行為 | 設計語意 |
| :--- | :--- | :--- | :--- | :--- |
| `OutboundApiRequestHandlerFactory` | `OutboundApiRequestHandlerPort` | `Collectors.toUnmodifiableMap`（重複 Key 啟動即失敗） | 拋出 `IllegalStateException` (**Fail-Fast**) | 缺少請求解析器無法建立稽核紀錄，屬不可恢復之系統配置錯誤。 |
| `OutboundApiResponseHandlerFactory` | `OutboundApiResponseHandlerPort` | `Collectors.toUnmodifiableMap`（重複 Key 啟動即失敗） | 拋出 `IllegalStateException` (**Fail-Fast**) | 缺少回應處理器將導致 `PENDING` 紀錄永遠無法結案，屬系統配置錯誤。 |
| `OutboundApiResponseValidatorFactory` | `OutboundApiResponseValidatorPort` | `Collectors.toUnmodifiableMap`（重複 Key 啟動即 Fail-Fast） | 回傳 `DEFAULT_VALIDATOR` 共用單例預設放行 (**Null Object Singleton**) | 並非每個外部系統都需要客製化業務回應檢核，未註冊時安全放行且避免重複實例化。 |

---

### 2.3 `infra/adapter` — 基礎設施適配器匯聚點（Adapters）

依據 `AGENTS.md` 規範，`infra/adapter` 作為所有基礎設施模組（`persistence/`、`outbound/`、`util/`、Spring Framework）的**唯一對外出口與防腐層（ACL）**。

此套件內的 Adapter 同樣明確區分為 **「個別外部微服務專屬客製實作（如 `AuthService*`）」** 與 **「模組共用基礎設施實作」**：

#### A. 個別外部微服務專屬客製 Adapters（以 `AuthService` 為例）
> 每新增一個外部微服務（如 `OrderService`、`PaymentService`），皆比照 `AuthService*` 命名與結構，針對該微服務客製對應的 Client、RequestHandler、ResponseHandler 與 ResponseValidator 實作。

| Adapter 類別 | 實作 Port | 修飾詞 | 委派之底層基礎設施 | 客製化角色 |
| :--- | :--- | :--- | :--- | :--- |
| `AuthServiceClientAdapter` | `AuthServiceClientPort` | package-private | `AuthFeignClient` | 標註 `@ExternalApiClient(system = "AuthService")`，作為 AOP 切入點與 `AuthService` 專屬 ACL DTO 轉換。 |
| `AuthServiceApiRequestHandlerAdapter` | `OutboundApiRequestHandlerPort` | package-private | `OutboundApiRequestResolver` | `AuthService` 專屬請求解析實作（`supportSystem() = "AuthService"`），可依該微服務特性客製化組裝請求紀錄。 |
| `AuthServiceApiResponseHandlerAdapter` | `OutboundApiResponseHandlerPort` | package-private | `AbstractOutboundApiResponseHandlerAdapter` → `OutboundApiRecordRepository` | `AuthService` 專屬回應處理實作（`supportSystem() = "AuthService"`），繼承抽象基底類複用標準結案流程，可按需覆寫 `afterSuccess` / `afterFailure` Hook。 |
| `AuthServiceResponseValidatorAdapter` | `OutboundApiResponseValidatorPort` | package-private | `ApiResponseValidationStrategyFactory` | `AuthService` 專屬**雙層路由橋接器**：將第一層 `AuthService` 路由進一步細分為第二層 `(system, api)` 業務檢核策略。 |

#### B. 模組共用基礎設施 Adapters（跨微服務共用）

| Adapter 類別 | 實作 Port | 修飾詞 | 委派之底層基礎設施 | 特殊角色 |
| :--- | :--- | :--- | :--- | :--- |
| `OutboundApiRecordLoggerAdapter` | `OutboundApiRecordLoggerPort` | package-private | `OutboundApiRecordRepository` | 呼叫 `OutboundApiRecord.create(command)` 並持久化初始紀錄。 |
| `SpringEventPublisherAdapter` | `EventPublisherPort` | package-private | `ApplicationEventPublisher` | Spring 事件匯流排適配。 |
| `JacksonJsonSerializerAdapter` | `JsonSerializerPort` | package-private | `JsonParseUtil` | Jackson JSON 序列化適配。 |

---

## 3. 核心設計模式與互動流程

### 3.1 雙層策略路由架構（Two-Level Strategy Routing）

在回應驗證（Validation）流程中，本模組設計了極具彈性的**雙層路由機制**，兼顧了「架構分層純淨度」與「API 顆粒度擴充性」：

```mermaid
flowchart LR
    Caller["OutboundApiRecordApplicationService / FeignErrorDecoder"]
    L1["Level 1: OutboundApiResponseValidatorFactory\n(Application Layer - 依 system 路由)"]
    Adapter["AuthServiceResponseValidatorAdapter\n(Infra Layer - 橋接 Adapter)"]
    L2["Level 2: ApiResponseValidationStrategyFactory\n(Infra Layer - 依 system:api 路由)"]
    S1["AuthServiceLoginValidationStrategy\n(/api/v1/login)"]
    S2["其他 API ValidationStrategy\n(Optional: 未註冊則放行)"]

    Caller -- "getValidator('AuthService')" --> L1
    L1 -- "O(1) Map Lookup" --> Adapter
    Adapter -- "get('AuthService', context.api())" --> L2
    L2 -- "O(1) Map Lookup" --> S1
    L2 -. "Optional.empty()" .-> S2
```

- **第一層（Application Layer）**：以「外部系統（`system`）」為單位分派，Application 層無須知道該系統底下有哪些具體 API Path。
- **第二層（Infrastructure Layer）**：由各系統專屬的 `ResponseValidatorAdapter` 內部委派給 `ApiResponseValidationStrategyFactory`，再依 `(system, api)` 精準匹配單一 API 的業務檢核規則。

---

### 3.2 端對端執行生命週期（End-to-End Lifecycle）

以下時序圖展示這三個套件如何在一次外部 API 呼叫中協同運作：

```mermaid
sequenceDiagram
    autonumber
    participant Aspect as RecordOutboundApiAspect (iface)
    participant AppSvc as OutboundApiRecordApplicationService
    participant ReqF as RequestHandlerFactory
    participant ReqA as AuthServiceApiRequestHandlerAdapter
    participant LogA as OutboundApiRecordLoggerAdapter
    participant ClientA as AuthServiceClientAdapter (ACL)
    participant ValF as ResponseValidatorFactory
    participant ValA as AuthServiceResponseValidatorAdapter
    participant EvtA as SpringEventPublisherAdapter
    participant EvtH as OutboundApiEventHandler (iface/Async)
    participant ResF as ResponseHandlerFactory
    participant ResA as AuthServiceApiResponseHandlerAdapter

    Note over Aspect,ClientA: 階段一：呼叫前紀錄 (Pre-Execution)
    Aspect->>AppSvc: preExecutingOutboundApi(system, target, method, args)
    AppSvc->>ReqF: getHandler("AuthService")
    ReqF-->>AppSvc: AuthServiceApiRequestHandlerAdapter
    AppSvc->>ReqA: resolveRequest(target, method, args)
    ReqA-->>AppSvc: RecordOutboundApiRequestCommand
    AppSvc->>LogA: save(command)
    LogA-->>AppSvc: recordId (狀態: PENDING)

    Note over Aspect,ClientA: 階段二：實際外部呼叫 (Execution)
    Aspect->>ClientA: joinPoint.proceed()
    ClientA-->>Aspect: JwTokenGottenResult (ACL 轉換完成)

    Note over Aspect,EvtA: 階段三：回應驗證與事件發佈 (Post-Execution)
    Aspect->>AppSvc: afterExecutingOutboundApi(system, proceed, recordId, durationMs)
    AppSvc->>ValF: getValidator("AuthService")
    ValF-->>AppSvc: AuthServiceResponseValidatorAdapter
    AppSvc->>ValA: validate(proceed, feignContext)
    AppSvc->>EvtA: publish(OutboundApiSucceededEvent)

    Note over EvtH,ResA: 階段四：非同步結案更新 (Async EDA)
    EvtA--)EvtH: @Async @EventListener onSucceeded(event)
    EvtH->>AppSvc: handleOutboundApiSucceeded("AuthService", command)
    AppSvc->>ResF: getHandler("AuthService")
    ResF-->>AppSvc: AuthServiceApiResponseHandlerAdapter
    AppSvc->>ResA: handleSuccess(RecordSuccessOutboundApiCommand)
```

---

## 4. 新增個別外部微服務擴充檢核表（Per-Microservice Extension Checklist）

本架構的核心設計目標是**針對每一個外部微服務獨立客製其介面與實作**，確保各外部系統的呼叫契約、請求解析、回應檢核與事件結案彼此完全隔離。

當系統需要對接新的外部微服務（例如 `ErpService`，對應專案內既有 `AuthService*` 範例）時，可達成「零修改核心層」，僅需為該微服務客製以下元件：

1. **客製該微服務專屬業務 Port (`application/port/out/`)**：
   - 新增 `ErpServiceClientPort`（對照 `AuthServiceClientPort`），定義該微服務專屬的 Outbound Command / Query / Result 合約。
2. **客製該微服務專屬 Client Adapter (`infra/adapter/`)**：
   - 新增 `ErpServiceClientAdapter implements ErpServiceClientPort`（對照 `AuthServiceClientAdapter`），標註 `@Component` 與 `@ExternalApiClient(system = "ErpService")`，封裝底層 Feign / HTTP Client 並執行 ACL 資料轉換。
3. **客製該微服務專屬生命週期策略 Adapters (`infra/adapter/`)**：
   - **必填**：新增 `ErpServiceApiRequestHandlerAdapter implements OutboundApiRequestHandlerPort`（`supportSystem()` 回傳 `"ErpService"`），定義該微服務專屬的請求解析邏輯。
   - **必填**：新增 `ErpServiceApiResponseHandlerAdapter implements OutboundApiResponseHandlerPort`（`supportSystem()` 回傳 `"ErpService"`），定義該微服務專屬的成功/失敗回應處理與副作用。
   - **選填**：若該微服務有專屬的業務錯誤碼或回應結構檢核需求，新增 `ErpServiceResponseValidatorAdapter implements OutboundApiResponseValidatorPort`（若未新增，將自動由 `OutboundApiResponseValidatorFactory` 的預設放行策略接管）。
4. **自動裝配**：
   - 無須修改 `OutboundApiFactoryConfig` 或任何 Factory，Spring 啟動時會自動將新微服務的策略 Adapters 注入對應 `List<Port>` 完成註冊。

---

## 5. 已落地之架構優化紀錄（Applied Architecture Refinements）

針對初期架構評析所發現的 5 項細節，皆已完成重構落地：

1. **`OutboundApiResponseValidatorFactory` 單例化與 Fail-Fast 防護**：
   - 已將預設放行驗證器抽取為 `private static final DEFAULT_VALIDATOR` 單例常數，消除每次查詢皆重複建立匿名類的 GC 開銷。
   - 已改用 `Collectors.toUnmodifiableMap`，與其餘兩個 Factory 一致在啟動期即 Fail-Fast 攔截重複註冊。
2. **Factory 方法命名與例外訊息一致化**：
   - 已將 `OutboundApiResponseValidatorFactory` 查詢方法統一更名為 `getValidator(String system)`，與 `getHandler(String system)` 風格一致。
   - 已修正 `OutboundApiResponseHandlerFactory` 例外訊息為 `"No OutboundApiResponseHandler for system: "`。
3. **個別微服務客製實作與共通結案邏輯平衡（Template Method）**：
   - 新增 `AbstractOutboundApiResponseHandlerAdapter` 封裝共通的 DB 結案流程，並提供 `afterSuccess` / `afterFailure` Hook 供個別外部微服務（如 `AuthServiceApiResponseHandlerAdapter`）按需覆寫客製邏輯。
4. **Adapter 類別存取修飾詞收斂**：
   - 已將 `JacksonJsonSerializerAdapter` 與 `OutboundApiRecordLoggerAdapter` 調整為 package-private，全數 `infra/adapter` 實作皆嚴格封裝於套件內部，強制外部僅透過 Port 介面存取。
5. **事件監聽器依賴邊界收斂**：
   - `OutboundApiEventHandler`（`iface/event`）不再直接依賴 `OutboundApiResponseHandlerFactory`，改透過 `OutboundApiRecordApplicationService#handleOutboundApiSucceeded` / `handleOutboundApiFailed` 統一調度。
