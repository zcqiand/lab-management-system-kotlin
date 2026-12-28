package io.xr.harness

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.resources.Resources
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.xr.lab.impl.AuthApiServiceImpl
import io.xr.lab.impl.BadRequestError
import io.xr.lab.impl.ConfigUserDirectory
import io.xr.lab.impl.ContractRepository
import io.xr.lab.impl.ContractsApiServiceImpl
import io.xr.lab.impl.HttpSaasAuthClient
import io.xr.lab.impl.HttpSaasMeClient
import io.xr.lab.impl.InvalidCredentialsError
import io.xr.lab.impl.InvalidGrantError
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.MenusUnavailableError
import io.xr.lab.impl.NotFoundError
import io.xr.lab.impl.ReceiptRepository
import io.xr.lab.impl.ReceiptsApiServiceImpl
import io.xr.lab.impl.SaasAuthClient
import io.xr.lab.impl.SaasIdpUnavailableError
import io.xr.lab.impl.SaasMeClient
import io.xr.lab.impl.SaasUpstreamError
import io.xr.lab.impl.SampleRepository
import io.xr.lab.impl.SamplesApiServiceImpl
import io.xr.lab.impl.SnapshotCache
import io.xr.lab.impl.SummaryApiServiceImpl
import io.xr.lab.impl.SummaryRepository
import io.xr.lab.impl.TestRecordRepository
import io.xr.lab.impl.TestRecordsApiServiceImpl
import io.xr.lab.impl.UnauthorizedClientError
import io.xr.lab.impl.contractsRepository
import io.xr.lab.impl.receiptRepository
import io.xr.lab.impl.sampleRepository
import io.xr.lab.impl.summaryRepository
import io.xr.lab.impl.testRecordRepository
import io.xr.lab.shared.api.AuthApi
import io.xr.lab.shared.api.ContractsApi
import io.xr.lab.shared.api.ReceiptsApi
import io.xr.lab.shared.api.SamplesApi
import io.xr.lab.shared.api.SummaryApi
import io.xr.lab.shared.api.TestRecordsApi
import io.xr.lab.shared.infrastructure.AppDelegates
import io.xr.lab.shared.infrastructure.BadParameterException
import io.xr.lab.shared.infrastructure.BigDecimalJsonSupport
import io.xr.lab.shared.infrastructure.delegates
import io.xr.lab.shared.models.ErrorResponse
import io.xr.lab.shared.models.MenuNode
import io.xr.lab.shared.models.MyTenant
import io.xr.lab.shared.models.OAuthResponseType
import java.net.URI
import kotlinx.serialization.json.Json

/**
 * 组合根：基础件装配 + delegates 挂载（ADR-0047）。测试注入 fake 客户端/fake repo（mock-friendly 无网无库——域 repos 的 R2DBC
 * 真连接只在默认参数路径构造）；未挂载的其余域 API （frontend-bind-meta/print）走接口默认 500——显式未实现（决策 2）。
 */
