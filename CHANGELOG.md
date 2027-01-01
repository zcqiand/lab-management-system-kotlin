# 更新日志

格式照 `v<MAJOR>.<MINOR>.<PATCH>-<YYYYMMDD>`（tag 即放行：全量回归绿后打 tag）。

历史版本（tag 底账，明细见 git log）：

- `v0.2.1-20261025`（2026-10-25）— docs(req): REQ-2026-003 收账——状态已完成（v0.2.0-20261025 首航全绿，prod 探针+hash 链闭合）
- `v0.2.0-20261025`（2026-10-25）— feat(docs): REQ-2026-003 swagger 文档面（saas 同款镜像）——shared openapi.yaml 派生零漂移 + webjar + 根跳转
- `v0.1.1-20261025`（2026-10-25）— fix(deploy): HEALTHCHECK --spider 发 HEAD 被 ktor /health 405——改 GET 真拉（首航指纹三）
- `v0.1.0-20261025`（2026-10-25）— fix(deploy): COPY 尾斜杠语义——dist 内容摊进 /app，ENTRYPOINT 改 /app/bin/app（CI 指纹二连）

## [Unreleased]

- **shared 5.147 分页 @doc 校准镜像（2027-01-01，shared 0888649）**：gen-shared regen
  生成物（op/model 描述注释面漂移，纯描述零线格式）；shared 侧通用 `Page<T>` 中性化 +
  切片域 8 op 语义落定见 shared CHANGELOG 正典条。

- fix(menus): **菜单五语映射补全——ja/tw/de/es 空菜单修复（2026-12-31，alice-ja 空菜单实付）**——saas 侧 2026-12-28 起 per-locale oauth client 六语齐全（`lab-management-tw/en/ja/de/es`），但本仓 B 案镜像只接了 en 腿：`appCodeForLocale` 只映射 en→`lab-management-en` 其余回 base，ja/tw/de/es 用户菜单全空（zh 幸存=base 键、en 幸存=en 腿，与「目前就中文和en可以」吻合）。修复三处（正典=lab-nextjs menu-snapshot.ts 逐字镜像，springboot 7fc4f72 / aspnetcore 45936b5 同形状）：①`appCodeForLocale` 吃全标签——zh-tw/zh-tw- 前缀→`-tw`，en/ja/de/es 精确或 `-` 前缀→对应孪生键，其余→base；②`cacheMenus` 双键扩六键（base+`PER_LOCALE_APP_CODES`，saas 缺键如实存空树）；③`menusAppCodeFrom` 删 `substringBefore('-')` 截断——AL 头首段全标签透传（zh-TW 被截成 zh 则 tw 键永远选不中，第二处伤）。TDD：红证 gate L4 FAIL 2026-12-31T21:14（新测三例红）；detekt LongMethod/ReturnCount 触发按「旧实现×重构后测试（断言不变）」二次入红重取真红 21:18 出红。新测 3 例（appCodeForLocale ja/de/es/zh-tw 族、controller zh-TW/ja 头全标签透传、cacheMenus 六键落存 ja 可读余五键空树 200 []）。L0-L5 全绿。兄弟仓同步清单：springboot（7fc4f72 已收官）/aspnetcore（45936b5 已收官）/nextjs（81a5c06 已收官）/kotlin（本笔）/laravel/django 镜像待办。

