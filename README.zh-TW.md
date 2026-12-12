# Lab 管理系統 Kotlin/Ktor 端

[English](README.md) | [简体中文](README.zh-CN.md) | 繁體中文 | [日本語](README.ja.md)

Lab 管理系統 Kotlin/Ktor 端（`lab-management-system-kotlin`）——一句話系統定位（待補）。

本倉為《（書稿資訊待補）》案例（待補）的可執行配套工程，是書稿程式碼塊的 **source of truth**。

## 快速開始

```bash
# 前置：gradle 在 PATH（本机 gradle-9.8.1，见 memory: gate-ops-ledger）
gradle ktfmtCheck       # L1 格式
gradle detekt           # L2 静态
gradle compileKotlin    # L3 编译
gradle test             # L4 测试
gradle run              # 本地起服务（mainClass io.xr.harness.ApplicationKt，SERVER_PORT=5209）
```

## 功能特性

按特性分點描述核心功能（見 `docs/functions/function-tree.md`）。

## 技術棧

| 技術 | 版本 |
| :--- | :--- |
| Kotlin / Ktor | 版本全集見 version-lock.json（gradle 9.8.1 / detekt / ktfmt / exposed…） |

> 依賴版本與 `version-lock.json` 的 `version_lock` 一致，不引入 lock 外的庫。

## 配套書籍及章節對映

| 章 | 主題 | 對應原始檔 |
| :--- | :--- | :--- |
| （待補） | | |

### 書一《Kotlin 從入門到專案實踐》（卷四）

- 書稿定位：xr-know-020，第 28、29、30、31 章正文程式碼塊掛本倉 `source=` 錨點
- 配套版本：`v0.2.1-20261025`（registry 凍結 tag，程式碼以此為準）

| 章 | 章題 | 對應原始檔 |
| :--- | :--- | :--- |
| 28 | 專案一啟動：建築工程實驗室管理系統需求與架構 | `src/main/kotlin/io/xr/harness/Application.kt` + `src/main/kotlin/io/xr/lab/shared/api/AuthApi.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Errors.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 29 | 專案一：資料模型與倉儲層 | `src/main/kotlin/io/xr/lab/impl/Directory.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/lab/impl/JwtIssuer.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 30 | 專案一：檢測業務模組與流程引擎 | `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Security.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/harness/Application.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 31 | 專案一：測試防線、門控與部署收官 | `src/test/kotlin/io/xr/harness/AuthNativeLoginTest.kt` + `src/test/kotlin/io/xr/harness/AuthSsoTest.kt` + `src/test/kotlin/io/xr/harness/AuthRefreshTest.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/HttpSaasClients.kt` + `src/main/kotlin/io/xr/harness/AppConfig.kt` |
## 快速連結

- [CLAUDE.md](CLAUDE.md) — 開發約定與編碼規範
- [系統架構.md](docs/ARCHITECTURE.md) — 結構 / 邊界 / 資料流 / 決策
- [功能規格.md](docs/functions/function-tree.md) — 功能名稱、描述與驗收標準
- [未來開發計劃](PLAN.md) — 待辦與迭代方向
- [更新日誌](CHANGELOG.md) — 版本變更記錄
