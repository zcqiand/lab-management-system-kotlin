# Lab 管理システム Kotlin/Ktor クライアント

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | 日本語

Lab 管理システム Kotlin/Ktor クライアント（`lab-management-system-kotlin`）——システム位置づけの一文（未定）。

本リポジトリは『（書籍情報未定）』のケース（未定）の実行可能な付属プロジェクトであり、書籍コードブロックの **source of truth** です。

## クイックスタート

```bash
# 前提: gradle が PATH 上にあること（ローカルは gradle-9.8.1、memory: gate-ops-ledger 参照）
gradle ktfmtCheck       # L1 フォーマット
gradle detekt           # L2 静的解析
gradle compileKotlin    # L3 コンパイル
gradle test             # L4 テスト
gradle run              # ローカル起動（mainClass io.xr.harness.ApplicationKt、SERVER_PORT=5209）
```

## 機能特性

主要機能を機能ごとに列挙して説明します（`docs/functions/function-tree.md` を参照）。

## 技術スタック

| 技術 | バージョン |
| :--- | :--- |
| Kotlin / Ktor | バージョン一式は version-lock.json を参照（gradle 9.8.1 / detekt / ktfmt / exposed…） |

> 依存バージョンは `version-lock.json` の `version_lock` と一致させており、lock 外のライブラリは導入しません。

## 関連書籍および章マッピング

| 章 | テーマ | 対応ソースファイル |
| :--- | :--- | :--- |
| （未定） | | |

### 書籍一『Kotlin 基礎から実プロジェクトまで』（巻四）

- 書稿位置づけ: xr-know-020。第 28・29・30・31 章の本文コードブロックが本リポジトリの `source=` アンカーに紐づく
- 関連バージョン: `v0.2.1-20261025`（registry 凍結タグ。コードはこれを正とする）

| 章 | 章題 | 対応ソースファイル |
| :--- | :--- | :--- |
| 28 | プロジェクト一 起動: 建築工事ラボ管理システムの要件とアーキテクチャ | `src/main/kotlin/io/xr/harness/Application.kt` + `src/main/kotlin/io/xr/lab/shared/api/AuthApi.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Errors.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 29 | プロジェクト一: データモデルとリポジトリ層 | `src/main/kotlin/io/xr/lab/impl/Directory.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/lab/impl/JwtIssuer.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 30 | プロジェクト一: 検査ビジネスモジュールとフロー エンジン | `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Security.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/harness/Application.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 31 | プロジェクト一: テスト防衛線・ゲート・デプロイ仕上げ | `src/test/kotlin/io/xr/harness/AuthNativeLoginTest.kt` + `src/test/kotlin/io/xr/harness/AuthSsoTest.kt` + `src/test/kotlin/io/xr/harness/AuthRefreshTest.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/HttpSaasClients.kt` + `src/main/kotlin/io/xr/harness/AppConfig.kt` |

## クイックリンク

- [CLAUDE.md](CLAUDE.md) — 開発規約とコーディング規範
- [システムアーキテクチャ](docs/ARCHITECTURE.md) — 構造 / 境界 / データフロー / 意思決定
- [機能仕様](docs/functions/function-tree.md) — 機能名・説明・受入基準
- [今後の開発計画](PLAN.md) — TODO とイテレーション方針
- [変更履歴](CHANGELOG.md) — バージョンごとの変更記録