- chore(env): **LAB_CORS_ALLOWED_ORIGINS dev 白名单补 `http://localhost:5212`（lab-angular dev origin）**——截图审核批① CORS 家族同步波：lab-nextjs 3fb29d2 前置件先行，本笔按 L0.5 家族 synced key 同值契约回放六后端仓（example+local）；production 侧 `https://lab-angular.xiangru.uk` 早已在列，本笔仅 dev 面。兄弟仓同步清单：fastapi/go/kotlin/rails/springboot 同批（nextjs 已先行）。
- fix(deploy): **JWT_SIGNING_KEY 双源 reconcile——家族密钥单值收口波（2026-12-17，rules prod 401 事故扩散面收口）**——家族契约：JWT 签名密钥全家族单值，真源 = nextjs lab.env（openssl rand 生成仅存 VPS）。2026-12-17 rules 401 事故实证「各签发方独立随机密钥」是真故障模式（react 签发方 lab-springboot v0.1.60-20261217 / vue 签发方 lab-aspnetcore v0.2.43-20261217 已修，双链 live 验证 200）。本仓 deploy 脚本 kotlin.env DATABASE_URL 校验后、vhost 渲染前新增 reconcile 块（rules v0.1.6 / springboot 同款形状）：每次 deploy 读 nextjs lab.env 真值与 kotlin.env JWT_SIGNING_KEY 比对，不一致原位改写（容器随后重建即生效；改值后历史 token 全失效用户重登一次），行缺失则补行，同值 no-op 回显；nextjs lab.env 缺失 fail-fast 禁兜底（ADR-0019）。同步清单：rails/fastapi/kotlin/laravel/go/django 六签发方同形状同批；print 验签方 LAB_JWT_SECRET 变体（4cc0eaf 已在库，随 v0.1.6-20261217 tag 首次随 deploy 生效）；rules/springboot/aspnetcore 已在前批在案。
- ci(contract-baseline): **contract-baseline job 接线 + 镜像 GA 翻转收官（Task 7，2026-12-16，
  REQ-2026-046）**——① **ci.yml 接入 contract-baseline job**（lab-laravel 64e6822 正典机械
  替换）：真 lab-nextjs :5201 oracle + 本仓 :5209 installDist 起服（`./gradlew installDist` +
  `build/install/*/bin/*`），四服全起（saas IdP :5101 + lab-nextjs :5201 + rules :5214 真服 +
  本仓 :5209），PG16 service 两库 lab_p2_test + saas_ct_test（uuid-ossp 双库显式启用），
  本仓 16 键 fail-fast 全集 job 级显式注入（.env.test 口径，DATABASE_URL 单串无 ?schema=public），
  `deploy.needs: [test, contract-baseline]`（deploy 本体 tag-only 不变）。首航二连指纹：
  run 49729088994 红（installDist 漏 `chmod +x gradlew`——test job 有、cb job 漏，Windows 侧
  提交的 gradlew 无执行位，Permission denied 126）；修后 run 49729587651 **test +
  contract-baseline 双绿**（deploy tag-only 正确 skip）。② **镜像 GA 翻转收官**：wave ②
  M05.F01.I01/I03/I04 规划→开发中（2 枚令牌）+ wave ③ 六 I 级→已上线（M02.F01.I04 /
  M03.F01.I05、M03.F03.I05、M05.F01.I01/I03/I04；4 枚令牌分节单笔一写一焚，
  免批凭 REQ-2026-046 §5 人工验收记录 + CT live 0 failed）；REQ-2026-046 落盘
  docs/requirements/。③ **CT 收官复跑**（CONTRACT_TARGETS=nextjs,kotlin + CONTRACT_RULES_
  TARGET=rules，四通道 live）：**400 passed / 10 skipped / 0 failed**，trace mode=live。
  gate L0-L5 exit 0。④ **fn map 缺口在案挂人批**：scripts/family_fn_maps/
  lab-management-system-kotlin.json 仅 13 条 auth-era 行，五域 ~46 行缺——grep-only 复核
  （模型不代写），待人补。
