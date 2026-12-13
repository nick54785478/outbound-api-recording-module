# Outbound API Recording & Validation Module
### 外部服務呼叫「自動行車記錄器」與異常監控模組

[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.9-green.svg)](https://spring.io/projects/spring-boot)
[![Spring Cloud OpenFeign](https://img.shields.io/badge/Spring%20Cloud-2025.0.1-blue.svg)](https://spring.io/projects/spring-cloud-openfeign)
[![Architecture](https://img.shields.io/badge/Architecture-Clean%20%2F%20Hexagonal%20%2B%20EDA-purple.svg)]()
[![API Docs](https://img.shields.io/badge/API%20Docs-SpringDoc%20OpenAPI-informational.svg)](http://localhost:8080/swagger-ui.html)

本模組就像是系統對外的 **「連線行車記錄器 ＋ 自動品管員」**。只要系統呼叫任何外部微服務（如認證、金流、ERP），本模組就會**自動留存請求與回應紀錄、計算耗時、檢查內容是否真的成功，並在背景完成結案與告警**，全程不影響使用者操作速度。

---

## 核心價值

| 常見困擾 | 本模組解法 |
| :--- | :--- |
| **外部異常難以追查，雙方各執一詞** | 自動將每次請求、回應、耗時與錯誤存入資料庫，保留完整稽核軌跡。 |
| **對方回傳「連線成功」，內容其實交易失敗** | 支援針對各外部服務客製業務檢查規則，主動抓出假性成功並標記失敗。 |
| **寫日誌、發告警拖慢前台回應速度** | 採非同步事件驅動（EDA），紀錄結案與告警全在背景執行。 |
| **每串接一家新服務都要重寫監控程式** | 依外部微服務獨立客製介面與實作，新增服務無須改動核心模組。 |

---

## 運作流程

```mermaid
flowchart LR
    Call["1. 呼叫外部服務\n(Client Port)"]
    Pre["2. 自動攔截建檔\n寫入 PENDING 並計時"]
    Exec["3. 送出外部請求\n(OpenFeign)"]
    Val{"4. 連線與業務\n檢核是否通過?"}
    Succ["5a. 發佈成功事件"]
    Fail["5b. 發佈失敗事件"]
    Async["6. 背景結案 (@Async)\n更新 SUCCESS / FAILED\n+ 觸發監控告警 Hook"]

    Call --> Pre --> Exec --> Val
    Val -- "通過" --> Succ --> Async
    Val -- "異常或檢核失敗" --> Fail --> Async
```

---

## 技術堆疊與框架

| 類別 | 技術 / 框架 | 版本 | 核心用途 |
| :--- | :--- | :--- | :--- |
| **語言與核心** | Java / Spring Boot | 21 / 3.5.9 | Record 純資料載體、DI 容器與自動裝配。 |
| **Web / AOP / EDA** | Spring MVC / AOP / ApplicationEvent (`@Async`) | 隨 Boot 管理 | REST API、全域例外攔截、`@ExternalApiClient` 切面與非同步事件結案。 |
| **外部服務通訊** | Spring Cloud OpenFeign / Apache HttpClient | 2025.0.1 | 宣告式 HTTP Client、PATCH/SSL 支援、攔截器與錯誤解碼器。 |
| **資料持久化** | Spring Data JPA / Hibernate / H2 | 隨 Boot 管理 | `outbound_api_record` 稽核紀錄表、樂觀鎖與本機測試資料庫。 |
| **序列化與文件** | Jackson / SpringDoc OpenAPI | 隨 Boot / 2.8.5 | JSON 序列化紀錄與互動式 Swagger UI。 |
| **開發與測試** | Lombok / JUnit 5 / Mockito / Maven Wrapper | 1.18.34 / 隨 Boot | 減少外層樣板碼、BDD 單元測試與容器整合測試。 |

---

## 架構分層總覽

本模組採 **Clean Architecture（六角形架構）**，內建 `AuthService` 作為對接範例：

| 層級 | 套件路徑 | 核心職責 | 深入文件 |
| :--- | :--- | :--- | :--- |
| **介面層** | `iface/` | REST API、AOP 攔截切面、非同步事件監聽與全域例外處理 | [監控配置指南](doc/guide/external-microservice-logging-guide.md) |
| **應用層** | `application/` | 流程調度、Pure Java 策略工廠、個別微服務 Client Port 與領域事件 | [Port / Factory / Adapter 設計](doc/design/outbound-port-factory-adapter-design.md) |
| **基礎設施層** | `infra/` | 依外部微服務客製的 Adapters、OpenFeign、驗證與例外轉換、JPA 實體 | [Feign 指南](doc/guide/feign-client-guide.md) / [Entity 設計](doc/design/outbound-api-record-entity-design.md) |
| **配置層** | `config/` | `@Async`、OpenFeign 組態與 Pure Java Factory Beans 延遲裝配 | [Port / Factory / Adapter 設計](doc/design/outbound-port-factory-adapter-design.md) |

---

## 快速啟動

```bash
./mvnw test              # 執行單元與整合測試
./mvnw spring-boot:run   # 啟動服務（內建 H2 記憶體資料庫，免外部 DB）
```

- **Swagger UI**：`http://localhost:8080/swagger-ui.html`
- **H2 Console**：`http://localhost:8080/h2-console`（JDBC URL：`jdbc:h2:mem:testdb`）
- **新增外部微服務**：請直接依循 [外部微服務日誌器監控配置指南（AuthService 範例）](doc/guide/external-microservice-logging-guide.md) 操作。

---

## 完整文件索引

### 實戰指南（`doc/guide/`）
| 文件 | 適合對象 | 內容摘要 |
| :--- | :--- | :--- |
| **[外部微服務日誌器監控配置指南（AuthService 範例）](doc/guide/external-microservice-logging-guide.md)** | 開發 / 維運 | 以 `AuthService` 為範本，說明日誌設定、AOP 監控、告警 Hook、對齊檢核表與維運 SQL。 |
| **[OpenFeign Client 技術指南](doc/guide/feign-client-guide.md)** | 開發 | OpenFeign 呼叫時序、Context 注入、Apache HttpClient SSL/PATCH、ErrorDecoder 與 FAQ。 |

### 架構設計（`doc/design/`）
| 文件 | 適合對象 | 內容摘要 |
| :--- | :--- | :--- |
| **[專案設計模式應用總覽](doc/design/design-patterns-overview.md)** | 架構 / 開發 | 盤點策略工廠、模板方法、空物件單例、適配器、AOP 代理、EDA 觀察者等 9 大模式與協同設計。 |
| **[Outbound Port / Factory / Adapter 架構設計分析](doc/design/outbound-port-factory-adapter-design.md)** | 架構 / 開發 | 解析依外部微服務獨立客製的 Port、Pure Java Factory、雙層路由與 Template Method Adapter。 |
| **[OutboundApiRecord 實體設計與架構規範](doc/design/outbound-api-record-entity-design.md)** | 架構 / 開發 / DBA | 稽核表 Schema、狀態機（`PENDING` → `SUCCESS` / `FAILED`）、樂觀鎖與複合索引設計。 |
