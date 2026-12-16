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
import io.xr.lab.impl.ContractRepository
import io.xr.lab.impl.FakeNoopClients
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.PageResult
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.UpdateContractRequest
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
 * M02.F01 合同管理五 op（list/detail/create/update/delete）+ 租户收口边界。 断言钉 CT 黑盒形状：list → 200 envelope 四键
 * page/pageSize/total/items 且 defaults page=1/pageSize=20（Review Focus 钉）； 未知 id → 404 NOT_FOUND
 * envelope（非 200+空对象）；delete 幂等 → 重复删 404；匿名 → 401。 fixture 姿态照 AuthSessionTest（PER_CLASS + fake
 * repo 注入， testApplication 无网无库）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContractsApiTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  /** repo 测试用 key 形 fake claim（tenant_id="acme"；Task 5 前生产 claim 仍是 UUID，测试自洽即可）。 */
  private fun token(tenant: String): String = jwt.issue("USER-A", tenant)

  /** contracts 域 fake repo（内存行 + nextjs oracle 同款 list 语义：tenant 过滤 + kw/status 过滤 + 排序 + 切片）。 */
  private class FakeContractRepo(initial: List<Contract> = emptyList()) : ContractRepository {
    private val rows = initial.toMutableList()

    override suspend fun listPage(
        tenantId: String,
        keyword: String?,
        status: ContractStatus?,
        page: Int,
        pageSize: Int,
    ): PageResult<Contract> {
      val hit =
          rows
              .filter { it.tenantId == tenantId }
              .filter { c ->
                keyword == null ||
                    c.contractCode.contains(keyword, ignoreCase = true) ||
                    c.projectName.contains(keyword, ignoreCase = true)
              }
              .filter { status == null || it.status == status }
              .sortedWith(compareByDescending<Contract> { it.updatedAt }.thenBy { it.contractCode })
      return PageResult(
          items = hit.drop((page - 1) * pageSize).take(pageSize),
          total = hit.size.toLong(),
      )
    }

    override suspend fun findById(tenantId: String, id: String): Contract? = rows.firstOrNull {
      it.tenantId == tenantId && it.id == id
    }

    override suspend fun create(tenantId: String, request: CreateContractRequest): Contract {
      val now = Instant.now().toString()
      val contract =
          Contract(
              id = "ct-${rows.size + 1}",
              tenantId = tenantId,
              contractCode = request.contractCode,
              clientUnit = request.clientUnit,
              projectName = request.projectName,
              constructionUnit = request.constructionUnit,
              witnessUnit = request.witnessUnit,
              witness = request.witness,
              status = request.status ?: ContractStatus.active,
              createdAt = now,
              updatedAt = now,
              projectLocation = request.projectLocation,
              inspectionSpecialtyCode = request.inspectionSpecialtyCode,
              buildingUnit = request.buildingUnit,
              supervisorUnit = request.supervisorUnit,
              inspectionPerson = request.inspectionPerson,
              inspectionPhone = request.inspectionPhone,
              witnessPhone = request.witnessPhone,
              contactPerson = request.contactPerson,
              contactPhone = request.contactPhone,
              entrustedDate = request.entrustedDate,
          )
      rows += contract
      return contract
    }

    override suspend fun update(
        tenantId: String,
        id: String,
        request: UpdateContractRequest,
    ): Contract? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val old = rows[idx]
      val merged =
          old.copy(
              contractCode = coalesce(request.contractCode, old.contractCode),
              clientUnit = coalesce(request.clientUnit, old.clientUnit),
              projectName = coalesce(request.projectName, old.projectName),
              projectLocation = coalesce(request.projectLocation, old.projectLocation),
              constructionUnit = coalesce(request.constructionUnit, old.constructionUnit),
              inspectionSpecialtyCode =
                  coalesce(request.inspectionSpecialtyCode, old.inspectionSpecialtyCode),
              buildingUnit = coalesce(request.buildingUnit, old.buildingUnit),
              supervisorUnit = coalesce(request.supervisorUnit, old.supervisorUnit),
              inspectionPerson = coalesce(request.inspectionPerson, old.inspectionPerson),
              inspectionPhone = coalesce(request.inspectionPhone, old.inspectionPhone),
              witnessUnit = coalesce(request.witnessUnit, old.witnessUnit),
              witness = coalesce(request.witness, old.witness),
              witnessPhone = coalesce(request.witnessPhone, old.witnessPhone),
              contactPerson = coalesce(request.contactPerson, old.contactPerson),
              contactPhone = coalesce(request.contactPhone, old.contactPhone),
              entrustedDate = coalesce(request.entrustedDate, old.entrustedDate),
              status = coalesce(request.status, old.status),
              updatedAt = Instant.now().toString(),
          )
      rows[idx] = merged
      return merged
    }

    /** PATCH 合并原语（`?:` 命名形态）——与 ExposedContractRepository.mergeRequest 镜像同款。 */
    private fun <T> coalesce(requested: T?, current: T): T = requested ?: current

    override suspend fun delete(tenantId: String, id: String): Boolean = rows.removeIf {
      it.tenantId == tenantId && it.id == id
    }
  }

  /** fixture 工厂（变体用 .copy 出——与 data class 语义同源）；默认 acme/CT-001/active。 */
  private fun contract(id: String): Contract =
      Contract(
          id = id,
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

  /** 单应用作用域：一个 testApplication 挂一个 harnessModule（域测试只需 fake repo 缝，saas 走 noop）。 */
  private fun <T : Any> withApp(
      contracts: ContractRepository,
      block: suspend (HttpClient) -> T,
  ): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeNoopClients.auth, FakeNoopClients.me, contracts = contracts)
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

  // === list（M02.F01.I01）===

  @Test
  @Fn(["M02.F01.I01"])
  fun `list defaults four-key envelope page1 pageSize20`() {
    val repo =
        FakeContractRepo(listOf(contract("ct-1"), contract("ct-2").copy(contractCode = "CT-002")))
    val (status, body) = withApp(repo) { it.getWith("/api/contracts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // CT 契约面：["page","pageSize","total","items"] 四键逐一定义 + items 数组
    assertTrue(setOf("page", "pageSize", "total", "items").all { obj.containsKey(it) })
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(2L, obj["total"]!!.jsonPrimitive.long)
    assertEquals(2, obj["items"]!!.jsonArray.size)
    val item = obj["items"]!!.jsonArray.first().jsonObject
    assertEquals("ct-1", item["id"]!!.jsonPrimitive.content)
    assertEquals("acme", item["tenantId"]!!.jsonPrimitive.content)
    assertEquals("active", item["status"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M02.F01.I01"])
  fun `list on empty repo returns full default envelope`() {
    // Review Focus 钉：空表/越界也必须四键齐全 page=1,pageSize=20,total=0,items=[]
    val (status, body) =
        withApp(FakeContractRepo()) { it.getWith("/api/contracts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(0L, obj["total"]!!.jsonPrimitive.long)
    assertTrue(obj["items"]!!.jsonArray.isEmpty())
  }

  @Test
  @Fn(["M02.F01.I01"])
  fun `list tenant filter eats token claim only`() {
    val repo = FakeContractRepo(listOf(contract("ct-1"), contract("ct-2").copy(tenantId = "other")))
    val (status, body) = withApp(repo) { it.getWith("/api/contracts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1L, obj["total"]!!.jsonPrimitive.long)
    assertEquals("ct-1", obj["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  fun `missing tenant_id claim rejected as 401`() {
    // 边界姿态测试：租户过滤只吃 token claim，缺失即 401（禁 demo 兜底，L0.no_fallback）；间接覆盖不挂 ID
    val (status, body) =
        withApp(FakeContractRepo()) {
          it.getWith("/api/contracts", token = jwt.issue("USER-A", null))
        }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === detail（M02.F01.I02）===

  @Test
  @Fn(["M02.F01.I02"])
  fun `detail returns contract fields for known id`() {
    val (status, body) =
        withApp(FakeContractRepo(listOf(contract("ct-1")))) {
          it.getWith("/api/contracts/ct-1", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("ct-1", obj["id"]!!.jsonPrimitive.content)
    assertEquals("CT-001", obj["contractCode"]!!.jsonPrimitive.content)
    assertEquals("虹桥检测站工程", obj["projectName"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M02.F01.I02"])
  fun `detail unknown id maps to 404 NOT_FOUND envelope`() {
    // CT：不存在 id 必须 404（不是 200+空对象）；envelope code=NOT_FOUND
    val (status, body) =
        withApp(FakeContractRepo()) { it.getWith("/api/contracts/nope", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === create（M02.F01.I03）===

  @Test
  @Fn(["M02.F01.I03"])
  fun `create returns contract with fields and tenant from claim`() {
    val createBody =
        """
        {"contractCode":"CT-100","clientUnit":"委托单位A","projectName":"工程X",
         "constructionUnit":"施工单位B","witnessUnit":"见证单位C","witness":"李四"}
        """
            .trimIndent()
    val (status, body) =
        withApp(FakeContractRepo()) {
          it.postJson("/api/contracts", createBody, token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // CT：创 contract 返回 200/201 + 字段齐全；status 默认 active；tenantId 来自 token claim
    assertTrue(obj.containsKey("id"))
    assertTrue(obj["id"]!!.jsonPrimitive.content.isNotEmpty())
    assertEquals("CT-100", obj["contractCode"]!!.jsonPrimitive.content)
    assertEquals("acme", obj["tenantId"]!!.jsonPrimitive.content)
    assertEquals("active", obj["status"]!!.jsonPrimitive.content)
    assertTrue(obj.containsKey("createdAt"))
    assertTrue(obj.containsKey("updatedAt"))
  }

  // === update（M02.F01.I04）===

  @Test
  @Fn(["M02.F01.I04"])
  fun `update projectName returns updated contract with PATCH semantics`() {
    val repo = FakeContractRepo(listOf(contract("ct-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson("/api/contracts/ct-1", """{"projectName":"工程改名"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("工程改名", obj["projectName"]!!.jsonPrimitive.content)
    // PATCH 语义：未传字段保持不变
    assertEquals("CT-001", obj["contractCode"]!!.jsonPrimitive.content)
    assertEquals("委托单位A", obj["clientUnit"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M02.F01.I04"])
  fun `update unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeContractRepo()) {
          it.putJson("/api/contracts/nope", """{"projectName":"x"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === delete（M02.F01.I05）===

  @Test
  @Fn(["M02.F01.I05"])
  fun `delete removes contract and repeat delete maps to 404`() {
    val repo = FakeContractRepo(listOf(contract("ct-1")))
    val (first, _) = withApp(repo) { it.deleteWith("/api/contracts/ct-1", token = token("acme")) }
    // CT：删除 → 200/204（ktor Unit respond 落 204）
    assertTrue(first == HttpStatusCode.OK || first == HttpStatusCode.NoContent)
    // 幂等：重复删 → 404（不是 200+空对象）
    val (again, againBody) =
        withApp(repo) { it.deleteWith("/api/contracts/ct-1", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, again)
    assertEquals("NOT_FOUND", json(againBody)["code"]!!.jsonPrimitive.content)
  }

  // === 匿名边界（CT anonymous-401 形状，间接覆盖不挂 ID）===

  @Test
  fun `anonymous contracts list rejected as 401`() {
    val (status, body) = withApp(FakeContractRepo()) { it.getWith("/api/contracts") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }
}