- fix(api): **收官 CT 复跑 5 红双面清偿（Task 7，2026-12-16，REQ-2026-046）**——五域挂载
  后 write 套件转 live 暴露两分歧：① **PUT 契约外键 400 抢跑存在性检查**——kotlinx 默认
  严格解码把 CT 探针 PUT `{clientName|spec|data.value|inspectorUserId}`（oracle nextjs 对
  契约外键不 400、死 id 恒 404）打成 400，sample-receipts-write/samples-write/
  test-records-write 四 case 假红。修复=ContentNegotiation `ignoreUnknownKeys = true`
  （只放行未知键，类型/必填校验不放松）。② **me username 报 email**——目录 upsert
  email-first 与 login 报 username 不自洽（CT auth-me 全等面），回 5.120 家族裁定
  （fastapi auth_impl:143 正典）：upsert 第二参首选 username、email 缺失才降级。TDD 2 新
  测试（AuthSessionTest `me after password login reports saas username not email` +
  ReceiptsApiTest `update tolerates unknown body keys - dead id still 404`；RED 证据
  2/2 红在案）→ 全量绿；CT 复跑 0 failed（395 passed）。@Fn 复用既有行
  M00.F01.I01 / M03.F01.I04，fn map 零新增行不动树；生成区零 touch，无契约变更。
- fix(auth): **SSO callback session 选择点 key 化——UUID claim 经 tenantKeyOf 走富化表
  （Task 6 范围扩展 / Task 5 carry，2026-12-16，REQ-2026-046 大切片批方案 A 第二仓）**——
  Task 5 收口了 doLogin/tenantsFrom/switch-tenant/me 四个选择点，SSO callback 漏网：
  `session(labUser, saasUser.currentTenantId, …)` 直发 whoami 的 UUID 形，T5 key 语义下
  域过滤按 claim 对 lab 表 tenant_id text 列静默落空。修复=选择点改
  `tenantKeyOf(saasUser.currentTenantId, nameById)`（与 doLogin 同链，富化 miss 降级原值，
  不新增兜底语义）；requireTenantId 不弱化。TDD 1 新测试
  （AuthSsoCallbackTenantKeyTest；RED 证据：claim expected acme but was TENANT-001
  在案，含域命中段——该 token 打 /api/contracts 非空 envelope）→ 绿；既有
  AuthSsoTest callback happy（富化空表降级链）不破。
- fix(auth): **sso/authorize snake_case query 绑定修复——组合根手写路由原名直取（大切片
  批 Task 6 C 类，2026-12-16，REQ-2026-046）**——生成区 Paths.authSsoAuthorize 属性
  camelCase，ktor Resources 按属性名绑 query，契约 wire 名是 snake_case（openapi 四参数
  required=true；CT 探针 auth-read.test.ts M01.F05.I02 同款）→ redirect_uri blank → 400
  （红测试实证：snake_case 全集 400，缺 redirect_uri 亦 400）。修复落组合根手写路由
  （生成区零改动）：`call.request.queryParameters` 原名直取后调同一 delegate（AuthApiServiceImpl
  提局部 val 双槽共用），handler 体抽私函数 ssoAuthorizeJump（detekt ThrowsCount 定向
  @Suppress 豁免，ExposedRepos SQLSTATE 映射先例同款）+ camelCase 读同义双拼写降级
  （既有 AuthSsoTest 不破）。注册序实证：手写路由先于 AuthApi() 注册即恒胜（同路径双
  注册），起服 curl 四象限 200/200/400/200 在案。TDD 3 新测试（AuthSsoAuthorizeBindingTest；
  RED 证据：snake_case 400 + 未知参数宽容 400 在案）→ 3/3 绿；负路径缺 redirect_uri → 400
  fail-fast 禁 env 兜底（ADR-0019）。@Fn 复用既有行 M01.F05.I02 / M01.F05.I03，fn map
  零新增行不动树；生成区禁动（io.xr.lab.shared/entity 零 touch），无契约变更 → 兄弟仓
  零同步面。
