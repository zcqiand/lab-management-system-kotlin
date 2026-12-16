package io.xr.harness

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.xr.lab.impl.FakeNoopClients
import io.xr.lab.impl.JwtIssuer
import io.xr.lab.impl.SummaryReceiptRow
import io.xr.lab.impl.SummaryRepository
import io.xr.lab.impl.SummaryStatsBundle
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * M05.F01 summary 域两 op（GET /api/summary 报告汇总 + GET /api/summary/stats 仪表盘统计）。 断言钉 CT 黑盒形状：summary
 * → 200 且 summaryName/columns/rows 必填齐全、normalize 后骨架全等（drop rows,summaryName—— columns 六列逐字钉死，列语义
 * SSOT = lab-nextjs /api/summary route，禁自造列名）； stats → 200 且 DashboardStats 必填齐全（含 wire 面
 * snake_case 键 pending_collect——shared 契约名，kotlin 生成面序列化保真钉）、normalize drop 计数后骨架无多余键； 匿名 401 /
 * claim 缺失 401。 聚合语义 （状态桶/漏斗/合格率/报告产出）逐项镜像 lab-nextjs route.ts + MaterialRates
 * 先例（laravel/springboot 家族同构）。 fixture 姿态照 ContractsApiTest（PER_CLASS + fake repo
 * 注入，testApplication 无网无库）。
 */
