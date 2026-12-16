# 功能清单（Function Tree）— Lab 管理系统 Kotlin/Ktor 端

> **全体系唯一锚点。** 需求、流程、设计、测试都引用这里的 ID。
> 不在这里的 ID 是悬空引用，L5 门会拦。**改功能，先改这份表。**

## 编号规则

| 层级 | 名称 | 格式 | 含义 |
|---|---|---|---|
| 一级 | 功能模块 | `M01` | 业务域边界，通常对应一级菜单 |
| 二级 | 功能 | `M01.F01` | 一个完整业务步骤 / 独立闭环流程 / 数据管理页面 |
| 三级 | 功能子项 | `M0x.F0y.I0z` | 技术交付单元 / 权限挂载点。对应一个 API 接口、页面组件、图表区块或权限控制点 |

**硬规则**

1. 编号单调递增，永不复用。废弃改状态，不删行。
2. 子项编号必须以父级为前缀。
3. 一个子项 = 一个权限点。权限码即 ID，不另起一套编码。
4. 拆不出子项的功能 → 它其实是子项，往上并。子项超 20 个 → 它其实是模块，往下拆。

**状态**：`规划` | `开发中` | `已上线` | `已废弃`
**子项类型**：`页面` | `标签页` | `查询` | `按钮` | `报表` | `接口`
**交付**：`前端+后端` | `仅前端` | `仅后端` | `后端`

---

## 模块总览

| 模块 ID | 模块名称 | 说明 | 状态 |
|---|---|---|---|
| M00 | 基础会话 | 当前用户会话 + 登录选租户（镜像 SSOT lab shared 树） | 已上线 |
| M01 | （待填） | | 规划 |
| M02 | 资源管理 | 合同管理 | 开发中 |
| M03 | 试验过程管理 | 接样 → 任务分配 → 数据录入 → 报告审核 → 批准 → 发放 → 归档  | 开发中 |
| M05 | 数据统计 | 报告汇总表（按报告名称） | 开发中 |

---

## M00 基础会话（镜像 SSOT lab shared 树）

| 功能 ID | 功能名称 | 说明 | 状态 |
|---|---|---|---|
| M00.F01 | 当前用户会话 | 当前用户信息 + 关联租户列表 + 当前选中租户（GET /auth/me） | 已上线 |
| M00.F02 | 登录选租户 | 登录后选择租户，换发携带 tenant_id claim 的 token（POST /auth/switch-tenant） | 已上线 |

### M00.F01 当前用户会话

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M00.F01.I01 | 当前会话 | 接口 | 前端+后端 | GET /api/auth/me：user + 关联租户列表 + currentTenantId（token tenant_id claim，缺省 TENANT-001） | 已上线 |

### M00.F02 登录选租户

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M00.F02.I01 | 选租户换发 | 接口 | 前端+后端 | POST /api/auth/switch-tenant：校验租户归属后换发携带 tenant_id claim 的 token | 已上线 |

## M01 （待填）

| 功能 ID | 功能名称 | 说明 | 状态 |
|---|---|---|---|
| M01.F01 | （待填） | | 规划 |
| M01.F04 | 权限管理 | RBAC 角色权限、路由守卫、权限指令、动态菜单（身份平台下发） | 开发中 |
| M01.F05 | 认证管理 | 认证通道切片（ktor 契约面；Phase 4 首个纵切） | 开发中 |

### M01.F04 权限管理

> Phase 5 新增段，镜像 SSOT lab shared 树 M01.F04；I03/I04 为前端标签页行（本仓无对应端点，随 SSOT 照录）。

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M01.F04.I01 | 动态菜单 | 接口 | 前端+后端 | GET /api/auth/menus：按角色下发导航树（5 根节点，镜像 lab-msw） | 已上线 |
| M01.F04.I02 | 权限集 | 接口 | 前端+后端 | GET /api/auth/permissions：RBAC 权限串列表（admin 全量 11 项） | 已上线 |
| M01.F04.I03 | 路由守卫（未登录/无权限拦截） | 标签页 | 前端+后端 | 前端路由守卫 useRequireAuth 钩子（react/vue 仓实现）；本仓 BASE 登记仓内未挂 entry，react/vue 仓 useRequireAuth 5+ 处引用作为产品线 anchor | 开发中 |
| M01.F04.I04 | 动态菜单（lab 侧边栏）          | 标签页 | 前端+后端 | 前端 useSidebarContainer 钩子锚点（nextjs 仓 `<aside>` 实现），无后端端点对应 | 开发中 |