- feat(auth): **会话面 tenantId UUID→key 语义（lab 会话面一律 tenantKey 形）——ktor
  域切片批 Task 5（2026-12-16，REQ-2026-046 大切片批方案 A 第二仓）**——spec B 类定性
  kotlin 是分歧方后落地：saas IdP 面发 UUID、平台租户富化表持 tenantKey，选择点改
  key 语义——doLogin session 选择（`tenantKeyOf(saasLogin.currentTenantId, nameById)`
  解析进 JWT claim tenant_id）+ tenantsFromLogin / tenantsFrom 出站行 tenantId=code=key
  （富化 miss 降级原值，与 code/name 降级同链，不新增兜底）+ switch-tenant 按 key 命中
  （tenantId/code 双匹配覆盖快照 miss 目录 demo 行）+ me currentTenantId 经缓存行/claim
  自然落 key。**出站 saas 面保留 UUID**（Ruling：HttpSaasClients.token 的 tenantId 参数与
  LAB_SAAS_DEFAULT_TENANT_ID 不动，saas IdP 认 UUID；两值并存语义 .env.example 注记）。
  Task 1-4 域过滤从此按 claim=key 命中 shared 种子 lab 表 tenant_id text 列（"acme"）。
  claim 缺失/不可解析（非 String）→ 401 不回退 demo 目录（T1 requireTenantId seam 钉死，
  Review Focus 2）。TDD 6 新测试（AuthTenantKeyTest；RED 证据：4 语义红
  expected [acme, beta] but was [TENANT-001, TENANT-002] / claim acme vs TENANT-001 /
  switch key 404 vs UUID 200 在案 → 6/6 绿）+ 全量 139 测试绿；既有 AuthNativeLoginTest
  两处 UUID 断言改钉 key 形（修测试钉正确语义，非迁就）。@Fn 复用既有行 M01.F05.I06 /
  M00.F01.I01 / M00.F02.I01，fn map 零新增行不动树。SSO callback claim 选择点未动
  （Task 6 面，dispatch 围栏）；tenantKeyOf 富化 miss 降级已覆盖 refresh/SSO 链出站行。
- fix(auth): **Review Fix Round 1（同批，2026-12-16）**——switch-tenant 快照 miss 目录分支
  换发 `target.tenantId`（demo 行 UUID 形）→ 改 `target.code`（key 形双分支成立），UUID claim
  不再漏进 JWT（域过滤按 claim 对 lab 表 text 列曾静默落空）；同族 me 目录兜底
  `defaultTenant().tenantId` → `.code`。匹配面注释拨正：UUID 形输入在 demo 分支经 tenantId
  匹配仍可命中（fixture 形状），换发恒 key。TDD 2 新测试（RED 证据：expected city-lab but
  was TENANT-001 ×2）→ 8/8 绿；AuthSessionTest 一处 UUID 兜底断言改钉 city-lab（同 ruling
  修测试钉正确语义）；全量 141 测试绿。

- feat(impl): **M05 数据统计 summary/stats 两 op 落地（报告汇总 + 仪表盘统计）——ktor
  域切片批 Task 4（2026-12-16，REQ-2026-046 大切片批方案 A 第二仓）**——数据缝
  `impl/Db.kt` 扩 SummaryRepository（summaryRows 租户过滤+类别精确过滤、statsBundle
  receipts+合同/样品 count+码表 code→summaryName）+ 真实现 `impl/ExposedRepos.kt` 扩
  ExposedSummaryRepository（手写区只读 Exposed Table `inspection_report_names`，镜像
  nextjs buildMaterialMap；orderBy id ASC 家族约定）+ `impl/SummaryApiServiceImpl.kt`
  （delegate 三钉同 contracts：永不直接 respond / 每 op 首行 requireBearer / 租户收口只吃
  claim 缺失即 401；六列/summaryName 模板/材料关键词/漏斗与合格率语义逐字镜像 nextjs
  oracle）+ 组合根 SummaryApi() 挂载（harnessModule 9 参数缝）。**wire 保真修复**：kotlin
  生成器折 snake_case 不落 SerialName（pending_collect→pendingCollect wire 漂移实锤）——
  `scripts/openapi-templates/data_class_{req,opt}_var.mustache` 两模板覆写加
  @SerialName(baseName)，regen 65 model 全量落注解；**fold-in 指纹**：AuthSsoTest 曾钉
  camelCase 假 wire（grantType/redirectUri），契约真形 grant_type/redirect_uri 由 CT 与
  nextjs 双源核实后测试修正（生成器缺口被修复暴露的历史漂移，非新伤）。TDD 14 测试
  （RED 证据：delegates 槽挂载但 delegate null→APINotImplemented 500，13/13 红 26 断言在
  案 → 14/14 绿）@Fn 锚 M05.F01.I01/I03/I04/I06 全 trace（I02 仅前端 / I05 witnessStats
  本仓契约面外不锚定）；镜像树 M05 总览行 + M05.F01 段 + I01-I06 登记（tree_change
  mirror 免批两轮授权，REQ-2026-046，令牌一写一焚在案；拆轮理由：总览行与模块段两处
  不相邻）。gate L0-L5 全绿。fn map 拟加行已列报告待人批落笔（suite scripts/ 受保护，
  模型不可写）。兄弟仓同步清单：contract-test 仓 kotlin 断言面随本批接线（Task 6，另笔）。
