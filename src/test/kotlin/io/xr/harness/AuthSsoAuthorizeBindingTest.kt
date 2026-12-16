package io.xr.harness

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.xr.lab.impl.ConfigUserDirectory
import io.xr.lab.impl.SaasAuthClient
import io.xr.lab.impl.SaasMeClient
import io.xr.lab.impl.SaasMenuNode
import io.xr.lab.impl.SaasPlatformTenant
import io.xr.lab.impl.SaasTenantMembership
import io.xr.lab.impl.SaasToken
import io.xr.lab.impl.SaasUpstreamError
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * C 类 sso/authorize snake_case 绑定（大切片批 Task 6；CT 探针 auth-read.test.ts M01.F05.I05/M96.F02.I05 wire
 * 形状的仓内镜像）。根因假设（recon §4）：生成区 Paths.authSsoAuthorize 属性 camelCase
 * （responseType/clientId/redirectUri/state），ktor Resources 按属性名绑 query，CT 发的
 * snake_case（response_type/client_id/redirect_uri/state）进不了对应属性 → redirect_uri blank → 400。
 * 修复落组合根手写路由（生成区禁动）：queryParameters 原名直取后调 delegate。 负路径两条钉 fail-fast（缺 redirect_uri → 400 禁 env
 * 兜底，ADR-0019）与宽容面（未知 query 参数仍 200，Review Focus 5）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthSsoAuthorizeBindingTest {

  private val cfg = testAppConfig()

  /** authorize 不触 saas 出站——两端全 stub 抛，误触即 5xx 显红。 */
  private class NoStubSaasAuth : SaasAuthClient {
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
    ): SaasToken = throw SaasUpstreamError("no stub")
  }

  private class NoStubSaasMe : SaasMeClient {
    override suspend fun listPlatformTenants(accessToken: String): List<SaasPlatformTenant> =
        throw SaasUpstreamError("no stub")

    override suspend fun listMyMenus(accessToken: String, appCode: String): List<SaasMenuNode> =
        throw SaasUpstreamError("no stub")

    override suspend fun whoami(
        accessToken: String,
    ): io.xr.lab.impl.SaasCurrentUser = throw SaasUpstreamError("no stub")

    override suspend fun listMyTenants(
        accessToken: String,
    ): List<io.xr.lab.impl.SaasTenantMembership> = throw SaasUpstreamError("no stub")
  }

  /** CT wire 原串（auth-read.test.ts beforeAll URLSearchParams toString 同形）。 */
  private val ctQuery =
      "response_type=code" +
          "&client_id=lab-contract-test" +
          "&redirect_uri=http%3A%2F%2Flocalhost%3A5201%2Fapi%2Fauth%2Fsso%2Fcallback" +
          "&state=ct-state-fixture"

  private val encodedRedirectUri =
      "redirect_uri=http%3A%2F%2Flocalhost%3A5201%2Fapi%2Fauth%2Fsso%2Fcallback"

  private fun <T : Any> withApp(block: suspend (HttpClient) -> T): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application { harnessModule(cfg, NoStubSaasAuth(), NoStubSaasMe(), ConfigUserDirectory()) }
        result = block(client)
      }
    }
    return result
  }

  private suspend fun HttpClient.getAuthorize(query: String): Pair<HttpStatusCode, String> {
    val resp = get("/api/auth/sso/authorize?$query")
    return resp.status to resp.bodyAsText()
  }

  @Test
  @Fn(["M01.F05.I02"])
  fun `authorize binds snake_case query like ct probe`() {
    val (status, body) = withApp { it.getAuthorize(ctQuery) }
    assertEquals(HttpStatusCode.OK, status, "实收: $status $body")
    val obj = Json.parseToJsonElement(body).jsonObject
    val url = obj["authorizeUrl"]!!.jsonPrimitive.content
    assertTrue(url.contains("/login"), "authorizeUrl 指向 saas 登录页: $url")
    assertTrue(url.contains("state=ct-state-fixture"), "state 回显: $url")
    assertTrue(
        url.contains(encodedRedirectUri),
        "调用方 redirect_uri URL 编码回显（2026-09-23 事故断言镜像）: $url",
    )
    // client_id 取 config（"lab-management"），query 的 "lab-contract-test" 不透传（AuthController 镜像）
    assertTrue(
        url.contains("client_id=lab-management"),
        "client_id 取 config: $url",
    )
    assertEquals("ct-state-fixture", obj["state"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M01.F05.I02"])
  fun `authorize missing redirect_uri is 400 fail fast`() {
    // ADR-0019：redirect_uri 缺失 fail-fast 禁兜 env（ssoCallbackRedirect 不得漏出）
    val (status, body) =
        withApp {
          it.getAuthorize(
              "response_type=code&client_id=lab-contract-test&state=ct-state-fixture",
          )
        }
    assertEquals(HttpStatusCode.BadRequest, status, "实收: $status $body")
    assertTrue(!body.contains("5201/callback"), "env 兜底回归: $body")
  }

  @Test
  @Fn(["M01.F05.I02"])
  fun `authorize tolerates unknown extra query params`() {
    // Review Focus 5：未知 query 参数宽容（仍 200 正常跳板），不因参数白名单外 4xx
    val (status, body) = withApp { it.getAuthorize("$ctQuery&unknown_param=zzz") }
    assertEquals(HttpStatusCode.OK, status, "实收: $status $body")
    val obj = Json.parseToJsonElement(body).jsonObject
    assertTrue(
        obj["authorizeUrl"]!!.jsonPrimitive.content.contains(encodedRedirectUri),
    )
  }
}