// 组合根 9 参数（contracts/samples/testRecords/receipts/summary 五域 repos 注入缝）超出 detekt 默认
// 6——组合根装配函数豁免是惯例（参数全是带默认值的缝）
@Suppress("LongParameterList")
fun Application.harnessModule(
    cfg: AppConfig,
    saasAuth: SaasAuthClient = HttpSaasAuthClient(cfg),
    saasMe: SaasMeClient = HttpSaasMeClient(cfg),
    directory: ConfigUserDirectory = ConfigUserDirectory(),
    contracts: ContractRepository = contractsRepository(cfg.databaseUrl),
    samples: SampleRepository = sampleRepository(cfg.databaseUrl),
    testRecords: TestRecordRepository = testRecordRepository(cfg.databaseUrl),
    receipts: ReceiptRepository = receiptRepository(cfg.databaseUrl),
    summary: SummaryRepository = summaryRepository(cfg.databaseUrl),
) {
  val jwt = JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)
  val menuCache = SnapshotCache.create<Map<String, List<MenuNode>>>()
  val membershipCache = SnapshotCache.create<List<MyTenant>>()

  // decimal 支撑件注线（2026-12-13 techreq decimal 契约批，queue 件 2 lab-kotlin，镜像 android）：
  // 生成区 BigDecimal 字段经文件级 UseContextualSerialization 兜底到本 module 的 contextual serializer
  // ignoreUnknownKeys：CT write 探针面（oracle nextjs 对契约外键不 400，死 id 恒 404——
  // sample-receipts-write/samples-write/test-records-write PUT
  // {clientName|spec|data.value|inspectorUserId}
  // 形状）；kotlinx 默认严格解码曾把 PUT 契约外键打成 400 抢在存在性检查之前。只放行未知键，
  // 不放松类型/必填校验。
  install(ContentNegotiation) {
    json(
        Json {
          ignoreUnknownKeys = true
          serializersModule = BigDecimalJsonSupport.module
        }
    )
  }
  // 生成区 AuthApi 用 typed routing（post<Paths.…>），必须装 Resources 插件
  // （saas Phase 3 教训：缺它 = MissingApplicationPluginException 500）
  install(Resources)
  installCors(cfg)
  installErrorMapping()
  // auth impl 提到局部 val：delegates 槽与 sso/authorize 手写路由共用同一实例（Task 6）
  val authImpl =
      AuthApiServiceImpl(
          cfg,
          directory,
          jwt,
          saasAuth,
          saasMe,
          menuCache,
          membershipCache,
      )
  delegates(
      AppDelegates(
          authApiDelegate = authImpl,
          contractsApiDelegate = ContractsApiServiceImpl(jwt, contracts),
          samplesApiDelegate = SamplesApiServiceImpl(jwt, samples),
          testRecordsApiDelegate = TestRecordsApiServiceImpl(jwt, testRecords),
          receiptsApiDelegate = ReceiptsApiServiceImpl(jwt, receipts),
          summaryApiDelegate = SummaryApiServiceImpl(jwt, summary),
      )
  )
  routing {
    // 家族探活契约形状：GET /health → {"ok":true,"mode":"ktor"}
    get("/health") { call.respondText("""{"ok":true,"mode":"ktor"}""") }
    // Swagger 文档面（REQ-2026-003，saas 同款）：基础设施端点，不进契约面/功能树
    // （与 /health 同模式，springboot/aspnetcore「根路径跳文档」先例）。内容=shared
    // 契约生成物（resources/api-docs/，gen-shared.sh 落盘），零手写注解零漂移。
    get("/") { call.respondRedirect("/api-docs") }
    staticResources("/api-docs", "api-docs")
    // webjar 指纹 ×2（REQ-2026-003，saas 同款）：① basePackage 按 Java 包名点分，
    // 版本号写进 basePackage 会被劈成 5/34/0 → 404；② 版本段也不能写进 remotePath——
    // tailcard 只捕获 remotePath 之后的段。正确形态 = 路由挂前缀、版本走请求 URL
    // （/swagger-ui/5.34.0/...，webjar 原生布局）。bump swagger-ui-dist 时同 commit
    // 改 build.gradle 依赖与本注释、api-docs/index.html 两处引用。
    staticResources("/swagger-ui", "META-INF/resources/webjars/swagger-ui-dist")
    // C 类 sso/authorize snake_case 绑定修复（大切片批 Task 6）：生成区
    // Paths.authSsoAuthorize 属性 camelCase，ktor Resources 按属性名绑 query——契约
    // wire 名是 snake_case（openapi 四参数 required=true，CT 探针 auth-read.test.ts
    // 同款），进不了对应属性 → redirect_uri blank → 400。修复落组合根手写路由（生成区
    // 禁动）：queryParameters 原名直取后调同一 delegate。本路由注册序先于 AuthApi()
    // 生成 Resources 路由（同路径双注册，解析次序 Task 6 报告实证）；camelCase 请求读
    // 同义双拼写降级，两侧行为等价不破既有 AuthSsoTest。契约 required=true 同口径
    // fail-fast（redirect_uri blank 由 impl 钉 env 禁兜，ADR-0019）；白名单外的未知
    // query 参数宽容（Review Focus 5，仍 200）。handler 体抽私函数（detekt
    // ThrowsCount：装配函数 throw 预算 2，fail-fast 查参不下放装配面）。
    get("/api/auth/sso/authorize") { ssoAuthorizeJump(authImpl) }
    AuthApi()
    // M02.F01 合同管理（域切片批 Task 1）：delegates 槽 + impl 缝见 AppDelegates/ContractsApiServiceImpl
    ContractsApi()
    // M03.F03 样品 CRUD + M03.F01.I07 ext 整体替换（域切片批 Task 2）：同 contracts 三段式
    SamplesApi()
    // M03.F03 检测记录 CRUD + I11 改判（域切片批 Task 2）：同 contracts 三段式
    TestRecordsApi()
    // M03 接样单 CRUD/act 全 14 op（域切片批 Task 3）：同 contracts 三段式
    ReceiptsApi()
    // M05 数据统计两 op（域切片批 Task 4）：同 contracts 三段式
    SummaryApi()
  }
}

