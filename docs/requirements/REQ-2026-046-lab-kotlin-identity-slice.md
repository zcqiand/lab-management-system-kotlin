# REQ-2026-046 lab-kotlin 五域挂载切片 + contract-baseline 接线

| 项 | 值 |
|---|---|
| 提出人 | zcqiand |
| 提出日期 | 2026-12-15 |
| 优先级 | P1 |
| 状态 | 已交付（2026-12-16，commit 56de592 起） |
| 关联 ADR | — |
| 上游 | 大切片批 spec（suite 仓 `docs/superpowers/specs/2026-12-15-identity-face-slice-batch-design.md`，2026-12-15 人批启动）；REQ-2026-046 baseline 批 Task 12（43 红盘点） |

## 1. 需求描述

> spec 原话：「G2 lab-kotlin：43 红清偿（五域路由未挂 37 + tenantId 语义 3 + sso/authorize 跳板 3）」
> 「完成定义=机制自证：该仓双靶（nextjs,self）CT 复跑 0 failed + contract-baseline job 首航绿」

理解：lab-kotlin 从 auth-only 态推到五域业务面（contracts / samples+test-records /
receipts 14 op / summary+stats），会话面 tenantId 收敛 key 语义，sso/authorize 跳板
snake_case 绑定修复；随后镜像 GA 翻转 + ci.yml 接 contract-baseline job（lab-laravel
64e6822 正典机械替换）。

## 2. 验收标准

| 编号 | 场景（给定） | 操作（当） | 预期（则） |
|---|---|---|---|
| AC-1 | 四通道起服（saas IdP :5101 + lab-nextjs :5201 oracle + rules :5214 真服 + 本仓 :5209） | `CONTRACT_TARGETS=nextjs,kotlin CONTRACT_RULES_TARGET=rules npx --no -- vitest run` | ✅ 0 failed（400 passed / 10 skipped，2026-12-16 实测，trace mode=live） |
| AC-2 | gate 全量 | `python scripts/gate.py -p lab-management-system-kotlin` | ✅ L0-L5 exit 0（含 L5 trace 对齐，五域 @Fn 全在 trace.json） |
| AC-3 | ci.yml 接线 | push master 盯 first-flight | ✅ test + contract-baseline 双绿（run 号见 CHANGELOG） |

## 3. 任务拆解

见 suite 仓 `docs/superpowers/plans/2026-12-15-slice-lab-kotlin.md`（Task 1-7，SDD 编排）。

## 4. 功能影响

| 功能 ID | 功能名称 | 影响类型 | 说明 | 关联任务 |
|---|---|---|---|---|
| M02.F01.I01-I05 | 合同管理 | 变更 | 五 op 落地（Task 1） | T1 |
| M03.F03.I01-I12 | 数据录入 | 变更 | CRUD+改判+act（Task 2） | T2 |
| M03.F01.I01-I08 / M03.F02.I01/I05 / M03.F05-F08 act 行 | 接样/任务分配/四阶段 act | 变更 | receipts 14 op（Task 3） | T3 |
| M05.F01.I01/I03/I04/I06 | 数据统计 | 变更 | summary/stats 落地（Task 4） | T4 |
| M00.F01/F02 / M01.F05 | 会话面 key 语义 + sso 绑定 | 变更 | Task 5/6 | T5/T6 |

## 5. 人工验收记录

人工验收通过（验收依据：2026-12-15 人批大切片批 spec「完成定义=机制自证：该仓双靶 CT 复跑
0 failed + contract-baseline job 首航绿」+ 本仓实测记录，2026-12-16）。范围=本批 6 条 I 级
GA 翻转：M02.F01.I04、M03.F01.I05、M03.F03.I05、M05.F01.I01、M05.F01.I03、M05.F01.I04
（handler/`@Fn` 测试锚/trace 全实证；M05 三条先随同批免批推进 规划→开发中 再 GA，两波令牌
在案）。机器面佐证：lab CT 四通道 live（nextjs,kotlin + rules 通道）400 passed / 10 skipped
exit 0、trace mode=live（`.superpowers/sdd/2026-12-15-slice-lab-kotlin/task-7-report.md`
在案）；gate L0-L5 exit 0。M05.F01.I02（仅前端）/ I05（witnessStats 本仓契约面无对应 DTO）
与 M01.F04.I03/I04 前端行不翻转，维持 SSOT 照录状态。
