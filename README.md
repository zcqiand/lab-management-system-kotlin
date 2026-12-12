# Lab Management System, Kotlin/Ktor Client

English | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md)

Lab Management System, Kotlin/Ktor client (`lab-management-system-kotlin`) — one-line system positioning (TBD).

This repository is the runnable companion project of the case (TBD) in "(book info TBD)", and serves as the **source of truth** for the book's code blocks.

## Quick Start

```bash
# Prerequisite: gradle on PATH (locally gradle-9.8.1, see memory: gate-ops-ledger)
gradle ktfmtCheck       # L1 formatting
gradle detekt           # L2 static checks
gradle compileKotlin    # L3 compilation
gradle test             # L4 tests
gradle run              # Run the service locally (mainClass io.xr.harness.ApplicationKt, SERVER_PORT=5209)
```

## Features

Core functionality described feature by feature (see `docs/functions/function-tree.md`).

## Tech Stack

| Technology | Version |
| :--- | :--- |
| Kotlin / Ktor | full version set in version-lock.json (gradle 9.8.1 / detekt / ktfmt / exposed…) |

> Dependency versions match the `version_lock` in `version-lock.json`; do not introduce libraries outside the lock.

## Companion Books and Chapter Mapping

| Chapter | Topic | Source Files |
| :--- | :--- | :--- |
| (TBD) | | |

### Book 1 "Kotlin: From Basics to Real-World Projects" (Volume 4)

- Book positioning: xr-know-020; the body code blocks of chapters 28, 29, 30, and 31 are anchored to this repo via `source=`
- Companion version: `v0.2.1-20261025` (registry-frozen tag; the code defers to it)

| Chapter | Chapter Title | Source Files |
| :--- | :--- | :--- |
| 28 | Project 1 Kickoff: Requirements and Architecture of the Construction Engineering Laboratory Management System | `src/main/kotlin/io/xr/harness/Application.kt` + `src/main/kotlin/io/xr/lab/shared/api/AuthApi.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Errors.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 29 | Project 1: Data Model and Repository Layer | `src/main/kotlin/io/xr/lab/impl/Directory.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/lab/impl/JwtIssuer.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 30 | Project 1: Testing Business Modules and the Workflow Engine | `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/Security.kt` + `src/main/kotlin/io/xr/lab/impl/SnapshotCaches.kt` + `src/main/kotlin/io/xr/harness/Application.kt` + `src/test/kotlin/io/xr/harness/AuthSessionTest.kt` |
| 31 | Project 1: Testing Defenses, Gates, and Deployment Finale | `src/test/kotlin/io/xr/harness/AuthNativeLoginTest.kt` + `src/test/kotlin/io/xr/harness/AuthSsoTest.kt` + `src/test/kotlin/io/xr/harness/AuthRefreshTest.kt` + `src/main/kotlin/io/xr/lab/impl/AuthApiServiceImpl.kt` + `src/main/kotlin/io/xr/lab/impl/HttpSaasClients.kt` + `src/main/kotlin/io/xr/harness/AppConfig.kt` |

## Quick Links

- [CLAUDE.md](CLAUDE.md) — development conventions and coding standards
- [System Architecture](docs/ARCHITECTURE.md) — structure / boundaries / data flow / decisions
- [Function Spec](docs/functions/function-tree.md) — function names, descriptions, and acceptance criteria
- [Future Development Plan](PLAN.md) — to-dos and iteration direction
- [Changelog](CHANGELOG.md) — version change history