fun main() {
  val cfg = appConfigFromEnv()
  embeddedServer(Netty, port = cfg.serverPort) { harnessModule(cfg) }.start(wait = true)
}

/**
 * sso/authorize 手写路由 handler（Task 6 C 类）：queryParameters 原名（snake_case）直取、 camelCase
 * 读同义双拼写降级；response_type/client_id/state 缺失 fail-fast 400（契约 required=true 同口径，禁 env
 * 兜底）、response_type 非法值 400；redirect_uri 只透传—— blank/缺失由 impl fail-fast 400（ADR-0019 禁兜
 * ssoCallbackRedirect）。
 */
// fail-fast 查参四出口（缺 response_type/client_id/state + response_type 非法）是 required=true
// 契约的校验形状本身，合并会吃掉逐参可辨的 400 message（ExposedRepos SQLSTATE 映射同款豁免先例）
@Suppress("ThrowsCount")
private suspend fun RoutingContext.ssoAuthorizeJump(authImpl: AuthApiServiceImpl) {
  val q = call.request.queryParameters
  val responseTypeRaw =
      q["response_type"] ?: q["responseType"] ?: throw BadRequestError("missing response_type")
  val responseType = runCatching {
    OAuthResponseType.fromValue(responseTypeRaw)
  }
      .getOrElse { throw BadRequestError("invalid response_type") }
  val clientId = q["client_id"] ?: q["clientId"] ?: throw BadRequestError("missing client_id")
  val redirectUri = q["redirect_uri"] ?: q["redirectUri"] ?: ""
  val state = q["state"] ?: throw BadRequestError("missing state")
  call.respond(authImpl.authSsoAuthorize(responseType, clientId, redirectUri, state, call))
}

/** CORS 白名单（LAB_CORS_ALLOWED_ORIGINS，fastapi CORSMiddleware 同语义）。 */
private fun Application.installCors(cfg: AppConfig) {
  install(CORS) {
    cfg.corsOrigins.forEach { raw ->
      val origin = URI(raw)
      // ktor 3.6 allowHost 无 ports 参数（javap + 源码实证）：端口拼进 host 串
      // （host 按 Origin 头里的 host:port 形态匹配）；Origin 不带显式端口 = 默认端口
      val host = if (origin.port == -1) (origin.host ?: "") else "${origin.host}:${origin.port}"
      allowHost(host = host, schemes = listOf(origin.scheme))
    }
    // fastapi CORSMiddleware 口径（终审 Important 对齐）：allow_methods 含 CRUD 写动词
    // （ktor 默认只有 GET/POST/HEAD，Phase 5 跨域 PUT/PATCH/DELETE 会被浏览器拦）、
    // allow_credentials=true；headers 维持 Authorization/Content-Type 显式集
    allowMethod(HttpMethod.Put)
    allowMethod(HttpMethod.Patch)
    allowMethod(HttpMethod.Delete)
    allowCredentials = true
    allowHeader(HttpHeaders.Authorization)
    allowHeader(HttpHeaders.ContentType)
  }
}

