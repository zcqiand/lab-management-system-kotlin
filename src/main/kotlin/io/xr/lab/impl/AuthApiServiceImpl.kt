package io.xr.lab.impl

import io.jsonwebtoken.Claims
import io.ktor.server.routing.RoutingCall
import io.xr.harness.AppConfig
import io.xr.lab.shared.api.AuthApiDelegate
import io.xr.lab.shared.models.AuthLogoutRequest
import io.xr.lab.shared.models.CurrentUser
import io.xr.lab.shared.models.CurrentUserSession
import io.xr.lab.shared.models.LoginRequest
import io.xr.lab.shared.models.LoginResponse
import io.xr.lab.shared.models.MenuNode
import io.xr.lab.shared.models.MyTenant
import io.xr.lab.shared.models.OAuthResponseType
import io.xr.lab.shared.models.PermissionSet
import io.xr.lab.shared.models.RefreshTokenRequest
import io.xr.lab.shared.models.SsoCallbackRequest
import io.xr.lab.shared.models.SsoRedirect
import io.xr.lab.shared.models.SwitchTenantRequest
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.slf4j.LoggerFactory

// LAB_APP_CODE/LAB_APP_CODE_EN/appCodeForLocale 上收 SnapshotCaches.kt（B 案镜像波）
private const val DEV_PLACEHOLDER_REFRESH = "dev-placeholder"
private const val FALLBACK_ROLE = "member"
private const val FALLBACK_USER = "unknown"
private const val FALLBACK_DISPLAY_NAME = "未知用户"
private const val SAAS_STATUS_REMOVED = "removed"

/** _DEMO_PERMISSIONS 逐项镜像（fastapi auth_impl），顺序即契约——permissions 端点全量回包。 */
private val DEMO_PERMISSIONS =
    listOf(
        "contract:read",
        "contract:write",
        "sample:read",
        "sample:write",
        "report:read",
        "report:write",
        "report:issue",
        "inspection:read",
        "inspection:write",
        "audit:read",
        "*",
    )

private val logger = LoggerFactory.getLogger("io.xr.lab.impl.AuthApiServiceImpl")

/**
 * 首个非空值（空串 falsy 语义——saas displayName 可为空串，is-null 判断接不住， 家族记忆
 * saas-no-displayname-empty-string-fallback-trap）。
 */
private fun firstNonEmpty(vararg values: String?): String =
    values.firstOrNull { !it.isNullOrEmpty() } ?: ""

/** Python quote_plus 同款（空格→+）；sso 跳板 URL 参数编码。 */
private fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

/**
 * T5 会话面 tenant key 语义（大切片批 Task 5；spec B 类已定性 kotlin 是分歧方）：saas IdP 面发 UUID， 平台租户富化表持
 * tenantKey——lab 会话面（JWT claim tenant_id / tenants[].tenantId / me currentTenantId / switch-tenant
 * 匹配）一律 key，Task 1-4 域过滤按 claim=key 对 lab 表 text 列 （shared 种子真值 "acme"）。富化 miss 降级原值（与 code/name
 * 降级同链，不新增兜底语义）。 出站 saas 面保留 UUID（Ruling：HttpSaasClients.token 的 tenantId 与
 * LAB_SAAS_DEFAULT_TENANT_ID 不动，saas IdP 认 UUID）。
 */
private fun tenantKeyOf(
    uuid: String?,
    nameById: Map<String, SaasPlatformTenant>,
): String? = uuid?.let { id -> nameById[id]?.tenantKey?.takeIf { it.isNotEmpty() } ?: id }

/**
 * 登录/会话全链 op（native-login + 已废弃 login 同链 + logout + me + switch-tenant + menus + permissions +
 * refresh + SSO authorize/callback）。 登录语义镜像 fastapi auth_impl（spec §4）。
 */
