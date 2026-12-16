package io.xr.harness

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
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
import io.xr.lab.impl.SampleRepository
import io.xr.lab.shared.models.CreateSampleRequest
import io.xr.lab.shared.models.Sample
import io.xr.lab.shared.models.UpdateSampleRequest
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
 * M03.F03 样品 CRUD（I01-I05）+ M03.F01.I07 ext 整体替换。 断言钉 CT 黑盒形状：list → 200 envelope 四键
 * page/pageSize/total/items 且 defaults page=1/pageSize=20；未知 id → 404 NOT_FOUND envelope；delete 幂等
 * → 重复删 404；PUT ext 缺 ext → 400（先真实 create 再打，防 dead id 先吃 404 掩盖校验分支，CT samples-write.test.ts 形状）；
 * 匿名 → 401。fixture 姿态照 ContractsApiTest（PER_CLASS + fake repo 注入，testApplication 无网无库）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SamplesApiTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  /** repo 测试用 key 形 fake claim（tenant_id="acme"；Task 5 前生产 claim 仍是 UUID，测试自洽即可）。 */
  private fun token(tenant: String): String = jwt.issue("USER-A", tenant)

  /**
   * samples 域 fake repo（内存行 + nextjs oracle 同款 list 语义：tenant/receiptId/keyword 过滤 + id ASC 排序 +
   * 切片）。
   */
  private class FakeSampleRepo(initial: List<Sample> = emptyList()) : SampleRepository {
    private val rows = initial.toMutableList()

    override suspend fun listPage(
        tenantId: String,
        receiptId: String?,
        keyword: String?,
        page: Int,
        pageSize: Int,
    ): PageResult<Sample> {
      val hit =
          rows
              .filter { it.tenantId == tenantId }
              .filter { receiptId == null || it.receiptId == receiptId }
              .filter { s ->
                keyword == null ||
                    s.sampleCode.contains(keyword, ignoreCase = true) ||
                    (s.sampleName?.contains(keyword, ignoreCase = true) ?: false)
              }
              .sortedBy { it.id }
      return PageResult(
          items = hit.drop((page - 1) * pageSize).take(pageSize),
          total = hit.size.toLong(),
      )
    }

    override suspend fun findById(tenantId: String, id: String): Sample? = rows.firstOrNull {
      it.tenantId == tenantId && it.id == id
    }

    override suspend fun create(tenantId: String, request: CreateSampleRequest): Sample {
      val now = Instant.now().toString()
      val sample =
          Sample(
              id = "smp-${rows.size + 1}",
              tenantId = tenantId,
              receiptId = request.receiptId,
              sampleCode = request.sampleCode,
              // 契约语义：ext 默认 {}（M03.F03.I03）
              ext = request.ext ?: emptyMap(),
              createdAt = now,
              updatedAt = now,
              sampleName = request.sampleName,
              model = request.model,
              specification = request.specification,
              grade = request.grade,
              brand = request.brand,
              manufacturer = request.manufacturer,
              structuralPart = request.structuralPart,
              representQuantity = request.representQuantity,
              sampleQuantity = request.sampleQuantity,
              batchNumber = request.batchNumber,
              supplyUnit = request.supplyUnit,
              arrivalDate = request.arrivalDate,
              samplingDate = request.samplingDate,
              remark = request.remark,
          )
      rows += sample
      return sample
    }

    override suspend fun update(
        tenantId: String,
        id: String,
        request: UpdateSampleRequest,
    ): Sample? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val old = rows[idx]
      val merged =
          old.copy(
              receiptId = coalesce(request.receiptId, old.receiptId),
              sampleCode = coalesce(request.sampleCode, old.sampleCode),
              sampleName = coalesce(request.sampleName, old.sampleName),
              model = coalesce(request.model, old.model),
              specification = coalesce(request.specification, old.specification),
              grade = coalesce(request.grade, old.grade),
              brand = coalesce(request.brand, old.brand),
              manufacturer = coalesce(request.manufacturer, old.manufacturer),
              structuralPart = coalesce(request.structuralPart, old.structuralPart),
              representQuantity = coalesce(request.representQuantity, old.representQuantity),
              sampleQuantity = coalesce(request.sampleQuantity, old.sampleQuantity),
              batchNumber = coalesce(request.batchNumber, old.batchNumber),
              supplyUnit = coalesce(request.supplyUnit, old.supplyUnit),
              arrivalDate = coalesce(request.arrivalDate, old.arrivalDate),
              samplingDate = coalesce(request.samplingDate, old.samplingDate),
              ext = coalesce(request.ext, old.ext),
              remark = coalesce(request.remark, old.remark),
              updatedAt = Instant.now().toString(),
          )
      rows[idx] = merged
      return merged
    }

    override suspend fun updateExt(
        tenantId: String,
        id: String,
        ext: Map<String, String>,
    ): Sample? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      // PUT 语义：整体替换，非合并（DTO KDoc 钉）
      val merged = rows[idx].copy(ext = ext, updatedAt = Instant.now().toString())
      rows[idx] = merged
      return merged
    }

    override suspend fun delete(tenantId: String, id: String): Boolean = rows.removeIf {
      it.tenantId == tenantId && it.id == id
    }

    /** PATCH 合并原语（`?:` 命名形态）——与 ExposedSampleRepository.mergeRequest 镜像同款。 */
    private fun <T> coalesce(requested: T?, current: T): T = requested ?: current
  }

  /** fixture 工厂（变体用 .copy 出）；默认 acme/rcp-1/YP-001。 */
  private fun sample(id: String): Sample =
      Sample(
          id = id,
          tenantId = "acme",
          receiptId = "rcp-1",
          sampleCode = "YP-001",
          ext = mapOf("ctProbe" to "seed"),
          createdAt = "2026-11-30T00:00:00Z",
          updatedAt = "2026-12-01T00:00:00Z",
          sampleName = "混凝土试块",
      )

  /** 单应用作用域：一个 testApplication 挂一个 harnessModule（fake repo 缝，saas 走 noop）。 */
  private fun <T : Any> withApp(
      samples: SampleRepository,
      block: suspend (HttpClient) -> T,
  ): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeNoopClients.auth, FakeNoopClients.me, samples = samples)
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

  private suspend fun HttpClient.deleteWith(
      path: String,
      token: String? = null,
  ): Pair<HttpStatusCode, String> {
    val resp = delete(path) { token?.let { header("Authorization", "Bearer $it") } }
    return resp.status to resp.bodyAsText()
  }

  private fun json(body: String) = Json.parseToJsonElement(body).jsonObject

  // === list（M03.F03.I01）===

  @Test
  @Fn(["M03.F03.I01"])
  fun `list defaults four-key envelope page1 pageSize20`() {
    val repo = FakeSampleRepo(listOf(sample("smp-1"), sample("smp-2").copy(sampleCode = "YP-002")))
    val (status, body) = withApp(repo) { it.getWith("/api/samples", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // CT 契约面：["page","pageSize","total","items"] 四键逐一定义 + items 数组
    assertTrue(setOf("page", "pageSize", "total", "items").all { obj.containsKey(it) })
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(2L, obj["total"]!!.jsonPrimitive.long)
    assertEquals(2, obj["items"]!!.jsonArray.size)
    val item = obj["items"]!!.jsonArray.first().jsonObject
    assertEquals("smp-1", item["id"]!!.jsonPrimitive.content)
    assertEquals("acme", item["tenantId"]!!.jsonPrimitive.content)
    assertEquals("YP-001", item["sampleCode"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I01"])
  fun `list on empty repo returns full default envelope`() {
    // 空表/越界也必须四键齐全 page=1,pageSize=20,total=0,items=[]
    val (status, body) =
        withApp(FakeSampleRepo()) { it.getWith("/api/samples", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(0L, obj["total"]!!.jsonPrimitive.long)
    assertTrue(obj["items"]!!.jsonArray.isEmpty())
  }

  @Test
  @Fn(["M03.F03.I01"])
  fun `list tenant filter eats token claim only`() {
    val repo = FakeSampleRepo(listOf(sample("smp-1"), sample("smp-2").copy(tenantId = "other")))
    val (status, body) = withApp(repo) { it.getWith("/api/samples", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1L, obj["total"]!!.jsonPrimitive.long)
    assertEquals("smp-1", obj["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  fun `missing tenant_id claim rejected as 401`() {
    // 边界姿态测试：租户过滤只吃 token claim，缺失即 401（禁 demo 兜底，L0.no_fallback）；间接覆盖不挂 ID
    val (status, body) =
        withApp(FakeSampleRepo()) { it.getWith("/api/samples", token = jwt.issue("USER-A", null)) }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === detail（M03.F03.I02）===

  @Test
  @Fn(["M03.F03.I02"])
  fun `detail returns sample fields for known id`() {
    val (status, body) =
        withApp(FakeSampleRepo(listOf(sample("smp-1")))) {
          it.getWith("/api/samples/smp-1", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("smp-1", obj["id"]!!.jsonPrimitive.content)
    assertEquals("YP-001", obj["sampleCode"]!!.jsonPrimitive.content)
    assertEquals("混凝土试块", obj["sampleName"]!!.jsonPrimitive.content)
    assertEquals("rcp-1", obj["receiptId"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I02"])
  fun `detail unknown id maps to 404 NOT_FOUND envelope`() {
    // CT：不存在 id 必须 404（不是 200+空对象）；envelope code=NOT_FOUND
    val (status, body) =
        withApp(FakeSampleRepo()) { it.getWith("/api/samples/nope", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === create（M03.F03.I03）===

  @Test
  @Fn(["M03.F03.I03"])
  fun `create returns sample with fields and tenant from claim`() {
    val createBody =
        """
        {"receiptId":"rcp-9","sampleCode":"YP-100","sampleName":"水泥净浆",
         "ext":{"batch":"B1"}}
        """
            .trimIndent()
    val (status, body) =
        withApp(FakeSampleRepo()) { it.postJson("/api/samples", createBody, token = token("acme")) }
    // CT：创 sample 返回 200/201
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    assertTrue(obj.containsKey("id"))
    assertTrue(obj["id"]!!.jsonPrimitive.content.isNotEmpty())
    assertEquals("YP-100", obj["sampleCode"]!!.jsonPrimitive.content)
    assertEquals("rcp-9", obj["receiptId"]!!.jsonPrimitive.content)
    assertEquals("acme", obj["tenantId"]!!.jsonPrimitive.content)
    assertTrue(obj.containsKey("createdAt"))
    assertTrue(obj.containsKey("updatedAt"))
  }

  @Test
  @Fn(["M03.F03.I03"])
  fun `create without ext defaults to empty object`() {
    // 契约语义：POST /api/samples ext 默认 {}（M03.F03.I03 行说明）
    val (status, body) =
        withApp(FakeSampleRepo()) {
          it.postJson(
              "/api/samples",
              """{"receiptId":"rcp-9","sampleCode":"YP-101"}""",
              token = token("acme"),
          )
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    assertTrue(obj["ext"]!!.jsonObject.isEmpty())
  }

  // === update（M03.F03.I04）===

  @Test
  @Fn(["M03.F03.I04"])
  fun `update sampleName returns updated sample with PATCH semantics`() {
    val repo = FakeSampleRepo(listOf(sample("smp-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson("/api/samples/smp-1", """{"sampleName":"改名试块"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("改名试块", obj["sampleName"]!!.jsonPrimitive.content)
    // PATCH 语义：未传字段保持不变
    assertEquals("YP-001", obj["sampleCode"]!!.jsonPrimitive.content)
    assertEquals("rcp-1", obj["receiptId"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I04"])
  fun `update unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeSampleRepo()) {
          it.putJson("/api/samples/nope", """{"sampleName":"x"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === delete（M03.F03.I05）===

  @Test
  @Fn(["M03.F03.I05"])
  fun `delete removes sample and repeat delete maps to 404`() {
    val repo = FakeSampleRepo(listOf(sample("smp-1")))
    val (first, _) = withApp(repo) { it.deleteWith("/api/samples/smp-1", token = token("acme")) }
    // CT：删除 → 200/204（ktor Unit respond 落 204）
    assertTrue(first == HttpStatusCode.OK || first == HttpStatusCode.NoContent)
    // 幂等：重复删 → 404（不是 200+空对象）
    val (again, againBody) =
        withApp(repo) { it.deleteWith("/api/samples/smp-1", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, again)
    assertEquals("NOT_FOUND", json(againBody)["code"]!!.jsonPrimitive.content)
  }

  // === ext 整体替换（M03.F01.I07）===

  @Test
  @Fn(["M03.F01.I07"])
  fun `put ext replaces whole map and roundtrips`() {
    val repo = FakeSampleRepo(listOf(sample("smp-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson(
              "/api/samples/smp-1/ext",
              """{"ext":{"ctProbe":"probe-value","report":"R-01"}}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // PUT 语义：整体替换（原 ext 的 seed 键不残留）
    assertEquals("probe-value", obj["ext"]!!.jsonObject["ctProbe"]!!.jsonPrimitive.content)
    assertEquals("R-01", obj["ext"]!!.jsonObject["report"]!!.jsonPrimitive.content)
    assertTrue(obj["ext"]!!.jsonObject.size == 2)
  }

  @Test
  @Fn(["M03.F01.I07"])
  fun `put ext unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeSampleRepo()) {
          it.putJson("/api/samples/nope/ext", """{"ext":{"ctProbe":"x"}}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  @Test
  fun `put ext with missing ext body maps to 400`() {
    // CT samples-write 形状：缺 ext → 400（契约必填）。先真实 create 再打，防 dead id 先吃 404 掩盖校验分支。
    val (status, body) =
        withApp(FakeSampleRepo()) { client ->
          val (postStatus, postBody) =
              client.postJson(
                  "/api/samples",
                  """{"receiptId":"rcp-9","sampleCode":"YP-NOEXT","ext":{}}""",
                  token = token("acme"),
              )
          assertTrue(postStatus == HttpStatusCode.OK || postStatus == HttpStatusCode.Created)
          val id = json(postBody)["id"]!!.jsonPrimitive.content
          client.putJson("/api/samples/$id/ext", "{}", token = token("acme"))
        }
    assertEquals(HttpStatusCode.BadRequest, status)
    assertEquals("BAD_REQUEST", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === 匿名边界（CT anonymous-401 形状，间接覆盖不挂 ID）===

  @Test
  fun `anonymous samples list rejected as 401`() {
    val (status, body) = withApp(FakeSampleRepo()) { it.getWith("/api/samples") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }
}
