package io.xr.harness

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.xr.lab.impl.FakeNoopClients
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.PageResult
import io.xr.lab.impl.TestRecordRepository
import io.xr.lab.shared.models.CreateTestRecordRequest
import io.xr.lab.shared.models.TestRecord
import io.xr.lab.shared.models.UpdateTestRecordRequest
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * M03.F03 检测记录 CRUD（I06-I10）+ I11 人工改判（PATCH verdict）。 断言钉 CT 黑盒形状：list → 200 envelope 四键
 * page/pageSize/total/items 且 defaults page=1/pageSize=20；未知 id → 404 NOT_FOUND envelope；delete 幂等
 * → 重复删 404；匿名 → 401。fixture 姿态照 ContractsApiTest（PER_CLASS + fake repo 注入，testApplication 无网无库）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TestRecordsApiTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  /** repo 测试用 key 形 fake claim（tenant_id="acme"；Task 5 前生产 claim 仍是 UUID，测试自洽即可）。 */
  private fun token(tenant: String): String = jwt.issue("USER-A", tenant)

  /**
   * test-records 域 fake repo（内存行 + nextjs oracle 同款 list 语义：tenant/sampleId 过滤 + id ASC 排序 + 切片）。
   */
  private class FakeTestRecordRepo(initial: List<TestRecord> = emptyList()) : TestRecordRepository {
    private val rows = initial.toMutableList()

    override suspend fun listPage(
        tenantId: String,
        sampleId: String?,
        parameterCode: String?,
        page: Int,
        pageSize: Int,
    ): PageResult<TestRecord> {
      val hit =
          rows
              .filter { it.tenantId == tenantId }
              .filter { sampleId == null || it.sampleId == sampleId }
              .filter { parameterCode == null || it.parameterCode == parameterCode }
              .sortedBy { it.id }
      return PageResult(
          items = hit.drop((page - 1) * pageSize).take(pageSize),
          total = hit.size.toLong(),
      )
    }

    override suspend fun findById(tenantId: String, id: String): TestRecord? = rows.firstOrNull {
      it.tenantId == tenantId && it.id == id
    }

    override suspend fun create(tenantId: String, request: CreateTestRecordRequest): TestRecord {
      val now = Instant.now().toString()
      val record =
          TestRecord(
              id = "tr-${rows.size + 1}",
              tenantId = tenantId,
              sampleId = request.sampleId,
              parameterCode = request.parameterCode,
              // ADR-0056：动态表单采集原值，缺省 {}（契约 KDoc 钉）
              ext = request.ext ?: emptyMap(),
              requirement = request.requirement,
              result = request.result,
              createdAt = now,
              updatedAt = now,
              standardCode = request.standardCode,
              verdict = request.verdict,
          )
      rows += record
      return record
    }

    override suspend fun update(
        tenantId: String,
        id: String,
        request: UpdateTestRecordRequest,
    ): TestRecord? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val old = rows[idx]
      val merged =
          old.copy(
              sampleId = coalesce(request.sampleId, old.sampleId),
              parameterCode = coalesce(request.parameterCode, old.parameterCode),
              standardCode = coalesce(request.standardCode, old.standardCode),
              ext = coalesce(request.ext, old.ext),
              requirement = coalesce(request.requirement, old.requirement),
              result = coalesce(request.result, old.result),
              verdict = coalesce(request.verdict, old.verdict),
              updatedAt = Instant.now().toString(),
          )
      rows[idx] = merged
      return merged
    }

    override suspend fun setVerdict(tenantId: String, id: String, verdict: String): TestRecord? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val merged = rows[idx].copy(verdict = verdict, updatedAt = Instant.now().toString())
      rows[idx] = merged
      return merged
    }

    override suspend fun delete(tenantId: String, id: String): Boolean = rows.removeIf {
      it.tenantId == tenantId && it.id == id
    }

    /** PATCH 合并原语（`?:` 命名形态）——与 ExposedTestRecordRepository.mergeRequest 镜像同款。 */
    private fun <T> coalesce(requested: T?, current: T): T = requested ?: current
  }

  /** fixture 工厂（变体用 .copy 出）；默认 acme/smp-1/IP-001/qualified。 */
  private fun record(id: String): TestRecord =
      TestRecord(
          id = id,
          tenantId = "acme",
          sampleId = "smp-1",
          parameterCode = "IP-001",
          ext = mapOf("slump" to Json.parseToJsonElement("180")),
          requirement = "坍落度 ≥ 160mm",
          result = "180mm",
          verdict = "qualified",
          createdAt = "2026-11-30T00:00:00Z",
          updatedAt = "2026-12-01T00:00:00Z",
      )

  /** 单应用作用域：一个 testApplication 挂一个 harnessModule（fake repo 缝，saas 走 noop）。 */
  private fun <T : Any> withApp(
      testRecords: TestRecordRepository,
      block: suspend (HttpClient) -> T,
  ): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeNoopClients.auth, FakeNoopClients.me, testRecords = testRecords)
        }
        result = block(client)
      }
    }
    return result
  }

  private suspend fun HttpClient.getWith(
      path: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp = get(path) { token?.let { header("Authorization", "Bearer $it") } }
    return resp.status to resp.bodyAsText()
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

  private suspend fun HttpClient.putJson(
      path: String,
      body: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp =
        put(path) {
          contentType(ContentType.Application.Json)
          setBody(body)
          token?.let { header("Authorization", "Bearer $it") }
        }
    return resp.status to resp.bodyAsText()
  }

  private suspend fun HttpClient.patchJson(
      path: String,
      body: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp =
        patch(path) {
          contentType(ContentType.Application.Json)
          setBody(body)
          token?.let { header("Authorization", "Bearer $it") }
        }
    return resp.status to resp.bodyAsText()
  }

  private suspend fun HttpClient.deleteWith(
      path: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp = delete(path) { token?.let { header("Authorization", "Bearer $it") } }
    return resp.status to resp.bodyAsText()
  }

  private fun json(body: String) = Json.parseToJsonElement(body).jsonObject

  // === list（M03.F03.I06）===

  @Test
  @Fn(["M03.F03.I06"])
  fun `list defaults four-key envelope page1 pageSize20`() {
    val repo =
        FakeTestRecordRepo(
            listOf(record("tr-1"), record("tr-2").copy(parameterCode = "IP-002")),
        )
    val (status, body) = withApp(repo) { it.getWith("/api/test-records", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // CT 契约面：["page","pageSize","total","items"] 四键逐一定义 + items 数组
    assertTrue(setOf("page", "pageSize", "total", "items").all { obj.containsKey(it) })
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(2L, obj["total"]!!.jsonPrimitive.long)
    assertEquals(2, obj["items"]!!.jsonArray.size)
    val item = obj["items"]!!.jsonArray.first().jsonObject
    assertEquals("tr-1", item["id"]!!.jsonPrimitive.content)
    assertEquals("acme", item["tenantId"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I06"])
  fun `list on empty repo returns full default envelope`() {
    // 空表/越界也必须四键齐全 page=1,pageSize=20,total=0,items=[]
    val (status, body) =
        withApp(FakeTestRecordRepo()) { it.getWith("/api/test-records", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(0L, obj["total"]!!.jsonPrimitive.long)
    assertTrue(obj["items"]!!.jsonArray.isEmpty())
  }

  @Test
  @Fn(["M03.F03.I06"])
  fun `list tenant filter eats token claim only`() {
    val repo = FakeTestRecordRepo(listOf(record("tr-1"), record("tr-2").copy(tenantId = "other")))
    val (status, body) = withApp(repo) { it.getWith("/api/test-records", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1L, obj["total"]!!.jsonPrimitive.long)
    assertEquals("tr-1", obj["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  fun `missing tenant_id claim rejected as 401`() {
    // 边界姿态测试：租户过滤只吃 token claim，缺失即 401（禁 demo 兜底，L0.no_fallback）；间接覆盖不挂 ID
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.getWith("/api/test-records", token = jwt.issue("USER-A", null))
        }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === detail（M03.F03.I07）===

  @Test
  @Fn(["M03.F03.I07"])
  fun `detail returns record fields for known id`() {
    val (status, body) =
        withApp(FakeTestRecordRepo(listOf(record("tr-1")))) {
          it.getWith("/api/test-records/tr-1", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("tr-1", obj["id"]!!.jsonPrimitive.content)
    assertEquals("smp-1", obj["sampleId"]!!.jsonPrimitive.content)
    assertEquals("IP-001", obj["parameterCode"]!!.jsonPrimitive.content)
    assertEquals("180mm", obj["result"]!!.jsonPrimitive.content)
    assertEquals("qualified", obj["verdict"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I07"])
  fun `detail unknown id maps to 404 NOT_FOUND envelope`() {
    // CT：不存在 id 必须 404（不是 200+空对象）；envelope code=NOT_FOUND
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.getWith("/api/test-records/nope", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === create（M03.F03.I08）===

  @Test
  @Fn(["M03.F03.I08"])
  fun `create returns record with fields and tenant from claim`() {
    val createBody =
        """
        {"sampleId":"smp-9","parameterCode":"IP-009","requirement":"≥ 30MPa",
         "result":"35.2MPa","ext":{"load":"700kN"}}
        """
            .trimIndent()
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.postJson("/api/test-records", createBody, token = token("acme"))
        }
    // CT：创 test-record 返回 200/201
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    assertTrue(obj.containsKey("id"))
    assertTrue(obj["id"]!!.jsonPrimitive.content.isNotEmpty())
    assertEquals("smp-9", obj["sampleId"]!!.jsonPrimitive.content)
    assertEquals("IP-009", obj["parameterCode"]!!.jsonPrimitive.content)
    assertEquals("35.2MPa", obj["result"]!!.jsonPrimitive.content)
    assertEquals("acme", obj["tenantId"]!!.jsonPrimitive.content)
    assertTrue(obj.containsKey("createdAt"))
    assertTrue(obj.containsKey("updatedAt"))
  }

  @Test
  @Fn(["M03.F03.I08"])
  fun `create without ext defaults to empty object`() {
    // 契约语义：ext 缺省 {}（ADR-0056 动态表单采集原值）
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.postJson(
              "/api/test-records",
              """{"sampleId":"smp-9","parameterCode":"IP-009","requirement":"r","result":"v"}""",
              token = token("acme"),
          )
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    assertTrue(obj["ext"]!!.jsonObject.isEmpty())
  }

  // === update（M03.F03.I09）===

  @Test
  @Fn(["M03.F03.I09"])
  fun `update result returns updated record with PATCH semantics`() {
    val repo = FakeTestRecordRepo(listOf(record("tr-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson("/api/test-records/tr-1", """{"result":"175mm"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("175mm", obj["result"]!!.jsonPrimitive.content)
    // PATCH 语义：未传字段保持不变
    assertEquals("IP-001", obj["parameterCode"]!!.jsonPrimitive.content)
    assertEquals("qualified", obj["verdict"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I09"])
  fun `update unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.putJson("/api/test-records/nope", """{"result":"x"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === delete（M03.F03.I10）===

  @Test
  @Fn(["M03.F03.I10"])
  fun `delete removes record and repeat delete maps to 404`() {
    val repo = FakeTestRecordRepo(listOf(record("tr-1")))
    val (first, _) =
        withApp(repo) { it.deleteWith("/api/test-records/tr-1", token = token("acme")) }
    // CT：删除 → 200/204（ktor Unit respond 落 204）
    assertTrue(first == HttpStatusCode.OK || first == HttpStatusCode.NoContent)
    // 幂等：重复删 → 404（不是 200+空对象）
    val (again, againBody) =
        withApp(repo) { it.deleteWith("/api/test-records/tr-1", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, again)
    assertEquals("NOT_FOUND", json(againBody)["code"]!!.jsonPrimitive.content)
  }

  // === 改判（M03.F03.I11）===

  @Test
  @Fn(["M03.F03.I11"])
  fun `set verdict updates verdict field via PATCH`() {
    val repo = FakeTestRecordRepo(listOf(record("tr-1")))
    val (status, body) =
        withApp(repo) {
          it.patchJson(
              "/api/test-records/tr-1/verdict",
              """{"verdict":"unqualified"}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("unqualified", obj["verdict"]!!.jsonPrimitive.content)
    // 其余字段保持不变
    assertEquals("180mm", obj["result"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I11"])
  fun `set verdict unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeTestRecordRepo()) {
          it.patchJson(
              "/api/test-records/nope/verdict",
              """{"verdict":"qualified"}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === 匿名边界（CT anonymous-401 形状，间接覆盖不挂 ID）===

  @Test
  fun `anonymous test-records list rejected as 401`() {
    val (status, body) = withApp(FakeTestRecordRepo()) { it.getWith("/api/test-records") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }
}