### M01.F05 认证管理

> 登录通道切片（Phase 4：native-login + logout）+ 认证收尾（Phase 5：SSO/refresh）。语义参照：fastapi
> auth_impl（spec docs/superpowers/specs/2026-10-16-lab-kotlin-login-proxy-slice-design.md、
> 2026-10-17-lab-kotlin-auth-finish-slice-design.md）。镜像 SSOT lab shared 树 M01.F05；I01 已废弃
> （见废弃段），I02-I06 本仓在册。

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M01.F05.I06 | 原生登录 | 接口 | 前端+后端 | POST /api/auth/native-login：非浏览器客户端密码通道；校验代理 saas IdP——请求体账密调 saas /api/v1/auth/login（clientId=lab-management），saas 4xx→401 INVALID_CREDENTIALS 不透传、5xx/不可达→502 SAAS_UNAVAILABLE；lab 自家 JWT 重签（HS256），refresh 恒 dev-placeholder，LoginResponse 契约形状不变 | 已上线 |
| M01.F05.I05 | 登出 | 接口 | 前端+后端 | POST /api/auth/logout：无状态 JWT 服务端无 session，前端清存储 | 已上线 |
| M01.F05.I02 | SSO 跳转 | 接口 | 前端+后端 | GET /api/auth/sso/authorize：RFC 6749 §10.12 标准 state（前端生成、原样透传 saas 回显、前端比对），forward saas POST /api/v1/oauth/authorize 拿 code | 已上线 |
| M01.F05.I03 | SSO 回调 | 接口 | 前端+后端 | POST /api/auth/sso/callback:saas POST /api/v1/oauth/token 用一次性 code 换 token,再 /me/whoami + /me/tenants 拿 user,membership 信 saas;首次 SSO 按 email upsert 到 lab directory;state 校验在前端回跳比对 | 已上线 |
| M01.F05.I04 | 刷新 token | 接口 | 前端+后端 | POST /api/auth/refresh:lab refresh token 是 HS256 JWT(typ=refresh),内嵌 saas refresh token;调 saas POST /api/v1/oauth/token grantType=refresh_token 续,再签新 lab JWT | 已上线 |

## M02 资源管理（镜像 SSOT lab shared 树）

> 域切片批 Task 1（REQ-2026-046，大切片批 spec docs/superpowers/specs/2026-12-15-identity-face-slice-batch-design.md）：
> M02.F01 合同管理五 op 落地（ktor contracts 域，Exposed+R2DBC 数据缝）。I 状态照 SSOT shared 树登记
> （I04 更新在 shared 侧为开发中，随 SSOT 照录）。

| 功能 ID | 功能名称 | 说明 | 状态 |
|---|---|---|---|
| M02.F01 | 合同管理 | 合同 CRUD、工程信息维护 | 开发中 |

### M02.F01 合同管理

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M02.F01.I01 | 合同列表 | 接口 | 前端+后端 | GET /api/contracts?keyword=&status=：按 tenant 收口 + 2 过滤，返回 Contract[] | 已上线 |
| M02.F01.I02 | 合同详情 | 接口 | 前端+后端 | GET /api/contracts/{id}：404 if 不存在 | 已上线 |
| M02.F01.I03 | 创建合同 | 接口 | 前端+后端 | POST /api/contracts：code/clientUnit/projectName/constructionUnit/witnessUnit/witness 必填，status 默认 ACTIVE | 已上线 |
| M02.F01.I04 | 更新合同 | 接口 | 前端+后端 | PUT /api/contracts/{id}：PATCH 语义 | 已上线 |
| M02.F01.I05 | 删除合同 | 接口 | 前端+后端 | DELETE /api/contracts/{id}：204；如果有接样引用 FK RESTRICT 拒 | 已上线 |