/** 错误只走异常映射（ADR-0047 决策 1：impl 永不直接 respond，防双 respond 崩）。 */
private fun Application.installErrorMapping() {
  install(StatusPages) {
    installInfraHandlers()
    installOutboundHandlers()
    exception<Throwable> { call, _ ->
      call.respond(
          HttpStatusCode.InternalServerError,
          ErrorResponse(code = "INTERNAL", message = "internal error"),
      )
    }
  }
}

/** 基础异常族：凭据/不可达/未找到/菜单 503/请求体三态。 */
private fun StatusPagesConfig.installInfraHandlers() {
  // message 透传（5.110② M1 收口，saas 5.116① 同款）：fastapi/rails/springboot 全透传，
  // "cache miss; refresh required" 自愈提示前端可辨；固定 "invalid credentials" 是超集漂移
  exception<InvalidCredentialsError> { call, cause ->
    call.respond(
        HttpStatusCode.Unauthorized,
        ErrorResponse(
            code = "INVALID_CREDENTIALS",
            message = cause.message ?: "invalid credentials",
        ),
    )
  }
  // saas IdP 5xx/不可达 → 502（REQ-2026-023 五仓统一）
  exception<SaasIdpUnavailableError> { call, cause ->
    call.respond(
        HttpStatusCode.BadGateway,
        ErrorResponse(code = "SAAS_UNAVAILABLE", message = cause.message ?: "saas unavailable"),
    )
  }
  exception<NotFoundError> { call, cause ->
    call.respond(
        HttpStatusCode.NotFound,
        ErrorResponse(code = "NOT_FOUND", message = cause.message ?: "not found"),
    )
  }
  // 菜单快照 miss → 503 可恢复临时态（fastapi MENUS_UNAVAILABLE 镜像）
  exception<MenusUnavailableError> { call, cause ->
    call.respond(
        HttpStatusCode.ServiceUnavailable,
        ErrorResponse(code = "MENUS_UNAVAILABLE", message = cause.message ?: "menus unavailable"),
    )
  }
  exception<BadRequestError> { call, cause ->
    call.respond(
        HttpStatusCode.BadRequest,
        ErrorResponse(code = "BAD_REQUEST", message = cause.message ?: "bad request"),
    )
  }
  // 生成区 validate() 对契约约束违反抛 BadParameterException——形状并入 BAD_REQUEST
  exception<BadParameterException> { call, cause ->
    call.respond(
        HttpStatusCode.BadRequest,
        ErrorResponse(code = "BAD_REQUEST", message = cause.message ?: "bad request"),
    )
  }
  exception<BadRequestException> { call, _ ->
    call.respond(
        HttpStatusCode.BadRequest,
        ErrorResponse(code = "BAD_REQUEST", message = "malformed request body"),
    )
  }
}

/**
 * 出站归类的裸异常直接漏到映射层（refresh/SSO 链不二次包装）——fastapi errors.py ApiError 状态镜像：401→INVALID_CREDENTIALS 族、其他
 * 4xx→400 INVALID_GRANT（detail 走 body 留痕）、 5xx/不可达→502 SAAS_UPSTREAM_ERROR。
 */
private fun StatusPagesConfig.installOutboundHandlers() {
  exception<UnauthorizedClientError> { call, cause ->
    call.respond(
        HttpStatusCode.Unauthorized,
        ErrorResponse(
            code = "INVALID_CREDENTIALS",
            message = cause.message ?: "invalid credentials",
        ),
    )
  }
  exception<InvalidGrantError> { call, cause ->
    call.respond(
        HttpStatusCode.BadRequest,
        ErrorResponse(code = "INVALID_GRANT", message = cause.message ?: "invalid grant"),
    )
  }
  exception<SaasUpstreamError> { call, cause ->
    call.respond(
        HttpStatusCode.BadGateway,
        ErrorResponse(
            code = "SAAS_UPSTREAM_ERROR",
            message = cause.message ?: "saas upstream error",
        ),
    )
  }
}