- feat(impl): **M03 接样单域 14 op 全落地（CRUD I01-I06 + 7 阶段全 act + 任务分配 + history）——ktor
  域切片批 Task 3（2026-12-16，REQ-2026-046 大切片批方案 A 第二仓）**——数据缝 `impl/Db.kt` 扩
  ReceiptRepository（8 方法 seam：listPage 三态 filter/keyword/分页、setTask、actForStage、
  historyOf、delete）+ 状态机单源 `impl/ReceiptFlow.kt`（ActStage 七阶映射 + receiptTransitionTo
  纯函数：submit→下一阶/return→上一阶/withdraw 仅 receiving；applyFlowAction：history append
  action 真值（5.75）+ lastSubmittedBy submit 写/withdraw 清/return 保留（5.69）+ submit 达
  issuance 补 issuedAt + archived 终态只收 submit 自转移 audit reason "archived: post-archive
  audit"）+ 真实现 `impl/ExposedRepos.kt` 扩 ExposedReceiptRepository（receipts 全列 insert/
  copy，filter 三态裸 SQL jsonb_array_length/jsonb_array_elements（Exposed 无 jsonb 映射，
  RawSqlPredicate 缝），SQLSTATE 23503→400 "contractId 不存在"（nextjs oracle 契约面）/
  23505→400 commission_code 撞键，orderBy commissionDate DESC/commissionCode ASC 家族约定）
  + `impl/ReceiptsApiServiceImpl.kt`（delegate 三钉同 contracts：永不直接 respond / 每 op 首
  行 requireBearer / 租户收口只吃 claim；7 act 端点共用 act() 缝：operator 空串→400
  "operator is required" 校验先于 id 查找（SSOT nextjs act-route 顺序），page/pageSize 回显
  请求值越界不 clamp（单裁 2026-12-16））+ 组合根 ReceiptsApi() 挂载（harnessModule 8 参数
  缝）。TDD 29 测试（RED 证据：路由未挂载 29/29 断言红在案 → 挂载后 29/29 绿）@Fn 锚
  M03.F01.I01-I06/I08 + M03.F02.I01/I05 + M03.F03.I12 + M03.F05.I07 + M03.F06.I05 +
  M03.F07.I05 + M03.F08.I05 全 trace；镜像树 M03.F02/F05/F06/F07/F08 五 F 行 + 14 I 行登记
  （tree_change mirror 免批，REQ-2026-046，令牌一写一焚在案）；fold-in：CHANGELOG Task 1
  条目截断残行清理（BASE 2 处→1 处）。gate L0-L5 全绿。fn map 拟加行已列报告待人批落笔
  （suite scripts/ 受保护，模型不可写）。兄弟仓同步清单：contract-test 仓 kotlin 断言面随
  本批接线（Task 6，另笔）。