## M03 试验过程管理（镜像 SSOT lab shared 树）

> 域切片批 Task 2（REQ-2026-046，大切片批 spec docs/superpowers/specs/2026-12-15-identity-face-slice-batch-design.md）：
> M03.F03 样品/检测记录 CRUD + I11 人工改判 + M03.F01.I07 ext 整体替换落地（ktor samples/test-records 域，
> Exposed+R2DBC 数据缝）。I 状态照 SSOT shared 树登记（I05 删除样品在 shared 侧为开发中，随 SSOT 照录）。
> 域切片批 Task 3（REQ-2026-046）：M03.F01 接样单 CRUD/history/receiving act（I01-I06/I08）+ M03.F02 任务
> 分配（I01/I05）+ M03.F03.I12 data-entry act + M03.F05-F08 四阶段 act 收敛行（7 阶段全 act 模式，
> ktor receipts 域 14 op 落地，ReceiptsApiTest 29 测试锚在案）。I 状态照 SSOT shared 树登记。

| 功能 ID | 功能名称 | 说明 | 状态 |
|---|---|---|---|
| M03.F01 | 接样管理   | 接样单 CRUD、报告类别关联、流程状态                                         | 开发中 |
| M03.F02 | 任务分配   | 接样提交后安排检测人员/计划日期，提交进入数据录入；任务字段挂 SampleReceipt | 开发中 |
| M03.F03 | 数据录入   | 样品检测数据录入                                                            | 开发中 |
| M03.F05 | 报告审核   | 报告审核流程                                                                | 开发中 |
| M03.F06 | 报告批准   | 报告批准流程                                                                | 开发中 |
| M03.F07 | 报告发放   | 报告发放流程                                                                | 开发中 |
| M03.F08 | 报告归档   | 报告归档流程                                                                | 开发中 |

### M03.F01 接样管理

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F01.I01 | 接样单列表 | 接口 | 前端+后端 | GET /api/receipts?contractId=&flowStatus=&keyword=：按 tenant 收口 + 3 过滤 | 已上线 |
| M03.F01.I02 | 接样单详情 | 接口 | 前端+后端 | GET /api/receipts/{id}：返回 SampleReceipt（含 flow_history）；shared-with: M03.F05.I02 / M03.F06.I02 / M03.F07.I02 / M03.F08.I02 / M03.F09.I01 | 已上线 |
| M03.F01.I03 | 创建接样单 | 接口 | 前端+后端 | POST /api/receipts：contract_id FK 必存在；flow_status=receiving 起步；flow_history=[] | 已上线 |
| M03.F01.I04 | 更新接样单 | 接口 | 前端+后端 | PUT /api/receipts/{id}：PATCH 语义 | 已上线 |
| M03.F01.I05 | 删除接样单 | 接口 | 前端+后端 | DELETE /api/receipts/{id}：CASCADE 删除下属 samples | 已上线 |
| M03.F01.I06 | 接样单流程历史 | 接口 | 前端+后端 | GET /api/receipts/{id}/history：返回 FlowHistoryEntry[]（jsonb 展开为 List） | 已上线 |
| M03.F01.I07 | 接样单 ext 字段维护 | 接口 | 前端+后端 | PUT /api/samples/{id}/ext：UpdateSampleExtRequest{ext} 持久化到 Sample.ext（录入面=样品维护 extDefs 表单；ext:<key> 取数链不变。2026-12-03 改述：补录弹窗退役） | 已上线 |
| M03.F01.I08 | 接样-提交 | 接口 | 前端+后端 | POST /api/receipts/receiving/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I09 退回/I10 撤回语义并入本行；RETURN 前置阶段退回无前置则 422、WITHDRAW 提交人撤回回到原阶段；7 阶段全 act 模式） | 已上线 |

### M03.F02 任务分配

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F02.I01 | 任务分配 | 接口 | 前端+后端 | PUT /api/receipts/{id}/task：AssignTaskRequest 设 assigneeId/Name/plannedTestDate；非 receiving 阶段不自动 advance | 已上线 |
| M03.F02.I05 | 任务分配-提交 | 接口 | 前端+后端 | POST /api/receipts/assigning/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I06 退回/I07 撤回语义并入本行；RETURN 退回到 receiving；7 阶段全 act 模式） | 已上线 |

