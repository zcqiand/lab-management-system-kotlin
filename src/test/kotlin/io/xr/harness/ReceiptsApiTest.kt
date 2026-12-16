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
import io.xr.lab.impl.ActStage
import io.xr.lab.impl.FakeNoopClients
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.PageResult
import io.xr.lab.impl.ReceiptRepository
import io.xr.lab.impl.applyFlowAction
import io.xr.lab.impl.receiptTransitionTo
import io.xr.lab.shared.models.CreateSampleReceiptRequest
import io.xr.lab.shared.models.FlowAction
import io.xr.lab.shared.models.FlowActionResult
import io.xr.lab.shared.models.FlowHistoryEntry
import io.xr.lab.shared.models.FlowStatus
import io.xr.lab.shared.models.SampleReceipt
import io.xr.lab.shared.models.UpdateSampleReceiptRequest
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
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
 * M03 接样单域（CRUD I01-I06 + 7 阶段全 act + 任务分配 + history）。 断言钉 CT 黑盒形状：list → 200 envelope 四键 + filter
 * 三态（not_yet/submitted，5.57/5.69 收紧锁：act submit 写 lastSubmittedBy、withdraw 清、return
 * 保留）；detail/history 未知 id → 404 NOT_FOUND envelope；act → 200 裸数组逐单 ok:false（not found/stage
 * mismatch/invalid transition），operator 空串 → 400 "operator is required"（校验先于 id 查找，SSOT nextjs
 * act-route）。 fixture 姿态照 SamplesApiTest（PER_CLASS + fake repo 注入，状态机语义经 ReceiptFlow 纯函数单源）。
 */