- feat(impl): **M03.F03 样品/检测记录 CRUD + I11 人工改判 + M03.F01.I07 ext 整体替换落地——ktor
  域切片批 Task 2（2026-12-16，REQ-2026-046 大切片批方案 A 第二仓）**——数据缝扩 `impl/Db.kt`
  （SampleRepository/TestRecordRepository 接口 + DEFAULT_PAGE/DEFAULT_PAGE_SIZE 从 contracts 提升
  共用 + 多域 repos 同 URL R2DBC 连接复用池）+ 真实现 `impl/ExposedRepos.kt`（samples 21 列 /
  test_records 11 列 insert，idx_samples_tenant_code 撞键 23505→400，keyword 大小写不敏感
  contains，orderBy id ASC nextjs oracle 同款，ext jsonb Map/JsonObject 双向转换，PATCH 合并 /
  ext PUT 整体替换 / verdict 只覆盖+盖戳）+ `impl/SamplesApiServiceImpl.kt` /
  `impl/TestRecordsApiServiceImpl.kt`（delegate 三钉同 contracts：永不直接 respond / 每 op 首行
  requireBearer / 租户收口只吃 claim 缺失即 401；list envelope 四键回显请求值不 clamp）+
  组合根 SamplesApi()/TestRecordsApi() 挂载。**实体区 DB-First 重铸**：scaffold-entities.mjs 重跑
  （lab_dev 为 SSOT 形状；samples 摘 curing_condition/age〔2026-11-10 人裁〕、test_records 摘
  requirement_code 增 ext jsonb、created_at/updated_at timestamptz→OffsetDateTime
  timestampWithTimeZone 映射，contracts repo 同批接 Timestamps ISO 转换；inspection_ 前缀表排除
  免 no-PK fail-loud，REQ-2026-044 批② curation 保持）+ Db.kt Timestamps parse/text。TDD 32 测试
  （Samples 15 / TestRecords 14 / RED 证据 29/29 404 在案）@Fn 锚 M03.F03.I01-I11 + M03.F01.I07
  全 trace；ext 缺失→400 由生成路由 receive 层兜住（schema 校验先于存在性，5.89 语义）；镜像树
  M03/M03.F01/M03.F01.I07/M03.F03/M03.F03.I01-I11 登记（tree_change mirror 免批，REQ-2026-046，
  令牌一写一焚在案）。gate L0-L5 全绿。fn map 拟加行已列报告待人批落笔（suite scripts/ 受保护，
  模型不可写）。兄弟仓同步清单：saas-django（Task 3 同批进行中）、contract-test 仓 kotlin 断言面
  随本批接线（Task 6，另笔）。
- feat(impl): **M02.F01 合同管理五 op 落地——ktor 域切片批 Task 1（2026-12-16，REQ-2026-046
  大切片批方案 A 第二仓）**——数据缝 `impl/Db.kt`（ContractRepository 接口 + PageResult +
  DATABASE_URL→r2dbc URL 转换 + 组合根默认装配懒建）+ 真实现 `impl/ExposedRepos.kt`
  （Exposed 1.5.1 + r2dbc-postgresql suspendTransaction 协程缝；21 列 insert/copy 全列
  text，timestamp ISO-8601 字符串，idx_contracts_tenant_code 撞键 23505→400）+
  `impl/ContractsApiServiceImpl.kt`（delegate 三钉：永不直接 respond / 每 op 首行
  requireBearer / 租户收口 requireTenantId 只吃 token tenant_id claim 缺失即 401，
  list envelope 四键 page/pageSize/total/items，page=1/pageSize=20 nextjs oracle 同款，
  必填 6 项缺失→400 逐字段点名，未知 id→404 NOT_FOUND，重复删→404）+ Security.kt
  requireTenantId 缝 + 组合根 ContractsApi() 挂载 + `exposed-r2dbc` 依赖（BOM 1.5.1 同
  org 同 BOM，非新增三方件）。TDD 11 测试（list×3+租户/缺失 claim 401 边界×2、detail×2、
  create×1、update×2、delete 幂等×1）@Fn 锚 M02.F01.I01-I05 全 trace；
  镜像树 M02/M02.F01/I01-I05 登记（tree_change mirror 免批，REQ-2026-046）。
  gate L0-L5 全绿。兄弟仓同步清单：saas-django（Task 2 同批进行中）、contract-test 仓
  kotlin 断言面随本批接线（Task 6，另笔）。
