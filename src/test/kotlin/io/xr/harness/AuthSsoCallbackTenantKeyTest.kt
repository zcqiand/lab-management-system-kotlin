package io.xr.harness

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
import io.xr.lab.impl.ConfigUserDirectory
import io.xr.lab.impl.ContractRepository
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.PageResult
import io.xr.lab.impl.SaasAuthClient
import io.xr.lab.impl.SaasCurrentUser
import io.xr.lab.impl.SaasMeClient
import io.xr.lab.impl.SaasMenuNode
import io.xr.lab.impl.SaasPlatformTenant
import io.xr.lab.impl.SaasTenantMembership
import io.xr.lab.impl.SaasToken
import io.xr.lab.impl.SaasUpstreamError
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.UpdateContractRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * Task 6 范围扩展（Task 5 carry）：SSO callback session 选择点 key 化——callback 签发的 access JWT claim tenant_id
 * 必须是 key 形（tenantKeyOf/富化表，与 doLogin 同链），UUID 形漏进 claim 会令 T5 key 语义下域过滤静默落空。红测试钉两段：① claim=key
 * （TENANT-001 经富化表→acme）；② 该 token 打域 list 命中种子行（非空 envelope）。
 * 修复点只动选择点（AuthApiServiceImpl.authSsoCallback），requireTenantId 不弱化、 不加 fallback。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthSsoCallbackTenantKeyTest {

  private val cfg = testAppConfig()

  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  private class TokenStubSaasAuth : SaasAuthClient {
    override suspend fun userLogin(
        username: String,
        password: String,
    ): io.xr.lab.impl.SaasLoginResponse = throw SaasUpstreamError("no stub")

    override suspend fun serviceLogin(): SaasToken = throw SaasUpstreamError("no stub")

    override suspend fun token(
        grantType: String,
        code: String?,
        refreshToken: String?,
        redirectUri: String?,
    ): SaasToken = SaasToken(accessToken = "at", refreshToken = "rt")
  }

  /**
   * saas IdP 桩（T5 uuidLogin/keyEnrichment 同形状）：whoami.currentTenantId=UUID 形 TENANT-001，平台租户表富化
   * TENANT-001→acme（shared 种子真值 key 形）。
   */
  private class KeyEnrichedSaasMe : SaasMeClient {
    override suspend fun listPlatformTenants(accessToken: String): List<SaasPlatformTenant> =
        listOf(
            SaasPlatformTenant(id = "TENANT-001", name = "市住建工程质量检测中心", tenantKey = "acme"),
        )

    override suspend fun listMyMenus(accessToken: String, appCode: String): List<SaasMenuNode> =
        emptyList()

    override suspend fun whoami(accessToken: String): SaasCurrentUser =
        SaasCurrentUser(
            id = "u-sso",
            email = "alice@lab",
            displayName = "Alice",
            currentTenantId = "TENANT-001",
        )

    override suspend fun listMyTenants(accessToken: String): List<SaasTenantMembership> =
        listOf(SaasTenantMembership(tenantId = "TENANT-001", roleIds = listOf("viewer")))
  }

  /** contracts 域 fake repo：种子一行 acme（shared 种子 tenant_id text 列真值 key 形）。 */
  private class AcmeContractRepo : ContractRepository {
    private val row =
        Contract(
            id = "ct-1",
            tenantId = "acme",
            contractCode = "CT-001",
            clientUnit = "委托单位A",
            projectName = "虹桥检测站工程",
            constructionUnit = "施工单位B",
            witnessUnit = "见证单位C",
            witness = "张三",
            status = ContractStatus.active,
            createdAt = "2026-11-30T00:00:00Z",
            updatedAt = "2026-12-01T00:00:00Z",
        )

    override suspend fun listPage(
        tenantId: String,
        keyword: String?,
        status: ContractStatus?,
        page: Int,
        pageSize: Int,
    ): PageResult<Contract> {
      val hit = listOf(row).filter { it.tenantId == tenantId }
      return PageResult(items = hit, total = hit.size.toLong())
    }

    override suspend fun findById(tenantId: String, id: String): Contract? = null

    override suspend fun create(tenantId: String, request: CreateContractRequest): Contract =
        throw UnsupportedOperationException("no stub")

    override suspend fun update(
        tenantId: String,
        id: String,
        request: UpdateContractRequest,
    ): Contract? = null

    override suspend fun delete(tenantId: String, id: String): Boolean = false
  }

  // wire 名=shared 契约 snake_case（AuthSsoTest callbackBody 同款，仅 callback URL 长一档
  // 撞 detekt MaxLineLength——JSON 词间空白合法，折行不变形状）
  private val callbackBody =
      """
      {"grant_type":"authorization_code","code":"c1",
      "redirect_uri":"http://localhost:5201/api/auth/sso/callback","state":"s1"}
      """
          .trimIndent()

  /** 单应用作用域：callback 签发 token 后紧接同 client 打域 list（同快照内存态）。 */
  private fun <T : Any> withApp(block: suspend (HttpClient) -> T): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(
              cfg,
              TokenStubSaasAuth(),
              KeyEnrichedSaasMe(),
              ConfigUserDirectory(),
              AcmeContractRepo(),
          )
        }
        result = block(client)
      }
    }
    return result
  }

  @Test
  @Fn(["M01.F05.I03"])
  fun `sso callback session claim is tenant key and hits domain data`() {
    lateinit var callbackStatus: HttpStatusCode
    lateinit var token: String
    lateinit var tenants: List<String>
    lateinit var listStatus: HttpStatusCode
    lateinit var listBody: String
    withApp { client ->
      val resp =
          client.post("/api/auth/sso/callback") {
            contentType(ContentType.Application.Json)
            setBody(callbackBody)
          }
      callbackStatus = resp.status
      val body = resp.bodyAsText()
      val obj = Json.parseToJsonElement(body).jsonObject
      token = obj["token"]!!.jsonPrimitive.content
      tenants = obj["tenants"]!!.jsonArray.map { it.jsonObject["tenantId"]!!.jsonPrimitive.content }
      val listResp = client.get("/api/contracts") { header("Authorization", "Bearer $token") }
      listStatus = listResp.status
      listBody = listResp.bodyAsText()
    }

    assertEquals(HttpStatusCode.OK, callbackStatus)
    // ① claim=key：TENANT-001 经富化表→acme（UUID 形不得漏进 JWT）
    val claims = jwt.verify(token)
    assertEquals("acme", claims.get("tenant_id", String::class.java))
    // ② 域命中：该 token 打 contracts list 返回非空 envelope（与种子行一致）
    assertEquals(HttpStatusCode.OK, listStatus)
    val listObj = Json.parseToJsonElement(listBody).jsonObject
    assertEquals(1, listObj["total"]!!.jsonPrimitive.int, "实收: $listBody")
    assertEquals(1, listObj["items"]!!.jsonArray.size, "实收: $listBody")
    // 会话面 tenants[].tenantId 同步 key 形（tenantsFrom 富化链，T5 已钉此处复验不回归）
    assertTrue(tenants == listOf("acme"), "tenants[].tenantId 必须 key 形: $tenants")
  }
}