class AuthApiServiceImpl(
    private val cfg: AppConfig,
    private val directory: ConfigUserDirectory,
    private val jwt: JwtIssuer,
    private val saasAuth: SaasAuthClient,
    private val saasMe: SaasMeClient,
    private val menuCache: SnapshotCache<Map<String, List<MenuNode>>>,
    private val membershipCache: SnapshotCache<List<MyTenant>>,
) : AuthApiDelegate {

  override suspend fun authLogin(loginRequest: LoginRequest, call: RoutingCall): LoginResponse =
      doLogin(loginRequest)

  override suspend fun authNativeLogin(
      loginRequest: LoginRequest,
      call: RoutingCall,
  ): LoginResponse = doLogin(loginRequest)

  override suspend fun authLogout(authLogoutRequest: AuthLogoutRequest, call: RoutingCall) {
    // 无状态登出（fastapi auth_logout 镜像）：服务端无 session store，body 的 token 不消费
  }

  override suspend fun authGetCurrentUser(call: RoutingCall): CurrentUserSession {
    val claims = requireBearer(call, jwt)
    val user = resolveUser(claims)
    val cached = membershipCache.get(user.id)
    if (cached != null) {
      return CurrentUserSession(
          user = user,
          tenants = cached,
          // 空快照回退 ""（空即空，禁 demo 兜底；终审 I2 家族级修复——first() 空列表崩 500）
          currentTenantId =
              claims.get("tenant_id") as? String ?: cached.firstOrNull()?.tenantId ?: "",
      )
    }
    // SSO 用户（目录持 saas refresh）快照 miss → 401 提示自愈，禁 demo 目录兜底（Review Focus 1）
    if (directory.getSaasRefreshToken(user.id) != null) {
      throw InvalidCredentialsError(
          "membership snapshot unavailable for user ${user.id} (cache miss); refresh required",
      )
    }
    return CurrentUserSession(
        user = user,
        tenants = directory.tenantsOf(user.username),
        // 目录兜底分支同族（Review Fix Round 1）：demo 行 tenantId 是 UUID 形，会话面兜底取
        // code（key 形）——禁 UUID 漏进 me currentTenantId（域过滤按 key 语义）
        currentTenantId = claims.get("tenant_id") as? String ?: directory.defaultTenant().code,
    )
  }

  override suspend fun authSwitchTenant(
      switchTenantRequest: SwitchTenantRequest,
      call: RoutingCall,
  ): LoginResponse {
    val claims = requireBearer(call, jwt)
    val user = resolveUser(claims)
    val tenantId = switchTenantRequest.tenantId
    val known = membershipCache.get(user.id) ?: directory.tenantsOf(user.username)
    // 会话面按 key 命中（T5）：membership 行 tenantId==code==key 形；目录 demo 行（快照 miss
    // 分支）tenantId 仍是 UUID 形字面量，靠 code 匹配命中。匹配面 tenantId/code 双侧——UUID 形
    // 输入在 demo 分支经 tenantId 匹配仍可命中（fixture 形状如此），但换发恒 target.code（key
    // 形双分支成立：membership 行 code==tenantId==key，demo 行 code 才是 key），claim 不回吐
    // UUID（Review Fix Round 1）
    val target =
        known.firstOrNull { it.tenantId == tenantId || it.code == tenantId }
            ?: throw NotFoundError("Tenant not found")
    // 命中换发：新 access 带 tenant_id=target.code（key 形——域过滤按 claim 对 lab 表 text 列）；
    // saas refresh 不透传（第 4 参 null→placeholder）
    return session(user, target.code, known, null)
  }

  override suspend fun authGetMenus(call: RoutingCall): List<MenuNode> {
    val claims = requireBearer(call, jwt)
    // B 案镜像波：快照=双树 Record<appCode, tree>，按 Accept-Language 选键；键缺失=miss 503，
    // 绝不跨键 fallback（正典 pin 点）
    val snapshot =
        menuCache.get(claims.subject)
            ?: throw MenusUnavailableError(
                "menu snapshot unavailable for user ${claims.subject}; re-login to refresh",
            )
    val appCode = menusAppCodeFrom(call.request.headers["Accept-Language"])
    return snapshot[appCode]
        ?: throw MenusUnavailableError(
            "menu snapshot unavailable for user ${claims.subject}; re-login to refresh",
        )
  }

  override suspend fun authGetPermissions(call: RoutingCall): PermissionSet {
    requireBearer(call, jwt)
    return PermissionSet(permissions = DEMO_PERMISSIONS.toList())
  }

  override suspend fun authRefresh(
      refreshTokenRequest: RefreshTokenRequest,
      call: RoutingCall,
  ): LoginResponse {
    val body = refreshTokenRequest
    if (body.refreshToken.isEmpty()) throw InvalidCredentialsError("missing refresh_token")
    val claims =
        try {
          jwt.verify(body.refreshToken)
        } catch (err: InvalidCredentialsError) {
          throw InvalidCredentialsError("invalid refresh_token: ${err.message}", err)
        }
    if (claims.get("typ") != "refresh") {
      throw InvalidCredentialsError("invalid refresh_token: not a refresh token")
    }
    val saasRefresh = claims.get("saas_refresh_token") as? String
    if (saasRefresh.isNullOrEmpty()) {
      throw InvalidCredentialsError("invalid refresh_token: missing saas_refresh_token claim")
    }
    // saas 出站失败全包 401（前端触发重登）——whoami/listMyTenants 不包（fastapi 同款，出站 502 语义保留）
    val token =
        try {
          saasAuth.token("refresh_token", refreshToken = saasRefresh)
        } catch (err: UnauthorizedClientError) {
          throw InvalidCredentialsError("saas refresh failed: ${err.message}", err)
        } catch (err: InvalidGrantError) {
          throw InvalidCredentialsError("saas refresh failed: ${err.message}", err)
        } catch (err: SaasUpstreamError) {
          throw InvalidCredentialsError("saas refresh failed: ${err.message}", err)
        }
    val saasUser = saasMe.whoami(token.accessToken)
    val memberships = saasMe.listMyTenants(token.accessToken)
    val labUser = upsertByEmail(saasUser)
    // rotate-once：新 saas refresh 必须写回目录（Review Focus 3）
    directory.setSaasRefreshToken(labUser.id, token.refreshToken)
    cacheMenus(labUser.id, token.accessToken)
    val tenants = tenantsFrom(memberships, fetchTenantNames(labUser.id, token.accessToken))
    membershipCache.put(labUser.id, tenants)
    return session(labUser, claims.get("tenant_id") as? String, tenants, token.refreshToken)
  }

  override suspend fun authSsoAuthorize(
      @Suppress("UnusedParameter") responseType: OAuthResponseType,
      @Suppress("UnusedParameter") clientId: String,
      redirectUri: String,
      state: String,
      call: RoutingCall,
  ): SsoRedirect {
    // service 只消费 redirect_uri + state（responseType/clientId 参数被忽略——AuthController 镜像，
    // URL 里的 client_id 取 config 不取 query）。ADR-0019：redirect_uri 由前端发起，缺失 fail-fast 禁兜 env
    if (redirectUri.isBlank()) throw BadRequestError("missing redirect_uri")
    val authorizeUrl =
        "${cfg.effectiveLoginUrl}/login" +
            "?redirect_uri=${urlEncode(redirectUri)}" +
            "&state=${urlEncode(state)}" +
            "&client_id=${urlEncode(cfg.saasClientId)}"
    return SsoRedirect(authorizeUrl = authorizeUrl, state = state)
  }

  override suspend fun authSsoCallback(
      ssoCallbackRequest: SsoCallbackRequest,
      call: RoutingCall,
  ): LoginResponse {
    // 契约 redirectUri 必填（validate() 已拦）；grantType 参数不消费，恒 authorization_code（fastapi 镜像）
    val token =
        saasAuth.token(
            "authorization_code",
            code = ssoCallbackRequest.code,
            redirectUri = ssoCallbackRequest.redirectUri,
        )
    val saasUser = saasMe.whoami(token.accessToken)
    val memberships = saasMe.listMyTenants(token.accessToken)
    val labUser = upsertByEmail(saasUser)
    // 瞬时 accessToken 窗口顺手拉齐快照 + rotate-once；失败只 warn 不阻塞登录
    cacheMenus(labUser.id, token.accessToken)
    directory.setSaasRefreshToken(labUser.id, token.refreshToken)
    // 富化表提前落 val：session 选择点与 tenantsFrom 共用同一张（Task 6 范围扩展）
    val nameById = fetchTenantNames(labUser.id, token.accessToken)
    val tenants = tenantsFrom(memberships, nameById)
    membershipCache.put(labUser.id, tenants)
    // session 选择点 key 化（Task 6 范围扩展，Task 5 carry）：whoami.currentTenantId 是
    // saas 面 UUID，直发 claim 会在 T5 key 语义下令域过滤静默落空——经 tenantKeyOf 走
    // 富化表解析（miss 降级原值，与 doLogin/tenantsFrom 同链，不新增兜底语义）
    return session(
        labUser,
        tenantKeyOf(saasUser.currentTenantId, nameById),
        tenants,
        token.refreshToken,
    )
  }

  private suspend fun doLogin(request: LoginRequest?): LoginResponse {
    val username = request?.username?.trim() ?: ""
    val password = request?.password ?: ""
    if (username.isEmpty() || password.isEmpty()) {
      throw BadRequestError("username and password are required")
    }
    // 步骤 2（REQ-2026-023）：账密校验代理 saas IdP。saas 4xx→401（不透传）；5xx/不可达→502
    val saasLogin = proxySaasLogin(username, password)
    val saasUser = saasLogin.user
    val userId = firstNonEmpty(saasUser?.id, saasLogin.userId, FALLBACK_USER)
    // 步骤 3：租户富化——瞬时 accessToken 拉平台租户名；失败降级 code=name=tenantId
    val nameById = fetchTenantNames(userId, saasLogin.accessToken)
    val tenants = tenantsFromLogin(saasLogin.availableTenants, nameById)
    // 步骤 4：CurrentUser 回退链（空串 falsy）
    val user =
        CurrentUser(
            id = userId,
            username = firstNonEmpty(saasUser?.username, saasUser?.email, FALLBACK_USER),
            displayName =
                firstNonEmpty(
                    saasUser?.displayName,
                    saasUser?.username,
                    saasUser?.email,
                    FALLBACK_DISPLAY_NAME,
                ),
            roleCode = tenants.firstOrNull()?.roleIds?.firstOrNull() ?: FALLBACK_ROLE,
        )
    // 步骤 5：服务账号菜单快照（失败不阻塞登录；miss 时 Phase 5 menus 503）
    cacheMenusWithServiceAccount(user.id)
    // 步骤 6：membership 快照 + 目录 upsert（5.120 家族裁定镜像 fastapi auth_impl:143：
    // upsert 第二参兼作键与 username，首选 username——email-first 曾让 me 报 email 而
    // login 报 username，CT auth-me 全等面分歧；email 缺失才降级）
    membershipCache.put(user.id, tenants)
    directory.upsert(
        user.id,
        firstNonEmpty(user.username, saasUser?.email),
        user.displayName,
        user.roleCode,
    )
    // 步骤 7：lab 自家 JWT 重签；refresh 恒 dev-placeholder（密码路径不透传 saas refreshToken）。
    // 租户空列表保持空（终审 Important：fastapi `tenants if tenants is not None` 镜像——
    // 空即空，禁回落 demo 字面量，suite-hard-rules §3 同族）
    return session(
        user,
        // 会话面 key 语义（T5）：saas 面发的 UUID 经富化表解析成 tenantKey 进 JWT claim——
        // Task 1-4 域过滤按 claim 对 lab 表 tenant_id text 列（shared 种子 "acme"）
        tenantKeyOf(saasLogin.currentTenantId, nameById) ?: tenants.firstOrNull()?.tenantId,
        tenants,
        null,
    )
  }

  private suspend fun proxySaasLogin(username: String, password: String): SaasLoginResponse =
      try {
        saasAuth.userLogin(username, password)
      } catch (err: UnauthorizedClientError) {
        throw InvalidCredentialsError("Invalid username or password", cause = err)
      } catch (err: InvalidGrantError) {
        throw InvalidCredentialsError("Invalid username or password", cause = err)
      } catch (err: SaasUpstreamError) {
        throw SaasIdpUnavailableError("saas IdP unavailable: ${err.message}", cause = err)
      }

  /**
   * 富化 best-effort：任何出站失败都降级空表（Review Focus 3），登录照常 200。吞异常是本函数的语义本身， 但降级必须落 warn（5.110④ M3
   * 收口——fastapi `_fetch_tenant_names` 有 log.warning 镜像，静默丢真名 不可排障），降级行为由测试钉死。
   */
  @Suppress("SwallowedException")
  private suspend fun fetchTenantNames(
      userId: String,
      accessToken: String,
  ): Map<String, SaasPlatformTenant> =
      try {
        saasMe.listPlatformTenants(accessToken).associateBy { it.id }.filterKeys { it.isNotEmpty() }
      } catch (err: UnauthorizedClientError) {
        logger.warn("tenant name lookup failed for user {}: {}", userId, err.message)
        emptyMap()
      } catch (err: InvalidGrantError) {
        logger.warn("tenant name lookup failed for user {}: {}", userId, err.message)
        emptyMap()
      } catch (err: SaasUpstreamError) {
        logger.warn("tenant name lookup failed for user {}: {}", userId, err.message)
        emptyMap()
      }

  private fun tenantsFromLogin(
      availableTenants: List<SaasAvailableTenant>,
      nameById: Map<String, SaasPlatformTenant>,
  ): List<MyTenant> =
      availableTenants
          .filter { it.tenantId.isNotEmpty() && it.status != SAAS_STATUS_REMOVED }
          .map { t ->
            val enriched = nameById[t.tenantId]
            val key = tenantKeyOf(t.tenantId, nameById) ?: t.tenantId
            MyTenant(
                // 会话面 key 语义：tenantId==code==key（T5；UUID 仅 saas IdP 面内部流转）
                tenantId = key,
                code = key,
                name = enriched?.name?.takeIf { it.isNotEmpty() } ?: t.tenantId,
                roleIds = t.roleIds.toList(),
            )
          }

  /** 登录链：服务账号 token 换菜单快照——try/catch 只罩 serviceLogin，拉取失败由 cacheMenus 罩。 */
  private suspend fun cacheMenusWithServiceAccount(userId: String) {
    val token =
        try {
          saasAuth.serviceLogin()
        } catch (err: UnauthorizedClientError) {
          logMenuFailure(userId, err)
          null
        } catch (err: InvalidGrantError) {
          logMenuFailure(userId, err)
          null
        } catch (err: SaasUpstreamError) {
          logMenuFailure(userId, err)
          null
        } ?: return
    cacheMenus(userId, token.accessToken)
  }

  /** 瞬时用户 token 窗口的菜单快照（refresh/SSO 链共用；失败只 warn 不阻塞）。 */
  private suspend fun cacheMenus(userId: String, accessToken: String) {
    try {
      val menuMap = saasMe.listMyMenusMap(accessToken)
      // B 案镜像（2026-12-29，正典=lab-nextjs menu-snapshot.ts）：一次拉整 Map，全部 appCode 键都落存；
      // saas 缺的键如实存空树（不跨键 fallback——键缺失才是 miss）。五语补全（2026-12-31）：双键扩六键
      // （base + 五 per-locale 孪生）
      val keys = java.util.LinkedHashSet<String>()
      keys.add(LAB_APP_CODE)
      keys.addAll(PER_LOCALE_APP_CODES)
      menuCache.put(userId, keys.associateWith { key -> mapSaasMenus(menuMap[key] ?: emptyList()) })
    } catch (err: UnauthorizedClientError) {
      logMenuFailure(userId, err)
    } catch (err: InvalidGrantError) {
      logMenuFailure(userId, err)
    } catch (err: SaasUpstreamError) {
      logMenuFailure(userId, err)
    }
  }

  /** email 键 upsert 自愈（新部署/重启目录空时兜住 SSO/refresh 链；角色镜像 springboot 固定 "viewer"）。 */
  private fun upsertByEmail(saasUser: SaasCurrentUser): CurrentUser =
      directory.findByEmail(saasUser.email)
          ?: directory.upsert(saasUser.id, saasUser.email, saasUser.displayName, "viewer")

  /**
   * membership 行 → MyTenant（refresh/SSO 链；富化命中替换 tenantId/code/key 形 + name，miss 降级 原 tenantId——会话面
   * key 语义与登录链同构，T5）。
   */
  private fun tenantsFrom(
      memberships: List<SaasTenantMembership>,
      nameById: Map<String, SaasPlatformTenant>,
  ): List<MyTenant> =
      memberships
          .filter { it.tenantId.isNotEmpty() }
          .map { m ->
            val enriched = nameById[m.tenantId]
            val key = tenantKeyOf(m.tenantId, nameById) ?: m.tenantId
            MyTenant(
                tenantId = key,
                code = key,
                name = enriched?.name?.takeIf { it.isNotEmpty() } ?: m.tenantId,
                roleIds = m.roleIds.toList(),
            )
          }

  /** best-effort 失败只 warn 不抛（Review Focus 3）；Phase 4 纯 no-op，本切片随日志框架兑现。 */
  private fun logMenuFailure(userId: String, err: RuntimeException) {
    logger.warn("menu snapshot fetch failed for user {}: {}", userId, err.message)
  }

  /** sub 三路查目录（id→email→username，fastapi resolve_user 镜像）；全空 = 401。 */
  private fun resolveUser(claims: Claims): CurrentUser {
    val sub = claims.subject ?: ""
    if (sub.isEmpty()) throw InvalidCredentialsError("missing sub claim")
    return directory.findById(sub)
        ?: directory.findByEmail(sub)
        ?: directory.findByUsername(sub)
        ?: throw InvalidCredentialsError("unknown user: $sub")
  }

  private fun session(
      user: CurrentUser,
      tenantId: String?,
      tenants: List<MyTenant>,
      saasRefreshToken: String?,
  ): LoginResponse =
      LoginResponse(
          token = jwt.issue(user.id, tenantId),
          // saas refresh 透传进 JWT claim（refresh/SSO 链，T4/T5）；密码路径 null/空串→dev-placeholder
          // （fastapi `_session` falsy `if x else` 镜像；空串 400 边由 JwtIssuer 兜，M2）
          refreshToken =
              jwt.issueRefresh(
                  user.id,
                  saasRefreshToken?.takeIf { it.isNotEmpty() } ?: DEV_PLACEHOLDER_REFRESH,
              ),
          user = user,
          // 空列表保持空（fastapi `_session` 镜像：密码路径空即空，禁 demo 兜底）；
          // directory.tenantsOf 仍留作 SSO 路径（Phase 5）的 mirror 面
          tenants = tenants,
      )
}
