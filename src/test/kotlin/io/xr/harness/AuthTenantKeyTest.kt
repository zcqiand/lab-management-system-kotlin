package io.xr.harness

import io.jsonwebtoken.Jwts
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.SaasAuthClient
import io.xr.lab.impl.SaasAvailableTenant
import io.xr.lab.impl.SaasCurrentUser
import io.xr.lab.impl.SaasLoginResponse
import io.xr.lab.impl.SaasLoginUser
import io.xr.lab.impl.SaasMeClient
import io.xr.lab.impl.SaasMenuNode
import io.xr.lab.impl.SaasPlatformTenant
import io.xr.lab.impl.SaasTenantMembership
import io.xr.lab.impl.SaasToken
import io.xr.lab.impl.SaasUpstreamError
import io.xr.lab.shared.models.LoginResponse
import java.util.Date
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * T5 会话面 tenantId UUID→key 语义（大切片批方案 A 第二仓 Task 5；spec B 类已定性 kotlin 是 分歧方）。lab 会话面一律 key：login 响应
 * tenants[].tenantId==tenants[].code（shared 种子 真值 key 形，lab-seed-tenant-literal 收口批）+ JWT claim
 * tenant_id=key + me currentTenantId=key
 * + switch-tenant 按 key 命中；UUID 仅出站 saas 面（Ruling：HttpSaasClients.token 的 tenantId 与
 *   LAB_SAAS_DEFAULT_TENANT_ID 不动，saas IdP 认 UUID）。saas IdP 全走 fake（无网）。 claim 缺失/不可解析 → 401 不回退
 *   demo 目录（T1 requireTenantId seam，Review Focus 2）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthTenantKeyTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  private class FakeSaasAuth(
      private val login: () -> SaasLoginResponse = { throw SaasUpstreamError("no stub") },
  ) : SaasAuthClient {
    override suspend fun userLogin(username: String, password: String): SaasLoginResponse = login()

    override suspend fun serviceLogin(): SaasToken = throw SaasUpstreamError("no stub")

    override suspend fun token(
        grantType: String,
        code: String?,
        refreshToken: String?,
        redirectUri: String?,
    ): SaasToken = throw SaasUpstreamError("no stub")
  }

  private class FakeSaasMe(
      private val tenants: () -> List<SaasPlatformTenant> = { emptyList() },
  ) : SaasMeClient {
    override suspend fun listPlatformTenants(accessToken: String): List<SaasPlatformTenant> =
        tenants()

    override suspend fun listMyMenus(accessToken: String, appCode: String): List<SaasMenuNode> =
        emptyList()

    override suspend fun whoami(accessToken: String): SaasCurrentUser =
        throw SaasUpstreamError("no stub")

    override suspend fun listMyTenants(accessToken: String): List<SaasTenantMembership> =
        throw SaasUpstreamError("no stub")
  }

  /** saas IdP 桩：租户以 UUID 形下发（saas IdP 认 UUID），平台租户表富化 tenantKey=key 形。 */
  private val uuidLogin: () -> SaasLoginResponse = {
    SaasLoginResponse(
        user = SaasLoginUser(id = "saas-u-1", username = "alice", email = "alice@lab"),
        availableTenants =
            listOf(
                SaasAvailableTenant(
                    tenantId = "TENANT-001",
                    roleIds = listOf("admin"),
                    status = "active",
                ),
                SaasAvailableTenant(
                    tenantId = "TENANT-002",
                    roleIds = listOf("viewer"),
                    status = "active",
                ),
            ),
        accessToken = "saas-at",
        userId = "saas-u-1",
        currentTenantId = "TENANT-001",
    )
  }

  /** 富化桩：TENANT-001→acme、TENANT-002→beta（key 形；shared 种子真值同形状）。 */
  private val keyEnrichment: () -> List<SaasPlatformTenant> = {
    listOf(
        SaasPlatformTenant(id = "TENANT-001", name = "市住建工程质量检测中心", tenantKey = "acme"),
        SaasPlatformTenant(id = "TENANT-002", name = "区检测站", tenantKey = "beta"),
    )
  }

  /** 单应用作用域：一个 testApplication 挂一个 harnessModule，块内多请求共享内存快照。 */
  private fun <T : Any> withApp(block: suspend (HttpClient) -> T): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeSaasAuth(login = uuidLogin), FakeSaasMe(tenants = keyEnrichment))
        }
        result = block(client)
      }
    }
    return result
  }

  private suspend fun HttpClient.postJson(
      path: String,
      body: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp =
        post(path) {
          contentType(ContentType.Application.Json)
          setBody(body)
          token?.let { header("Authorization", "Bearer $it") }
        }
    return resp.status to resp.bodyAsText()
  }

  private suspend fun HttpClient.getWith(
      path: String,
      token: String,
  ): Pair<HttpStatusCode, String> {
    val resp = get(path) { header("Authorization", "Bearer $token") }
    return resp.status to resp.bodyAsText()
  }

  private suspend fun HttpClient.loginForToken(): String {
    val (_, body) = postJson("/api/auth/native-login", """{"username":"alice","password":"x"}""")
    return Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
  }

  // === login（M01.F05.I06）：响应 tenants[].tenantId==code（key）+ JWT claim tenant_id=key ===

  @Test
  @Fn(["M01.F05.I06"])
  fun `login session face is tenant key not uuid`() {
    val (status, body) =
        withApp { client ->
          client.postJson("/api/auth/native-login", """{"username":"alice","password":"x"}""")
        }
    assertEquals(HttpStatusCode.OK, status)
    val dto = Json.decodeFromString<LoginResponse>(body)
    // 会话面 key 语义：tenants[].tenantId == tenants[].code（富化 tenantKey），UUID 不落会话面
    assertEquals(listOf("acme", "beta"), dto.tenants.map { it.tenantId })
    dto.tenants.forEach { assertEquals(it.code, it.tenantId, "tenantId 必须等于 code（key 形）") }
    assertTrue(!dto.tenants.any { it.tenantId.startsWith("TENANT-") }, "UUID 形不得落会话面: $body")
    // JWT claim tenant_id=key（Task 1-4 域过滤按 claim 对 lab 表 text 列）
    val token = Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
    assertEquals("acme", jwt.verify(token).get("tenant_id", String::class.java))
  }

  // === me（M00.F01.I01）：currentTenantId 为 key ===

  @Test
  @Fn(["M00.F01.I01"])
  fun `me currentTenantId is tenant key`() {
    val (status, body) =
        withApp { client ->
          val token = client.loginForToken()
          client.getWith("/api/auth/me", token)
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = Json.parseToJsonElement(body).jsonObject
    assertEquals("acme", obj["currentTenantId"]!!.jsonPrimitive.content)
    assertEquals(
        listOf("acme", "beta"),
        obj["tenants"]!!.jsonArray.map { it.jsonObject["tenantId"]!!.jsonPrimitive.content },
    )
  }

  @Test
  @Fn(["M00.F01.I01"])
  fun `me cache miss directory fallback currentTenantId is key`() {
    // Review Fix Round 1：defaultTenant() 兜底分支同族——demo 行 tenantId 是 UUID 形，
    // 会话面兜底必须取 code（key 形），禁 UUID 漏进 me currentTenantId
    val (status, body) =
        withApp { client -> client.getWith("/api/auth/me", jwt.issue("USER-A", null)) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = Json.parseToJsonElement(body).jsonObject
    assertEquals("city-lab", obj["currentTenantId"]!!.jsonPrimitive.content)
  }

  // === switch-tenant（M00.F02.I01）：按 key 命中；UUID 形不再命中 ===

  @Test
  @Fn(["M00.F02.I01"])
  fun `switch tenant by key reissues key claim`() {
    val (status, body) =
        withApp { client ->
          val token = client.loginForToken()
          client.postJson("/api/auth/switch-tenant", """{"tenantId":"beta"}""", token)
        }
    assertEquals(HttpStatusCode.OK, status)
    val token = Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
    assertEquals("beta", jwt.verify(token).get("tenant_id", String::class.java))
  }

  @Test
  @Fn(["M00.F02.I01"])
  fun `switch tenant on cache miss directory branch reissues key claim`() {
    // Review Fix Round 1：无登录缓存（快照 miss）落目录 demo 行——行 tenantId 是 UUID 形
    // 字面量、code 才是 key。按 key 命中后换发必须 target.code，否则 claim 回吐 UUID →
    // Task 1-4 域过滤按 claim 对 lab 表 text 列静默落空
    val (status, body) =
        withApp { client ->
          client.postJson(
              "/api/auth/switch-tenant",
              """{"tenantId":"city-lab"}""",
              jwt.issue("USER-A", "seed"),
          )
        }
    assertEquals(HttpStatusCode.OK, status)
    val token = Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
    assertEquals("city-lab", jwt.verify(token).get("tenant_id", String::class.java))
  }

  @Test
  @Fn(["M00.F02.I01"])
  fun `switch tenant by uuid no longer matches membership`() {
    // UUID 形是 saas IdP 面语义，会话面按 key 匹配——登录缓存行（key 形）下 UUID 请求 404
    val (status, body) =
        withApp { client ->
          val token = client.loginForToken()
          client.postJson("/api/auth/switch-tenant", """{"tenantId":"TENANT-002"}""", token)
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertTrue(body.contains("NOT_FOUND"), "实收: $body")
  }

  // === claim 缺失/不可解析 → 401 不回退 demo 目录（T1 seam，Review Focus 2；间接覆盖不挂 ID） ===

  @Test
  fun `missing tenant claim on domain op is 401 not demo fallback`() {
    val (status, body) =
        withApp { client -> client.getWith("/api/contracts", jwt.issue("USER-A", null)) }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals(
        "INVALID_CREDENTIALS",
        Json.parseToJsonElement(body).jsonObject["code"]!!.jsonPrimitive.content,
    )
    assertTrue(!body.contains("city-lab"), "demo 租户字面量不得漏出: $body")
    assertTrue(!body.contains("contractCode"), "demo 数据不得漏出: $body")
  }

  @Test
  fun `non string tenant claim on domain op is 401`() {
    // 不可解析 claim（非 String 类型）→ requireTenantId 同样 401，禁 ClassCastException 裸栈 500
    val key = SecretKeySpec(cfg.jwtSigningKey.toByteArray(), "HmacSHA256")
    val epoch = System.currentTimeMillis() / 1000
    val token =
        Jwts.builder()
            .issuer(cfg.jwtIssuer)
            .subject("USER-A")
            .claim("tenant_id", 42)
            .claim("typ", "access")
            .issuedAt(Date(epoch * 1000))
            .expiration(Date((epoch + cfg.jwtTtlSeconds) * 1000))
            .signWith(key)
            .compact()
    val (status, body) = withApp { client -> client.getWith("/api/contracts", token) }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals(
        "INVALID_CREDENTIALS",
        Json.parseToJsonElement(body).jsonObject["code"]!!.jsonPrimitive.content,
    )
  }
}