### M03.F03 数据录入

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F03.I01 | 样品列表           | 接口 | 前端+后端 | GET /api/samples?receiptId=&keyword=：tenant + 2 过滤                                                                                                                         | 已上线 |
| M03.F03.I02 | 样品详情           | 接口 | 前端+后端 | GET /api/samples/{id}                                                                                                                                                         | 已上线 |
| M03.F03.I03 | 创建样品           | 接口 | 前端+后端 | POST /api/samples：receipt_id FK 必存在；ext 默认 {}                                                                                                                          | 已上线 |
| M03.F03.I04 | 更新样品           | 接口 | 前端+后端 | PUT /api/samples/{id}：PATCH 语义                                                                                                                                             | 已上线 |
| M03.F03.I05 | 删除样品           | 接口 | 前端+后端 | DELETE /api/samples/{id}：204                                                                                                                                                 | 已上线 |
| M03.F03.I06 | 检测记录列表       | 接口 | 前端+后端 | GET /api/test-records?sampleId=&page=&pageSize=：tenant 收口 + sampleId 过滤 + 分页；data-fn=nextjs/react/vue 仓 test-records 页面                                            | 已上线 |
| M03.F03.I07 | 检测记录详情       | 接口 | 前端+后端 | GET /api/test-records/{id}：返回 TestRecord                                                                                                                                   | 已上线 |
| M03.F03.I08 | 创建检测记录       | 接口 | 前端+后端 | POST /api/test-records：sampleId/parameterCode/requirement/result 必填；tenant 从 token claim 注入                                                                            | 已上线 |
| M03.F03.I09 | 更新检测记录       | 接口 | 前端+后端 | PUT /api/test-records/{id}：PATCH 语义，未传字段保留                                                                                                                          | 已上线 |
| M03.F03.I10 | 删除检测记录       | 接口 | 前端+后端 | DELETE /api/test-records/{id}：204 if exists                                                                                                                                  | 已上线 |
| M03.F03.I11 | 检测记录改判       | 接口 | 前端+后端 | PATCH /api/test-records/{id}/verdict：人工改判（2026-09-18 以 .tsp 为准修正动词，原误写 PUT；M03.F05/F06 报告流程可触发）                                                     | 已上线 |
| M03.F03.I12 | 数据录入-提交 | 接口 | 前端+后端 | POST /api/receipts/data-entry/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I13 退回/I14 撤回语义并入本行；RETURN 退回到 assigning；7 阶段全 act 模式） | 已上线 |

### M03.F05 报告审核

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F05.I07 | 报告审核-提交 | 接口 | 前端+后端 | POST /api/receipts/review/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I08 退回/I09 撤回语义并入本行；4 阶段全 act 合并方案 B） | 已上线 |

### M03.F06 报告批准

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F06.I05 | 报告批准-提交 | 接口 | 前端+后端 | POST /api/receipts/approve/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I06 退回/I07 撤回语义并入本行；4 阶段全 act 合并方案 B） | 已上线 |

### M03.F07 报告发放

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F07.I05 | 报告发放-提交 | 接口 | 前端+后端 | POST /api/receipts/issuance/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I06 退回/I07 撤回语义并入本行；4 阶段全 act 合并方案 B） | 已上线 |

### M03.F08 报告归档

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M03.F08.I05 | 报告归档-提交 | 接口 | 前端+后端 | POST /api/receipts/archived/act，body.action={SUBMIT、RETURN、WITHDRAW} 三动作统一（2026-09-18：I06 退回/I07 撤回语义并入本行；4 阶段全 act 合并方案 B） | 已上线 |

---

## M05 数据统计（镜像 SSOT lab shared 树）

> 域切片批 Task 4（REQ-2026-046）：M05.F01 summary/stats 两 op 落地（ktor summary 域，Exposed+R2DBC 数据缝）。
> I 状态照 SSOT shared 树登记：I01/I03/I04=规划（Task 7 GA 翻转）、I06=已上线；I02 仅前端 / I05 witnessStats
> 本仓契约面无对应 DTO（CT 亦 drop），照录不锚定。