@Suppress("TooManyFunctions", "LargeClass")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReceiptsApiTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  /** repo 测试用 key 形 fake claim（tenant_id="acme"；Task 5 前生产 claim 仍是 UUID，测试自洽即可）。 */
  private fun token(tenant: String): String = jwt.issue("USER-A", tenant)

  /**
   * receipts 域 fake repo（内存行 + nextjs oracle 同款语义：filter 三态 + keyword 三列 contains + 排序
   * commissionDate DESC/commissionCode ASC；act 走 ReceiptFlow 纯函数——状态机语义与 Exposed 面单源）。
   */
  private class FakeReceiptRepo(initial: List<SampleReceipt> = emptyList()) : ReceiptRepository {
    val rows = initial.toMutableList()

    override suspend fun listPage(
        tenantId: String,
        contractId: String?,
        flowStatus: FlowStatus?,
        filter: String?,
        keyword: String?,
        page: Int,
        pageSize: Int,
    ): PageResult<SampleReceipt> {
      val hit =
          rows
              .filter { it.tenantId == tenantId }
              .filter { contractId == null || it.contractId == contractId }
              .filter { r -> matchesFilter(r, flowStatus, filter) }
              .filter { r ->
                keyword == null ||
                    r.commissionCode.contains(keyword, ignoreCase = true) ||
                    (r.reportCode?.contains(keyword, ignoreCase = true) ?: false) ||
                    r.receivedBy.contains(keyword, ignoreCase = true)
              }
              .sortedWith(
                  compareByDescending<SampleReceipt> { it.commissionDate }
                      .thenBy { it.commissionCode },
              )
      val items = hit.drop((page - 1).coerceAtLeast(0) * pageSize).take(pageSize)
      return PageResult(items, hit.size.toLong())
    }

    /** filter 三态（oracle listReceiptsDb 同款，fake 面用内存行直算）。 */
    private fun matchesFilter(r: SampleReceipt, flowStatus: FlowStatus?, filter: String?): Boolean {
      val submitFrom = flowStatus?.let { s ->
        r.flowHistory.any { it.action == FlowAction.submit && it.from == s }
      }
      return when (filter?.takeIf { it.isNotBlank() }) {
        "not_yet" ->
            if (flowStatus == null) r.flowHistory.isEmpty()
            else r.flowStatus == flowStatus && submitFrom != true
        "submitted" ->
            if (flowStatus == null) r.flowHistory.isNotEmpty() && r.lastSubmittedBy != null
            else r.flowStatus != flowStatus && submitFrom == true
        else -> flowStatus == null || r.flowStatus == flowStatus
      }
    }

    override suspend fun findById(tenantId: String, id: String): SampleReceipt? = rows.firstOrNull {
      it.tenantId == tenantId && it.id == id
    }

    override suspend fun create(
        tenantId: String,
        request: CreateSampleReceiptRequest,
    ): SampleReceipt {
      val now = Instant.now().toString()
      val receipt =
          SampleReceipt(
              id = "rcp-${rows.size + 1}",
              tenantId = tenantId,
              contractId = request.contractId,
              commissionCode = request.commissionCode,
              commissionDate = request.commissionDate,
              categoryCode = request.categoryCode,
              receivedBy = request.receivedBy,
              sampleSource = request.sampleSource,
              testCategory = request.testCategory,
              flowStatus = FlowStatus.receiving,
              flowHistory = emptyList(),
              createdAt = now,
              updatedAt = now,
              commissionRegisterCode = request.commissionRegisterCode,
              commissionRegisterDate = request.commissionRegisterDate,
              projectName = request.projectName,
              clientUnit = request.clientUnit,
              buildingUnit = request.buildingUnit,
              supervisorUnit = request.supervisorUnit,
              constructionUnit = request.constructionUnit,
              witnessUnit = request.witnessUnit,
              samplingLocation = request.samplingLocation,
              witness = request.witness,
              witnessPhone = request.witnessPhone,
              inspector = request.inspector,
              inspectorPhone = request.inspectorPhone,
              testEnvironment = request.testEnvironment,
              mainEquipment = request.mainEquipment,
              testOperator = request.testOperator,
              testStartDate = request.testStartDate,
              testEndDate = request.testEndDate,
              originalRecordNo = request.originalRecordNo,
              retestMode = request.retestMode,
              remark = request.remark,
              judgmentBasis = request.judgmentBasis,
              testingBasis = request.testingBasis,
              testParameters = request.testParameters,
          )
      rows += receipt
      return receipt
    }

    override suspend fun update(
        tenantId: String,
        id: String,
        request: UpdateSampleReceiptRequest,
    ): SampleReceipt? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val old = rows[idx]
      val merged =
          old.copy(
              commissionRegisterCode =
                  coalesce(request.commissionRegisterCode, old.commissionRegisterCode),
              commissionRegisterDate =
                  coalesce(request.commissionRegisterDate, old.commissionRegisterDate),
              projectName = coalesce(request.projectName, old.projectName),
              clientUnit = coalesce(request.clientUnit, old.clientUnit),
              buildingUnit = coalesce(request.buildingUnit, old.buildingUnit),
              supervisorUnit = coalesce(request.supervisorUnit, old.supervisorUnit),
              constructionUnit = coalesce(request.constructionUnit, old.constructionUnit),
              witnessUnit = coalesce(request.witnessUnit, old.witnessUnit),
              samplingLocation = coalesce(request.samplingLocation, old.samplingLocation),
              witness = coalesce(request.witness, old.witness),
              witnessPhone = coalesce(request.witnessPhone, old.witnessPhone),
              inspector = coalesce(request.inspector, old.inspector),
              inspectorPhone = coalesce(request.inspectorPhone, old.inspectorPhone),
              testEnvironment = coalesce(request.testEnvironment, old.testEnvironment),
              mainEquipment = coalesce(request.mainEquipment, old.mainEquipment),
              testOperator = coalesce(request.testOperator, old.testOperator),
              testStartDate = coalesce(request.testStartDate, old.testStartDate),
              testEndDate = coalesce(request.testEndDate, old.testEndDate),
              originalRecordNo = coalesce(request.originalRecordNo, old.originalRecordNo),
              retestMode = coalesce(request.retestMode, old.retestMode),
              remark = coalesce(request.remark, old.remark),
              judgmentBasis = coalesce(request.judgmentBasis, old.judgmentBasis),
              testingBasis = coalesce(request.testingBasis, old.testingBasis),
              testParameters = coalesce(request.testParameters, old.testParameters),
              updatedAt = Instant.now().toString(),
          )
      rows[idx] = merged
      return merged
    }

    override suspend fun setTask(
        tenantId: String,
        id: String,
        assigneeId: String?,
        assigneeName: String?,
        plannedTestDate: String?,
    ): SampleReceipt? {
      val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
      if (idx < 0) return null
      val merged =
          rows[idx].copy(
              assigneeId = assigneeId,
              assigneeName = assigneeName,
              plannedTestDate = plannedTestDate,
              updatedAt = Instant.now().toString(),
          )
      rows[idx] = merged
      return merged
    }

    override suspend fun actForStage(
        tenantId: String,
        stage: ActStage,
        ids: List<String>,
        action: FlowAction,
        operator: String,
        reason: String?,
    ): List<FlowActionResult> {
      val required = stage.required
      return ids.map { id ->
        val idx = rows.indexOfFirst { it.tenantId == tenantId && it.id == id }
        if (idx < 0) {
          FlowActionResult(id = id, ok = false, message = "Receipt not found: $id")
        } else {
          val current = rows[idx]
          if (current.flowStatus != required) {
            FlowActionResult(
                id = id,
                ok = false,
                message =
                    "Stage mismatch: requires ${required.value} but is ${current.flowStatus.value}",
            )
          } else {
            val to = receiptTransitionTo(required, current.flowStatus, action)
            if (to == null) {
              FlowActionResult(
                  id = id,
                  ok = false,
                  message =
                      "Invalid transition from ${current.flowStatus.value} with ${action.value}",
              )
            } else {
              val merged =
                  applyFlowAction(
                      current,
                      action,
                      to,
                      operator,
                      reason
                          ?: if (required == FlowStatus.archived) "archived: post-archive audit"
                          else null,
                      Instant.now().toString(),
                  )
              rows[idx] = merged
              FlowActionResult(id = id, ok = true, flowStatus = to)
            }
          }
        }
      }
    }

    override suspend fun historyOf(tenantId: String, id: String): List<FlowHistoryEntry>? =
        findById(tenantId, id)?.flowHistory

    override suspend fun delete(tenantId: String, id: String): Boolean = rows.removeIf {
      it.tenantId == tenantId && it.id == id
    }

    /** PATCH 合并原语（`?:` 命名形态）——与 Exposed 面镜像同款。 */
    private fun <T> coalesce(requested: T?, current: T): T = requested ?: current
  }

  /** fixture 工厂（变体用 .copy 出）；默认 acme/ct-1/WT-001/receiving 新单。 */
  private fun receipt(id: String): SampleReceipt =
      SampleReceipt(
          id = id,
          tenantId = "acme",
          contractId = "ct-1",
          commissionCode = "WT-001",
          commissionDate = "2026-12-01",
          categoryCode = "CAT-1",
          receivedBy = "alice",
          sampleSource = "client",
          testCategory = "concrete",
          flowStatus = FlowStatus.receiving,
          flowHistory = emptyList(),
          createdAt = "2026-12-01T00:00:00Z",
          updatedAt = "2026-12-01T00:00:00Z",
      )

  /** 流转到指定阶段的历史（fixture 造前置态用；from/to 按全序相邻推导）。 */
  private fun historyFor(vararg stages: FlowStatus): List<FlowHistoryEntry> {
    val entries = mutableListOf<FlowHistoryEntry>()
    var from = FlowStatus.receiving
    for (to in stages) {
      entries +=
          FlowHistoryEntry(
              action = FlowAction.submit,
              from = from,
              to = to,
              operator = "fixture",
              at = "2026-12-01T00:00:00Z",
          )
      from = to
    }
    return entries
  }

  private fun <T : Any> withApp(
      receipts: ReceiptRepository,
      block: suspend (HttpClient) -> T,
  ): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeNoopClients.auth, FakeNoopClients.me, receipts = receipts)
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

  /** act/history 端点响应是裸数组（CT receipts-act 面专款）。 */
  private fun arr(body: String) = Json.parseToJsonElement(body).jsonArray

  private suspend fun HttpClient.act(
      stage: String,
      body: String,
      token: String? = token("acme"),
  ): Pair<HttpStatusCode, String> = postJson("/api/receipts/$stage/act", body, token)

  // === list（M03.F01.I01）===

  @Test
  @Fn(["M03.F01.I01"])
  fun `list defaults four-key envelope page1 pageSize20`() {
    val repo =
        FakeReceiptRepo(listOf(receipt("rcp-1"), receipt("rcp-2").copy(commissionCode = "WT-002")))
    val (status, body) = withApp(repo) { it.getWith("/api/receipts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertTrue(setOf("page", "pageSize", "total", "items").all { obj.containsKey(it) })
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(2L, obj["total"]!!.jsonPrimitive.long)
    assertEquals(2, obj["items"]!!.jsonArray.size)
    val item = obj["items"]!!.jsonArray.first().jsonObject
    assertEquals("rcp-1", item["id"]!!.jsonPrimitive.content)
    assertEquals("acme", item["tenantId"]!!.jsonPrimitive.content)
    assertEquals("receiving", item["flowStatus"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I01"])
  fun `list on empty repo returns full default envelope`() {
    // 空表/越界页也必须四键齐全 page=1,pageSize=20,total=0,items=[]（CT normalize 比对面）
    val (status, body) =
        withApp(FakeReceiptRepo()) { it.getWith("/api/receipts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
    assertEquals(0L, obj["total"]!!.jsonPrimitive.long)
    assertTrue(obj["items"]!!.jsonArray.isEmpty())
  }

  @Test
  @Fn(["M03.F01.I01"])
  fun `list tenant filter eats token claim only`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1"), receipt("rcp-2").copy(tenantId = "other")))
    val (status, body) = withApp(repo) { it.getWith("/api/receipts", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1L, obj["total"]!!.jsonPrimitive.long)
    assertEquals("rcp-1", obj["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I01"])
  fun `list contractId and keyword filters narrow the set`() {
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1"),
                receipt("rcp-2").copy(contractId = "ct-2"),
                receipt("rcp-3").copy(contractId = "ct-2", commissionCode = "ZZ-009"),
            ),
        )
    val (status, body) =
        withApp(repo) {
          it.getWith("/api/receipts?contractId=ct-2&keyword=zz", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1L, obj["total"]!!.jsonPrimitive.long)
    assertEquals("rcp-3", obj["items"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I01"])
  fun `list invalid page and pageSize below 1 clamp to defaults - final fix wave`() {
    // 终审 Important 单修波：page/pageSize <1 非法值（区别于越界高页 echo 单裁——单裁只罩
    // 高页回显，不罩非法 <1）。oracle nextjs num() 钳制（n>0 ? n : dflt，api-helpers.ts:22-24）：
    // page=0 → 200 envelope page=1；pageSize=0 → 默认 20。未钳制侧真伤=Exposed offset 负数
    // （page=0 → OFFSET -pageSize）Postgres 报错 500。
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) { it.getWith("/api/receipts?page=0&pageSize=0", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(1, obj["page"]!!.jsonPrimitive.int)
    assertEquals(20, obj["pageSize"]!!.jsonPrimitive.int)
  }

  @Test
  @Fn(["M03.F01.I01", "M03.F01.I08"])
  fun `filter submitted without flowStatus hits receipt after receiving submit - 5dot69`() {
    // 5.69 收紧锁：act submit 写 last_submitted_by → filter=submitted（无 flowStatus）必命中自建单
    val repo = FakeReceiptRepo()
    withApp(repo) { client ->
      val (postStatus, postBody) =
          client.postJson(
              "/api/receipts",
              """
              {"contractId":"ct-1","commissionCode":"WT-LS1","commissionDate":"2026-12-01",
               "categoryCode":"CAT-1","receivedBy":"alice","sampleSource":"client","testCategory":"concrete"}
              """
                  .trimIndent(),
              token = token("acme"),
          )
      assertTrue(postStatus == HttpStatusCode.OK || postStatus == HttpStatusCode.Created)
      val id = json(postBody)["id"]!!.jsonPrimitive.content
      val (actStatus, actBody) =
          client.act(
              "receiving",
              """{"ids":["$id"],"action":"submit","operator":"ct-ls-operator"}""",
          )
      assertTrue(actStatus == HttpStatusCode.OK || actStatus == HttpStatusCode.Created)
      assertTrue(
          Json.parseToJsonElement(actBody)
              .jsonArray
              .first()
              .jsonObject["ok"]!!
              .jsonPrimitive
              .boolean
      )
      val (listStatus, listBody) =
          client.getWith("/api/receipts?filter=submitted&pageSize=500", token = token("acme"))
      assertEquals(HttpStatusCode.OK, listStatus)
      val items = json(listBody)["items"]!!.jsonArray
      assertTrue(
          items.any { it.jsonObject["id"]!!.jsonPrimitive.content == id },
          "filter=submitted 未命中自建单 $id（写路径未写 last_submitted_by？）",
      )
      Unit
    }
  }

  @Test
  @Fn(["M03.F01.I01"])
  fun `filter not_yet without flowStatus hits new receipts only`() {
    // 5.57 三态：not_yet（无 flowStatus）= 无流转记录新单
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1"),
                receipt("rcp-2")
                    .copy(
                        flowStatus = FlowStatus.task_assignment,
                        flowHistory = historyFor(FlowStatus.task_assignment),
                        lastSubmittedBy = "op-1",
                    ),
            ),
        )
    val (status, body) =
        withApp(repo) {
          it.getWith("/api/receipts?filter=not_yet&pageSize=500", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val items = json(body)["items"]!!.jsonArray
    assertEquals(1, items.size)
    assertEquals("rcp-1", items.first().jsonObject["id"]!!.jsonPrimitive.content)
  }

  @Test
  fun `missing tenant_id claim rejected as 401`() {
    // 边界姿态测试：租户过滤只吃 token claim，缺失即 401（禁 demo 兜底，L0.no_fallback）；间接覆盖不挂 ID
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.getWith("/api/receipts", token = jwt.issue("USER-A", null))
        }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === detail（M03.F01.I02）===

  @Test
  @Fn(["M03.F01.I02"])
  fun `detail returns receipt fields for known id`() {
    val (status, body) =
        withApp(FakeReceiptRepo(listOf(receipt("rcp-1")))) {
          it.getWith("/api/receipts/rcp-1", token = token("acme"))
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("rcp-1", obj["id"]!!.jsonPrimitive.content)
    assertEquals("WT-001", obj["commissionCode"]!!.jsonPrimitive.content)
    assertEquals("ct-1", obj["contractId"]!!.jsonPrimitive.content)
    assertEquals("receiving", obj["flowStatus"]!!.jsonPrimitive.content)
    assertEquals("concrete", obj["testCategory"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I02"])
  fun `detail unknown id maps to 404 NOT_FOUND envelope`() {
    // CT sample-receipts：不存在 id 必须 404（不是 200+空对象）；envelope code=NOT_FOUND
    val (status, body) =
        withApp(FakeReceiptRepo()) { it.getWith("/api/receipts/nope", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === create（M03.F01.I03）===

  @Test
  @Fn(["M03.F01.I03"])
  fun `create returns receipt with fields and tenant from claim`() {
    val createBody =
        """
        {"contractId":"ct-9","commissionCode":"WT-100","commissionDate":"2026-12-15",
         "categoryCode":"CAT-2","receivedBy":"bob","sampleSource":"client","testCategory":"steel",
         "projectName":"工程名","judgmentBasis":["GB-50152"],"retestMode":"double"}
        """
            .trimIndent()
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.postJson("/api/receipts", createBody, token = token("acme"))
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    assertTrue(obj.containsKey("id"))
    assertTrue(obj["id"]!!.jsonPrimitive.content.isNotEmpty())
    assertEquals("WT-100", obj["commissionCode"]!!.jsonPrimitive.content)
    assertEquals("ct-9", obj["contractId"]!!.jsonPrimitive.content)
    assertEquals("acme", obj["tenantId"]!!.jsonPrimitive.content)
    // 流程面由服务端初始化：receiving 起步 + 空历史（M03.F01.I03 行说明）
    assertEquals("receiving", obj["flowStatus"]!!.jsonPrimitive.content)
    assertEquals(0, obj["flowHistory"]!!.jsonArray.size)
    assertEquals("GB-50152", obj["judgmentBasis"]!!.jsonArray.first().jsonPrimitive.content)
    assertTrue(obj.containsKey("createdAt"))
    assertTrue(obj.containsKey("updatedAt"))
  }

  @Test
  @Fn(["M03.F01.I03"])
  fun `create without optional retestMode defaults to none`() {
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.postJson(
              "/api/receipts",
              """
              {"contractId":"ct-9","commissionCode":"WT-101","commissionDate":"2026-12-15",
               "categoryCode":"CAT-2","receivedBy":"bob","sampleSource":"client","testCategory":"steel"}
              """
                  .trimIndent(),
              token = token("acme"),
          )
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val obj = json(body)
    // retestMode 缺省 none（JSON null/缺键/none 三态都算缺省）
    val rm = obj["retestMode"]
    assertTrue(rm == null || rm is JsonNull || rm.jsonPrimitive.content == "none")
    val last = obj["lastSubmittedBy"]
    assertTrue(last == null || last is JsonNull)
  }

  // === update（M03.F01.I04）===

  @Test
  @Fn(["M03.F01.I04"])
  fun `update remark returns updated receipt with PATCH semantics`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson(
              "/api/receipts/rcp-1",
              """{"remark":"改备注","projectName":"改名工程"}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("改备注", obj["remark"]!!.jsonPrimitive.content)
    assertEquals("改名工程", obj["projectName"]!!.jsonPrimitive.content)
    // PATCH 语义：未传字段保持不变
    assertEquals("WT-001", obj["commissionCode"]!!.jsonPrimitive.content)
    assertEquals("receiving", obj["flowStatus"]!!.jsonPrimitive.content)
    assertEquals(0, obj["flowHistory"]!!.jsonArray.size)
  }

  @Test
  @Fn(["M03.F01.I04"])
  fun `update unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.putJson("/api/receipts/nope", """{"remark":"x"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I04"])
  fun `update tolerates unknown body keys - dead id still 404`() {
    // CT sample-receipts-write 探针面（oracle nextjs 对契约外键不 400，死 id 恒 404）：
    // kotlinx 默认严格解码曾把 PUT {clientName}（契约外键）打成 400——
    // ContentNegotiation ignoreUnknownKeys 对齐家族宽容面。
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.putJson("/api/receipts/dead", """{"clientName":"ct-x"}""", token = token("acme"))
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === delete（M03.F01.I05，开发中行仍挂 ID）===

  @Test
  @Fn(["M03.F01.I05"])
  fun `delete removes receipt and repeat delete maps to 404`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (first, _) = withApp(repo) { it.deleteWith("/api/receipts/rcp-1", token = token("acme")) }
    assertTrue(first == HttpStatusCode.OK || first == HttpStatusCode.NoContent)
    // 幂等：重复删 → 404（不是 200+空对象）
    val (again, againBody) =
        withApp(repo) { it.deleteWith("/api/receipts/rcp-1", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, again)
    assertEquals("NOT_FOUND", json(againBody)["code"]!!.jsonPrimitive.content)
  }

  // === history（M03.F01.I06）===

  @Test
  @Fn(["M03.F01.I06"])
  fun `history unknown id maps to 404 and new receipt history is empty`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) { it.getWith("/api/receipts/nope/history", token = token("acme")) }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
    // 存在但无历史 → 200 空数组（CT receipts-act-history 面不是 404）
    val (okStatus, okBody) =
        withApp(repo) { it.getWith("/api/receipts/rcp-1/history", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, okStatus)
    assertTrue(arr(okBody).isEmpty())
  }

  @Test
  @Fn(["M03.F01.I06", "M03.F01.I08", "M03.F02.I05"])
  fun `submit return withdraw history records action truth and lastSubmittedBy maintenance`() {
    // 5.75：history action 真值逐条断言 + lastSubmittedBy 三规则（submit 写/withdraw 清/return 保留）
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    withApp(repo) { client ->
      val (s1, _) =
          client.act("receiving", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
      assertTrue(s1 == HttpStatusCode.OK || s1 == HttpStatusCode.Created)
      val (s2, _) =
          client.act(
              "assigning",
              """{"ids":["rcp-1"],"action":"return","operator":"op-2","reason":"信息不全"}""",
          )
      assertTrue(s2 == HttpStatusCode.OK || s2 == HttpStatusCode.Created)
      val (s3, _) =
          client.act("receiving", """{"ids":["rcp-1"],"action":"withdraw","operator":"op-3"}""")
      assertTrue(s3 == HttpStatusCode.OK || s3 == HttpStatusCode.Created)

      val (hStatus, hBody) = client.getWith("/api/receipts/rcp-1/history", token = token("acme"))
      assertEquals(HttpStatusCode.OK, hStatus)
      val entries = arr(hBody)
      assertEquals(3, entries.size)
      assertEquals("submit", entries[0].jsonObject["action"]!!.jsonPrimitive.content)
      assertEquals("receiving", entries[0].jsonObject["from"]!!.jsonPrimitive.content)
      assertEquals("task_assignment", entries[0].jsonObject["to"]!!.jsonPrimitive.content)
      assertEquals("op-1", entries[0].jsonObject["operator"]!!.jsonPrimitive.content)
      assertEquals("return", entries[1].jsonObject["action"]!!.jsonPrimitive.content)
      assertEquals("task_assignment", entries[1].jsonObject["from"]!!.jsonPrimitive.content)
      assertEquals("receiving", entries[1].jsonObject["to"]!!.jsonPrimitive.content)
      assertEquals("信息不全", entries[1].jsonObject["reason"]!!.jsonPrimitive.content)
      assertEquals("withdraw", entries[2].jsonObject["action"]!!.jsonPrimitive.content)
      assertEquals("receiving", entries[2].jsonObject["to"]!!.jsonPrimitive.content)

      // lastSubmittedBy：return 保留 op-1 → withdraw 清空（detail 面；JSON null 或缺键都算）
      val (dStatus, dBody) = client.getWith("/api/receipts/rcp-1", token = token("acme"))
      assertEquals(HttpStatusCode.OK, dStatus)
      assertEquals("receiving", json(dBody)["flowStatus"]!!.jsonPrimitive.content)
      val last = json(dBody)["lastSubmittedBy"]
      assertTrue(last == null || last is JsonNull)
    }
  }

  // === 7 阶段全 act（M03.F01.I08 / F02.I05 / F03.I12 / F05.I07 / F06.I05 / F07.I05 / F08.I05）===

  @Test
  @Fn(["M03.F01.I08"])
  fun `receiving act submit advances to task_assignment`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) {
          it.act("receiving", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val result = arr(body).first().jsonObject
    assertTrue(result["ok"]!!.jsonPrimitive.boolean)
    assertEquals("task_assignment", result["flowStatus"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F01.I08"])
  fun `act operator empty string maps to 400 operator is required before id lookup`() {
    // 校验先于 id 查找（SSOT act-route 顺序）：死 id 探针也必须先吃 operator 校验
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.act("receiving", """{"ids":["dead-id"],"action":"submit","operator":""}""")
        }
    assertEquals(HttpStatusCode.BadRequest, status)
    val obj = json(body)
    assertEquals("BAD_REQUEST", obj["code"]!!.jsonPrimitive.content)
    assertTrue(obj["message"]!!.jsonPrimitive.content.contains("operator is required"))
  }

  @Test
  @Fn(["M03.F01.I08"])
  fun `act not-found id returns bare array with ok false`() {
    // CT receipts-act 形状：200 裸数组逐单 ok:false（不 404 不抛）
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.act("receiving", """{"ids":["dead-id"],"action":"submit","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val arr = arr(body)
    assertEquals(1, arr.size)
    val result = arr.first().jsonObject
    assertEquals("dead-id", result["id"]!!.jsonPrimitive.content)
    assertTrue(!result["ok"]!!.jsonPrimitive.boolean)
    assertTrue(result["message"]!!.jsonPrimitive.content.contains("not found"))
  }

  @Test
  @Fn(["M03.F01.I08"])
  fun `withdraw outside receiving is invalid transition ok false`() {
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.task_assignment,
                        flowHistory = historyFor(FlowStatus.task_assignment),
                        lastSubmittedBy = "op-1",
                    ),
            ),
        )
    val (status, body) =
        withApp(repo) {
          it.act("assigning", """{"ids":["rcp-1"],"action":"withdraw","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val result = arr(body).first().jsonObject
    assertTrue(!result["ok"]!!.jsonPrimitive.boolean)
    assertTrue(result["message"]!!.jsonPrimitive.content.contains("Invalid transition"))
  }

  @Test
  @Fn(["M03.F02.I05"])
  fun `assigning act submit advances to data_entry`() {
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.task_assignment,
                        flowHistory = historyFor(FlowStatus.task_assignment),
                    ),
            ),
        )
    val (status, body) =
        withApp(repo) {
          it.act("assigning", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val result = arr(body).first().jsonObject
    assertTrue(result["ok"]!!.jsonPrimitive.boolean)
    assertEquals("data_entry", result["flowStatus"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F03.I12"])
  fun `data-entry act submit advances to review`() {
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.data_entry,
                        flowHistory = historyFor(FlowStatus.task_assignment, FlowStatus.data_entry),
                    ),
            ),
        )
    val (status, body) =
        withApp(repo) {
          it.act("data-entry", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val result = arr(body).first().jsonObject
    assertTrue(result["ok"]!!.jsonPrimitive.boolean)
    assertEquals("review", result["flowStatus"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F05.I07"])
  fun `review act stage mismatch returns ok false`() {
    // receipt 还在 receiving，打 review/act → ok:false "Stage mismatch"（不 404 不抛）
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) {
          it.act("review", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
        }
    assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
    val result = arr(body).first().jsonObject
    assertTrue(!result["ok"]!!.jsonPrimitive.boolean)
    assertTrue(result["message"]!!.jsonPrimitive.content.contains("Stage mismatch"))
    assertTrue(result["message"]!!.jsonPrimitive.content.contains("review"))
  }

  @Test
  @Fn(["M03.F06.I05"])
  fun `approve act submit advances to issuance and sets issuedAt`() {
    // 7 阶段语义：submit 到达 issuance 补 issuedAt（detail 面可观测）
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.approval,
                        flowHistory =
                            historyFor(
                                FlowStatus.task_assignment,
                                FlowStatus.data_entry,
                                FlowStatus.review,
                                FlowStatus.approval,
                            ),
                    ),
            ),
        )
    withApp(repo) { client ->
      val (status, body) =
          client.act("approve", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
      assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
      val result = arr(body).first().jsonObject
      assertTrue(result["ok"]!!.jsonPrimitive.boolean)
      assertEquals("issuance", result["flowStatus"]!!.jsonPrimitive.content)
      val (dStatus, dBody) = client.getWith("/api/receipts/rcp-1", token = token("acme"))
      assertEquals(HttpStatusCode.OK, dStatus)
      val issuedAt = json(dBody)["issuedAt"]
      assertTrue(
          issuedAt != null && issuedAt !is JsonNull && issuedAt.jsonPrimitive.content.isNotEmpty()
      )
    }
  }

  @Test
  @Fn(["M03.F07.I05"])
  fun `issuance act submit advances to archived and detail keeps issuedAt`() {
    // issuance 阶段 act：submit → archived（终态）；issuedAt 已在到达 issuance 时由前一步补（detail 面可观测）
    val issuedAt = "2026-12-15T00:00:00Z"
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.issuance,
                        flowHistory =
                            historyFor(
                                FlowStatus.task_assignment,
                                FlowStatus.data_entry,
                                FlowStatus.review,
                                FlowStatus.approval,
                                FlowStatus.issuance,
                            ),
                        issuedAt = issuedAt,
                    ),
            ),
        )
    withApp(repo) { client ->
      val (status, body) =
          client.act("issuance", """{"ids":["rcp-1"],"action":"submit","operator":"op-1"}""")
      assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
      val result = arr(body).first().jsonObject
      assertTrue(result["ok"]!!.jsonPrimitive.boolean)
      assertEquals("archived", result["flowStatus"]!!.jsonPrimitive.content)
      val (dStatus, dBody) = client.getWith("/api/receipts/rcp-1", token = token("acme"))
      assertEquals(HttpStatusCode.OK, dStatus)
      assertEquals(issuedAt, json(dBody)["issuedAt"]!!.jsonPrimitive.content)
    }
  }

  @Test
  @Fn(["M03.F08.I05"])
  fun `archived act submit appends audit history and return is invalid`() {
    // archived 终态：只收 submit（自转移 audit），reason 缺省 archived: post-archive audit；return → ok:false
    val repo =
        FakeReceiptRepo(
            listOf(
                receipt("rcp-1")
                    .copy(
                        flowStatus = FlowStatus.archived,
                        flowHistory =
                            historyFor(
                                FlowStatus.task_assignment,
                                FlowStatus.data_entry,
                                FlowStatus.review,
                                FlowStatus.approval,
                                FlowStatus.issuance,
                                FlowStatus.archived,
                            ),
                    ),
            ),
        )
    withApp(repo) { client ->
      val (status, body) =
          client.act("archived", """{"ids":["rcp-1"],"action":"submit","operator":"auditor"}""")
      assertTrue(status == HttpStatusCode.OK || status == HttpStatusCode.Created)
      val result = arr(body).first().jsonObject
      assertTrue(result["ok"]!!.jsonPrimitive.boolean)

      val (hStatus, hBody) = client.getWith("/api/receipts/rcp-1/history", token = token("acme"))
      assertEquals(HttpStatusCode.OK, hStatus)
      val entries = arr(hBody)
      val last = entries.last().jsonObject
      assertEquals("archived", last["to"]!!.jsonPrimitive.content)
      assertEquals("archived: post-archive audit", last["reason"]!!.jsonPrimitive.content)

      val (retStatus, retBody) =
          client.act("archived", """{"ids":["rcp-1"],"action":"return","operator":"op-1"}""")
      assertTrue(retStatus == HttpStatusCode.OK || retStatus == HttpStatusCode.Created)
      assertTrue(!arr(retBody).first().jsonObject["ok"]!!.jsonPrimitive.boolean)
    }
  }

  // === 任务分配（M03.F02.I01）===

  @Test
  @Fn(["M03.F02.I01"])
  fun `assign task writes assignee fields`() {
    val repo = FakeReceiptRepo(listOf(receipt("rcp-1")))
    val (status, body) =
        withApp(repo) {
          it.putJson(
              "/api/receipts/rcp-1/task",
              """{"assigneeId":"USER-A","assigneeName":"张三","plannedTestDate":"2026-12-20"}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals("USER-A", obj["assigneeId"]!!.jsonPrimitive.content)
    assertEquals("张三", obj["assigneeName"]!!.jsonPrimitive.content)
    assertEquals("2026-12-20", obj["plannedTestDate"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M03.F02.I01"])
  fun `assign task unknown id maps to 404`() {
    val (status, body) =
        withApp(FakeReceiptRepo()) {
          it.putJson(
              "/api/receipts/nope/task",
              """{"assigneeId":"USER-A"}""",
              token = token("acme"),
          )
        }
    assertEquals(HttpStatusCode.NotFound, status)
    assertEquals("NOT_FOUND", json(body)["code"]!!.jsonPrimitive.content)
  }

  // === 匿名边界（CT anonymous-401 形状，间接覆盖不挂 ID）===

  @Test
  fun `anonymous receipts list rejected as 401`() {
    val (status, body) = withApp(FakeReceiptRepo()) { it.getWith("/api/receipts") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }
}