- fix(kotlin): HttpSaasClients 出站 HttpClient 钉 HTTP_1_1（2026-12-15，REQ-2026-046
  baseline 批 Task 12，2026-12-15 人裁授权）——JDK 21 java.net.http.HttpClient 默认
  HTTP_2 对明文 HTTP 首请求发 h2c upgrade，Node（saas nextjs IdP）无 upgrade listener
  直接毁 socket → 502 SAAS_UNAVAILABLE「header parser received no bytes」（baseline
  盘点指纹；出站 saas IdP 全是明文 HTTP）。一行修 `.version(HTTP_1_1)`，gate L0-L5 全绿；
  live 复跑实证登录链修复（POST /api/auth/login 200 真 token，修前全 502）。
  **contract-baseline CI 接线条件已清偿（2026-12-16 Task 7 收官，见 [Unreleased] 顶部
  ci(contract-baseline) 条目）**：彼时 43 failed 全为 kotlin 侧未挂路由/形状分歧，「绿则接线」
  条件不满足挂账另起；大切片批五域挂载 + CT live 0 failed 后接线落地，双闸首航绿。
- chore(gen-shared): M06/M04 drop 过滤接入 + openapi.yaml 镜像格式归一（REQ-2026-044 批④ ADR-0062 SSOT 回归 shared，2026-12-14）——shared 6b5b6a4 全量 spec 复活 M06/M04 面，本仓 gen 源改经家族单一 filter（shared scripts/codegen/filter-openapi.py --drop-tags 8 tag）裁回批②摘面形状；src/main/resources/api-docs/openapi.yaml（verbatim yaml 拷贝件）随 PyYAML 发射器一次性格式归一（语义相等在案）。gate L0-L5 全绿（50 测试）。兄弟仓同步：8 后端栈同形状同批，swift/android/harmonyos 不进过滤波。
- feat(contract)!: **M06/M04 接口面摘除——检测能力/基础数据全域收敛 rules 仓**（REQ-2026-044 批②，ADR-0061 2026-12-13 人裁）：本仓为纯生成面摘除——gen-shared.sh 重生成摘 16 组 `api/*{Api,Delegate}.kt`（Calc/CalculationMethods/InspectionCatalog/InspectionDictionary/ParamInterfaces/ReportNameInterfaces/ReportNames/TechnicalRequirements × Api+Delegate）+ `shared/models/` 域模型 ~70 件 + `Paths.kt` 域常量 + AppDelegates/Delegates 装配收缩 + openapi.yaml 镜像；`entity/Inspection*Table.kt` 20 张 DB-First 脚手架表摘除（git rm；ContractsTable/SampleReceiptsTable/SamplesTable/TestRecordsTable 四张保留，inspection_specialty_code 列照 DB 实况留壳）。本仓仅 Auth 实装，无 M06/M04 impl/测试可摘；**镜像树本无 M06/M04 行（auth-only 登记），descope 提案 N/A**（对照 fastapi 17 行/rails 72 行镜像）。clean 编译+测试 50/50 绿（AuthNativeLogin 11/AuthRefresh 6/AuthSession 12/AuthSso 5/DocSurface 4/FnAnnotationSmoke 1/HarnessModule 2/Infra 4/JwtVerifyMatrix 4/OutboundTimeout 1），门 L0-L5 exit 0。兄弟仓同步清单：laravel/go/django 同批照单回放（同批推进中）。