| 功能 ID | 功能名称 | 说明 | 状态 |
|---|---|---|---|
| M05.F01 | 报告汇总 | 按报告类别输出试验报告汇总表 | 规划 |

### M05.F01 报告汇总

| 子项 ID | 名称 | 类型 | 交付 | 说明 | 状态 |
|---|---|---|---|---|---|
| M05.F01.I01 | 报告汇总 | 查询 | 前端+后端 | GET /api/summary?categoryCode=&dateFrom=&dateTo=：categoryCode=ALL 不过滤，否则按报告类别过滤当前租户接样单；输出 SummaryData{summaryName, columns(6), rows}；data-fn=nextjs/react/vue 仓 SummaryPage | 已上线 |
| M05.F01.I02 | 仪表盘容器 | 页面 | 仅前端 | SummaryPage 最外层 layout 锚点，包裹 I03/I04/I05 三区块 | 规划 |
| M05.F01.I03 | 核心指标卡 | 查询 | 前端+后端 | 今日试验总数 + 检测合格率（按材料类型 concrete/rebar/sand）+ 报告产出量（已生成/已签发/待审核）；GET /api/summary/stats 扩展 todayTestCount/qualifiedRateByMaterial/reportOutputByStatus | 已上线 |
| M05.F01.I04 | 任务状态漏斗 | 报表 | 前端+后端 | 6 段实时计数：待取样→已收样→试验中→报告编制→待审核→已签发；GET /api/summary/stats 扩展 funnelByStage:{pending_collect, received, testing, reporting, reviewing, issued} | 已上线 |
| M05.F01.I05 | 见证取样跟踪 | 报表 | 前端+后端 | 见证率（合同需见证的接样单中已完成见证的比例）+ 见证到位情况明细；GET /api/summary/stats 扩展 witnessStats:{requireWitness, witnessed, witnessRate, details[]} | 规划 |
| M05.F01.I06 | 仪表盘统计基础端点 | 查询 | 前端+后端 | GET /api/summary/stats 基础字段：contractCount/receiptCount/sampleCount + 报告状态 3 桶（draft=receiving+task+data_entry；reviewing=review+approval；issued=issuance+archived）+ pendingTaskCount。ADR-0033 阶段二从后端仓 M05.F02.I01 下沉 BASE（四方已上线的事实先行入树，I03/I04 是本端点的扩展字段） | 已上线 |

---

## 已废弃功能子项

> 所有 `已废弃` / `已迁移` 状态的功能子项统一汇总到这里，**按子项 ID 顺序排列**。
> 模块级（F 级及以上）的已废弃 / 已迁移状态保留在各模块章节内说明；本节只收 I 级。
>
> 列字段说明：
> - **模块归属**：该 I 所属 F 所在模块（用于跨模块检索）
> - **迁移去向**：若为「已迁移」，标注新 ID；若为「已废弃」，说明废弃原因

| 子项 ID | 名称 | 模块归属 | 迁移去向 | 状态 |
|---|---|---|---|---|
| M01.F01.I01 | （待填） | M01 （待填） | 废弃：shared BASE 无此 ID，scaffold 占位残留，本仓无实现无测试（2026-10-25 人裁） | 已废弃 |
| M01.F05.I01 | 密码登录 | M01 认证管理 | 由 M01.F05.I06 native-login 取代（SSOT shared 树 2026-09-17 标记已废弃；tsp op 暂留） | 已废弃 |

（登记示例：`| M03.F02.I01 | 旧角色 CRUD 列表 | M03 角色权限 | → M04.F01.I02（新结构） | 已迁移 |` ——
示例 ID 仅示意格式，勿与活跃段 ID 重复，否则 L5 报「编号永不复用」）

---

## 维护约定

- 谁改功能，谁改表，同一个 commit。
- `规划` → `开发中`：必须先有需求文档引用它。
- `开发中` → `已上线`：L5 会警告它缺设计映射与测试引用。警告不阻断，由人裁量。
- **已废弃 / 已迁移 I 级子项**：从原 F 段移到「已废弃功能子项」段，不删除行；F 级保留在新结构下。