@Suppress("TooManyFunctions")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SummaryApiTest {

  private val cfg = testAppConfig()

  // 与 harnessModule 内部构造同 cfg → 同签名密钥，verify 互通
  private val jwt =
      JwtIssuer(cfg.jwtSigningKey, cfg.jwtIssuer, cfg.jwtTtlSeconds, cfg.jwtRefreshTtlSeconds)

  /** repo 测试用 key 形 fake claim（tenant_id="acme"；Task 5 前生产 claim 语义见 Task 5 批）。 */
  private fun token(tenant: String): String = jwt.issue("USER-A", tenant)

  /** summary 域 fake repo（内存行 + nextjs oracle 同款语义：tenant 过滤 + categoryCode 精确 + id 序不变）。 */
  private class FakeSummaryRepo(
      private val receipts: List<SummaryReceiptRow> = emptyList(),
      private val contractCount: Int = 0,
      private val sampleCount: Int = 0,
      private val summaryNameByCode: Map<String, String> = emptyMap(),
  ) : SummaryRepository {
    override suspend fun summaryRows(
        tenantId: String,
        categoryCode: String?,
    ): List<SummaryReceiptRow> =
        // 测试行全部归属 "acme"；tenant 过滤直吃传参（repo 不兜底）
        receipts
            .filter { tenantId == "acme" }
            .filter { categoryCode == null || it.categoryCode == categoryCode }

    override suspend fun statsBundle(tenantId: String): SummaryStatsBundle =
        SummaryStatsBundle(
            receipts = receipts.filter { tenantId == "acme" },
            contractCount = if (tenantId == "acme") contractCount else 0,
            sampleCount = if (tenantId == "acme") sampleCount else 0,
            summaryNameByCode = summaryNameByCode,
        )
  }

  /** 行工厂（变体用 .copy 出）；默认 acme/RN-001/receiving。 */
  private fun receipt(id: String): SummaryReceiptRow =
      SummaryReceiptRow(
          commissionCode = id,
          categoryCode = "RN-CONCRETE",
          projectName = "虹桥检测站工程",
          flowStatus = "receiving",
          result = null,
          reportCode = null,
          createdAt = "2026-12-01T00:00:00Z",
          testStartDate = null,
      )

  /** 单应用作用域：一个 testApplication 挂一个 harnessModule（域测试只需 fake repo 缝，saas 走 noop）。 */
  private fun <T : Any> withApp(
      summary: SummaryRepository,
      block: suspend (HttpClient) -> T,
  ): T {
    lateinit var result: T
    runBlocking {
      testApplication {
        application {
          harnessModule(cfg, FakeNoopClients.auth, FakeNoopClients.me, summary = summary)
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

  private fun json(body: String): JsonObject = Json.parseToJsonElement(body).jsonObject

  // === GET /api/summary（M05.F01.I01 报告汇总）===

  @Test
  @Fn(["M05.F01.I01"])
  fun `summary returns 200 with summaryName columns rows required keys`() {
    val repo = FakeSummaryRepo(receipts = listOf(receipt("WT-001"), receipt("WT-002")))
    val (status, body) = withApp(repo) { it.getWith("/api/summary", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    // CT 契约面：summaryName/columns/rows 必填齐全 + columns/rows 数组
    assertTrue(obj.containsKey("summaryName"))
    assertEquals("报告汇总（ALL）", obj["summaryName"]!!.jsonPrimitive.content)
    assertTrue(obj["columns"]!!.jsonArray.isNotEmpty())
    assertTrue(obj["rows"]!!.jsonArray.isNotEmpty())
  }

  @Test
  @Fn(["M05.F01.I01"])
  fun `summary columns skeleton matches nextjs oracle verbatim`() {
    // normalize（drop rows,summaryName）后骨架全等 → columns 六列逐字钉死（列语义 SSOT=nextjs，禁自造列名）
    val repo = FakeSummaryRepo(receipts = listOf(receipt("WT-001")))
    val (status, body) = withApp(repo) { it.getWith("/api/summary", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val columns = json(body)["columns"]!!.jsonArray.map { it.jsonObject }
    assertEquals(6, columns.size)
    val expected =
        listOf(
            "commissionCode" to "委托编号",
            "categoryCode" to "报告类别",
            "projectName" to "工程名称",
            "flowStatus" to "流程状态",
            "result" to "结论",
            "reportCode" to "报告编号",
        )
    expected.forEachIndexed { index, (key, label) ->
      assertEquals(key, columns[index]["key"]!!.jsonPrimitive.content)
      assertEquals(label, columns[index]["label"]!!.jsonPrimitive.content)
    }
  }

  @Test
  @Fn(["M05.F01.I01"])
  fun `summary rows project six oracle keys with empty-string fallback`() {
    // oracle route ?? "" 语义：6 列键全在，null 折空串（nextjs rows.map 逐键镜像）
    val repo =
        FakeSummaryRepo(
            receipts =
                listOf(
                    receipt("WT-001")
                        .copy(
                            commissionCode = "WT-001",
                            categoryCode = "RN-CONCRETE",
                            projectName = null,
                            flowStatus = "data_entry",
                            result = "pass",
                            reportCode = null,
                        )
                ),
        )
    val (status, body) = withApp(repo) { it.getWith("/api/summary", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val row = json(body)["rows"]!!.jsonArray.first().jsonObject
    assertEquals(6, row.size)
    assertEquals("WT-001", row["commissionCode"]!!.jsonPrimitive.content)
    assertEquals("RN-CONCRETE", row["categoryCode"]!!.jsonPrimitive.content)
    assertEquals("", row["projectName"]!!.jsonPrimitive.content)
    assertEquals("data_entry", row["flowStatus"]!!.jsonPrimitive.content)
    assertEquals("pass", row["result"]!!.jsonPrimitive.content)
    assertEquals("", row["reportCode"]!!.jsonPrimitive.content)
  }

  @Test
  @Fn(["M05.F01.I01"])
  fun `summary categoryCode ALL does not filter and named category filters rows`() {
    // oracle：categoryCode=ALL 不过滤；具体类别精确过滤当前租户接样单
    val repo =
        FakeSummaryRepo(
            receipts =
                listOf(
                    receipt("WT-001"),
                    receipt("WT-002").copy(categoryCode = "RN-REBAR"),
                ),
        )
    val (allStatus, allBody) =
        withApp(repo) { it.getWith("/api/summary?categoryCode=ALL", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, allStatus)
    assertEquals(2, json(allBody)["rows"]!!.jsonArray.size)
    assertEquals("报告汇总（ALL）", json(allBody)["summaryName"]!!.jsonPrimitive.content)

    val (filteredStatus, filteredBody) =
        withApp(repo) { it.getWith("/api/summary?categoryCode=RN-REBAR", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, filteredStatus)
    val filtered = json(filteredBody)
    assertEquals("报告汇总（RN-REBAR）", filtered["summaryName"]!!.jsonPrimitive.content)
    assertEquals(1, filtered["rows"]!!.jsonArray.size)
    assertEquals(
        "WT-002",
        filtered["rows"]!!.jsonArray.first().jsonObject["commissionCode"]!!.jsonPrimitive.content,
    )
  }

  @Test
  @Fn(["M05.F01.I01"])
  fun `summary tenant filter eats token claim only`() {
    // fake repo 里 heco 租户恒空——其他租户行不跨界（repo 过滤直吃 claim 传参）
    val repo = FakeSummaryRepo(receipts = listOf(receipt("WT-001")))
    val (status, body) = withApp(repo) { it.getWith("/api/summary", token = token("heco")) }
    assertEquals(HttpStatusCode.OK, status)
    assertTrue(json(body)["rows"]!!.jsonArray.isEmpty())
  }

  // === GET /api/summary/stats（M05.F01.I06 基础端点 + I03 核心指标 + I04 任务漏斗）===

  @Test
  @Fn(["M05.F01.I06"])
  fun `stats returns 200 with base required fields`() {
    // CT 契约面（M05.F01.I06 基础字段）：contractCount/receiptCount/sampleCount +
    // reportCountByStatus{draft,reviewing,issued} + pendingTaskCount——键名照 shared 契约逐字
    val repo = FakeSummaryRepo(contractCount = 3, sampleCount = 5)
    val (status, body) = withApp(repo) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    for (key in
        listOf(
            "contractCount",
            "receiptCount",
            "sampleCount",
            "reportCountByStatus",
            "pendingTaskCount",
        )) {
      assertTrue(obj.containsKey(key), "少了 $key")
    }
    val rcs = obj["reportCountByStatus"]!!.jsonObject
    for (key in listOf("draft", "reviewing", "issued")) {
      assertTrue(rcs.containsKey(key), "reportCountByStatus 少了 $key")
    }
    assertEquals(3, obj["contractCount"]!!.jsonPrimitive.int)
    assertEquals(5, obj["sampleCount"]!!.jsonPrimitive.int)
    assertEquals(0, obj["receiptCount"]!!.jsonPrimitive.int)
  }

  @Test
  @Fn(["M05.F01.I06"])
  fun `stats reportCountByStatus aggregates three buckets per oracle`() {
    // oracle 桶语义：draft=receiving+task_assignment+data_entry；reviewing=review+approval；
    // issued=issuance+archived+completed
    val repo =
        FakeSummaryRepo(
            receipts =
                listOf(
                    receipt("r1").copy(flowStatus = "receiving"),
                    receipt("r2").copy(flowStatus = "receiving"),
                    receipt("r3").copy(flowStatus = "task_assignment"),
                    receipt("r4").copy(flowStatus = "data_entry"),
                    receipt("r5").copy(flowStatus = "review"),
                    receipt("r6").copy(flowStatus = "approval"),
                    receipt("r7").copy(flowStatus = "issuance"),
                    receipt("r8").copy(flowStatus = "archived"),
                    receipt("r9").copy(flowStatus = "completed"),
                ),
        )
    val (status, body) = withApp(repo) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(9, obj["receiptCount"]!!.jsonPrimitive.int)
    val rcs = obj["reportCountByStatus"]!!.jsonObject
    assertEquals(4, rcs["draft"]!!.jsonPrimitive.int)
    assertEquals(2, rcs["reviewing"]!!.jsonPrimitive.int)
    assertEquals(3, rcs["issued"]!!.jsonPrimitive.int)
    assertEquals(3, obj["pendingTaskCount"]!!.jsonPrimitive.int)
  }

  /** I03 共用夹具（拆两测试共享，detekt LongMethod）：今日/材料桶/报告产出三面数据。 */
  private fun coreMetricsRepo(): FakeSummaryRepo {
    val today = Instant.now().truncatedTo(ChronoUnit.DAYS).toString().take(10)
    return FakeSummaryRepo(
        receipts =
            listOf(
                // 今日 createdAt → todayTestCount（RN-OTHER = 码表无命中，不混入材料桶）
                receipt("r1")
                    .copy(
                        categoryCode = "RN-OTHER",
                        createdAt = "${Instant.now().toString().take(10)}T08:00:00Z",
                    ),
                // 今日 testStartDate → todayTestCount
                receipt("r2").copy(categoryCode = "RN-OTHER", testStartDate = today),
                // 非今日双空 → 不计
                receipt("r3").copy(categoryCode = "RN-OTHER"),
                // 混凝土材料 3 行：2 pass 1 非 pass → rate 0.667（Math.round 三位小数）
                receipt("c1").copy(categoryCode = "RN-CONCRETE", result = "pass"),
                receipt("c2").copy(categoryCode = "RN-CONCRETE", result = "pass"),
                receipt("c3").copy(categoryCode = "RN-CONCRETE", result = "fail"),
                // 钢筋材料 1 行 pass；无码表命中（RN-OTHER）→ 不入桶
                receipt("s1").copy(categoryCode = "RN-REBAR", result = "pass"),
                receipt("x1").copy(categoryCode = "RN-OTHER", result = "pass"),
                // 报告产出：reportCode 非空 → generated；review/approval → pending
                receipt("g1")
                    .copy(
                        categoryCode = "RN-OTHER",
                        reportCode = "RPT-001",
                        flowStatus = "data_entry",
                    ),
                receipt("g2")
                    .copy(
                        categoryCode = "RN-OTHER",
                        reportCode = "RPT-002",
                        flowStatus = "review",
                    ),
            ),
        summaryNameByCode =
            mapOf(
                "RN-CONCRETE" to "混凝土试块",
                "RN-REBAR" to "钢筋机械连接",
            ),
    )
  }

  @Test
  @Fn(["M05.F01.I03"])
  fun `stats core metrics mirror oracle semantics`() {
    // I03：todayTestCount（createdAt 起头 OR testStartDate=今日 UTC）+ qualifiedRateByMaterial
    // （码表 summaryName 关键词归类，rate 三位小数）
    val (status, body) =
        withApp(coreMetricsRepo()) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    assertEquals(2, obj["todayTestCount"]!!.jsonPrimitive.int)

    val qrm = obj["qualifiedRateByMaterial"]!!.jsonObject
    for (mat in listOf("concrete", "rebar", "sand")) {
      val e = qrm[mat]!!.jsonObject
      for (k in listOf("total", "pass", "rate")) {
        assertTrue(e.containsKey(k), "qualifiedRateByMaterial.$mat 少了 $k")
      }
    }
    assertEquals(3, qrm["concrete"]!!.jsonObject["total"]!!.jsonPrimitive.int)
    assertEquals(2, qrm["concrete"]!!.jsonObject["pass"]!!.jsonPrimitive.int)
    assertEquals(0.667, qrm["concrete"]!!.jsonObject["rate"]!!.jsonPrimitive.content.toDouble())
    assertEquals(1, qrm["rebar"]!!.jsonObject["total"]!!.jsonPrimitive.int)
    assertEquals(1, qrm["rebar"]!!.jsonObject["pass"]!!.jsonPrimitive.int)
    assertEquals(1.0, qrm["rebar"]!!.jsonObject["rate"]!!.jsonPrimitive.content.toDouble())
    assertEquals(0, qrm["sand"]!!.jsonObject["total"]!!.jsonPrimitive.int)
    assertEquals(0.0, qrm["sand"]!!.jsonObject["rate"]!!.jsonPrimitive.content.toDouble())
  }

  @Test
  @Fn(["M05.F01.I03"])
  fun `stats report output mirror oracle semantics`() {
    // I03 报告产出量：reportCode truthy → generated；review/approval → pending；
    // issuance/archived/completed → issued
    val (status, body) =
        withApp(coreMetricsRepo()) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val obj = json(body)
    val ros = obj["reportOutputByStatus"]!!.jsonObject
    for (key in listOf("generated", "pending", "issued")) {
      assertTrue(ros.containsKey(key), "reportOutputByStatus 少了 $key")
    }
    assertEquals(2, ros["generated"]!!.jsonPrimitive.int)
    assertEquals(1, ros["pending"]!!.jsonPrimitive.int)
    assertEquals(0, ros["issued"]!!.jsonPrimitive.int)
  }

  @Test
  @Fn(["M05.F01.I04"])
  fun `stats funnel six stages with contract wire key pending_collect`() {
    // I04 六段漏斗；wire 键名照 shared 契约逐字：pending_collect 是 snake_case（kotlin 生成面
    // 序列化保真钉——生成器折 camelCase 且不落 SerialName 的缺口由本测试钉死防复发）
    val repo =
        FakeSummaryRepo(
            receipts =
                listOf(
                    receipt("f1").copy(flowStatus = "receiving"),
                    receipt("f2").copy(flowStatus = "task_assignment"),
                    receipt("f3").copy(flowStatus = "data_entry"),
                    receipt("f4").copy(flowStatus = "data_entry", reportCode = "RPT-1"),
                    receipt("f5").copy(flowStatus = "review"),
                    receipt("f6").copy(flowStatus = "approval"),
                    receipt("f7").copy(flowStatus = "issuance"),
                ),
        )
    val (status, body) = withApp(repo) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val fbs = json(body)["funnelByStage"]!!.jsonObject
    for (key in
        listOf(
            "pending_collect",
            "received",
            "testing",
            "reporting",
            "reviewing",
            "issued",
        )) {
      assertTrue(fbs.containsKey(key), "funnelByStage 少了 $key")
    }
    assertEquals(1, fbs["pending_collect"]!!.jsonPrimitive.int)
    assertEquals(1, fbs["received"]!!.jsonPrimitive.int)
    // testing=data_entry 且无 reportCode；reporting=data_entry 且 reportCode 已有
    assertEquals(1, fbs["testing"]!!.jsonPrimitive.int)
    assertEquals(1, fbs["reporting"]!!.jsonPrimitive.int)
    assertEquals(2, fbs["reviewing"]!!.jsonPrimitive.int)
    assertEquals(1, fbs["issued"]!!.jsonPrimitive.int)
  }

  @Test
  @Fn(["M05.F01.I06"])
  fun `stats skeleton after normalize drop counts has no extra keys`() {
    // CT normalize（drop 计数全族 + witnessStats B 通道字段）后骨架全等 → 骨架键集合 =
    // drop 清单本身，禁多余键（kotlin 契约面无 witnessStats：shared 契约未收，CT drop 行在案）
    val repo = FakeSummaryRepo(contractCount = 1, sampleCount = 1)
    val (status, body) = withApp(repo) { it.getWith("/api/summary/stats", token = token("acme")) }
    assertEquals(HttpStatusCode.OK, status)
    val dropped =
        setOf(
            "contractCount",
            "receiptCount",
            "sampleCount",
            "pendingTaskCount",
            "todayTestCount",
            "reportCountByStatus",
            "reportOutputByStatus",
            "qualifiedRateByMaterial",
            "funnelByStage",
        )
    val extra = json(body).keys.filterNot { it in dropped }
    assertTrue(extra.isEmpty(), "stats 骨架出现 drop 清单外的键: $extra")
  }

  // === 边界（CT anonymous-401 形状 + claim 缺失；设施姿态不挂 ID）===

  @Test
  fun `anonymous summary rejected as 401`() {
    val (status, body) = withApp(FakeSummaryRepo()) { it.getWith("/api/summary") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  @Test
  fun `anonymous stats rejected as 401`() {
    val (status, body) = withApp(FakeSummaryRepo()) { it.getWith("/api/summary/stats") }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }

  @Test
  fun `missing tenant_id claim rejected as 401`() {
    // 租户过滤只吃 token claim，缺失即 401（禁 demo 兜底，L0.no_fallback）
    val (status, body) =
        withApp(FakeSummaryRepo()) { it.getWith("/api/summary", token = jwt.issue("USER-A", null)) }
    assertEquals(HttpStatusCode.Unauthorized, status)
    assertEquals("INVALID_CREDENTIALS", json(body)["code"]!!.jsonPrimitive.content)
  }
}