- fix(kotlin): 移植 BigDecimalJsonSupport 支撑件三件套（2026-12-13，queue 件 2 lab-kotlin，
  镜像 android 正典）——gen-shared-support 单源模板 + gen-shared.sh 后处理（含 BigDecimal
  生成文件加 @file:UseContextualSerialization + 支撑件复制落位 infrastructure/）+ 组合根
  Application.kt ContentNegotiation json(Json{serializersModule=…}) 注线。
  kotlin-server 生成器对 tsp decimal 落裸 BigDecimal?（无 @Contextual），编译期即
  SERIALIZER_NOT_FOUND×6；注线后 TechnicalRequirement 三件 compileKotlin 绿 +
  解码探针实证（1e-11/0.4/1.2 精度无损，encode 走 JsonUnquotedLiteral 数字字面量）。
- chore(shared): 同步契约镜像 shared 8546aa6..4d42191——四码表 tenantId 摘键（平台级
  全局共享，2026-12-13 人裁）+ models 中文 @doc 补齐 + Calc/Print/ReportNameInterfaces
  等多波追平；gen-shared.sh 重跑幂等核绿。
- fix(deploy): **CORS origin 级 reconcile loop 补装（2026-12-10，switcher 七栈同步批收口——
  17589fd/5d0a060 遗留挂账「本仓无 origin 级 reconcile loop」销账）**
  ——deploy 脚本 append 段补四 origin 循环（vue/react/nextjs/angular，nextjs 30cdb3d
  同款形状、print e742dfa 镜像）：存量 kotlin.env 缺哪个 origin 补哪个（origin 级
  无损追加，不整值覆盖，运维手工 origin 保留）。随下次本仓 tag deploy 生效。
  同步清单：print（e742dfa loop 同款在册）、go（09667e9 已生效）、其余 lab 后端仓
  （bootstrap/append 两处形状已齐）。
- fix(deploy): **CORS 收尾批勘误——deploy 脚本两处实改 lab-angular origin（2026-12-07 追加）**
  ——前条 chore(cors)「.env.production 补本 origin，脚本 bootstrap/append 已含本域」与实况
  不符：实查 master 脚本，bootstrap printf 初值与 append_if_missing 缺省值均无
  `https://lab-angular.xiangru.uk`（当时仅 .env.production 落值；ktor 无 live 直连面，
  OPTIONS 无法实测定性）。本批实改两处：bootstrap printf 初值 + append_if_missing 缺省值
  补本 origin。**本仓无 origin 级 reconcile loop**（ktor 部署面暂无此件，随进 deploy 链批
  挂账）。**坑指纹：CHANGELOG 声称「脚本已含 origin」必须 grep 实查，勿凭叙述定性。**
  兄弟仓同步清单：lab-rails / lab-springboot / lab-aspnetcore（同款勘误）、
  lab-go / lab-laravel / lab-fastapi（CORS 同步债①②③，整仓 0 hit，另批）。
- chore(cors): **.env.production LAB_CORS_ALLOWED_ORIGINS 补 lab-angular prod origin
  （2026-12-07，angular X15 槽位进 deploy 链前置件收尾，nextjs 30cdb3d 同款）**——
  家族 L0.5 synced key 值漂移收口：nextjs .env.production 已带
  `https://lab-angular.xiangru.uk`，本仓跟进同值；deploy 脚本 bootstrap printf
  初值/append_if_missing 缺省值已含本域，origin 级 reconcile 随下次本仓 tag
  deploy 对存量 env-file 生效。兄弟仓同步清单：lab-aspnetcore / lab-rails /
  lab-springboot 同批同值（本条），lab-nextjs 30cdb3d 在册。


- chore(rename): 系统显示名统一（suite 全家族批）——「实验室管理系统」→「建筑工程实验室管理系统」；「身份平台」名称位（标题/品牌/包描述/UI 标签）→「SaaS 多租户多应用身份平台」，行文短称保留。同批兄弟仓同节奏提交。
