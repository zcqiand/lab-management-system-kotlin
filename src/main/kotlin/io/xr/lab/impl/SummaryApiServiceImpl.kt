package io.xr.lab.impl

import io.ktor.server.routing.RoutingCall
import io.xr.lab.shared.api.SummaryApiDelegate
import io.xr.lab.shared.models.DashboardStats
import io.xr.lab.shared.models.DashboardStatsFunnelByStage
import io.xr.lab.shared.models.DashboardStatsQualifiedRateByMaterial
import io.xr.lab.shared.models.DashboardStatsReportCountByStatus
import io.xr.lab.shared.models.DashboardStatsReportOutputByStatus
import io.xr.lab.shared.models.MaterialQualifiedRate
import io.xr.lab.shared.models.SummaryColumn
import io.xr.lab.shared.models.SummaryData
import java.time.Instant

/**
 * M05.F01 summary 域 impl（AuthApiServiceImpl 同风格三钉：delegate 永不直接 respond，返回 DTO 或抛 typed 异常由
 * StatusPages 映射；每 op 首行 requireBearer；租户过滤只吃 token claim）。 形状 SSOT = lab-nextjs
 * /api/summary(+stats) route——列语义、聚合 语义、summaryName 模板逐字镜像，禁自造列名。
 */
class SummaryApiServiceImpl(
    private val jwt: JwtIssuer,
    private val summaries: SummaryRepository,
) : SummaryApiDelegate {

  // 汇总表六列（nextjs /api/summary route columns 逐字镜像；key/label 一对一）
  private val summaryColumns =
      listOf(
          SummaryColumn(key = "commissionCode", label = "委托编号"),
          SummaryColumn(key = "categoryCode", label = "报告类别"),
          SummaryColumn(key = "projectName", label = "工程名称"),
          SummaryColumn(key = "flowStatus", label = "流程状态"),
          SummaryColumn(key = "result", label = "结论"),
          SummaryColumn(key = "reportCode", label = "报告编号"),
      )

  // 码表 summaryName → 材料关键词（nextjs MATERIAL_KEYWORDS 逐字镜像；LinkedHashMap 序 =
  // 命中判定按 concrete → rebar → sand 顺序短路，laravel MaterialRates 同构先例）
  private val materialKeywords =
      linkedMapOf(
          "concrete" to listOf("混凝土", "水泥"),
          "rebar" to listOf("钢筋", "钢材", "焊接", "机械连接", "连接"),
          "sand" to listOf("砂", "碎（卵）石", "轻集料", "颗粒级配"),
      )

  override suspend fun summaryGetReportSummary(
      categoryCode: String?,
      dateFrom: String?,
      dateTo: String?,
      call: RoutingCall,
  ): SummaryData {
    val claims = requireBearer(call, jwt)
    val tenantId = requireTenantId(claims)
    // oracle route 只消费 categoryCode（dateFrom/dateTo 契约面在册但 oracle 未过滤——同形忽略）；
    // summaryName 模板吃原始 query 值（缺省 ALL）
    val effectiveCategory = categoryCode ?: "ALL"
    val rows =
        summaries.summaryRows(
            tenantId,
            if (effectiveCategory == "ALL") null else effectiveCategory,
        )
    return SummaryData(
        summaryName = "报告汇总（$effectiveCategory）",
        columns = summaryColumns,
        // oracle rows.map ?? "" 语义：6 列键全在，null 折空串
        rows =
            rows.map { r ->
              mapOf(
                  "commissionCode" to (r.commissionCode ?: ""),
                  "categoryCode" to (r.categoryCode ?: ""),
                  "projectName" to (r.projectName ?: ""),
                  "flowStatus" to (r.flowStatus ?: ""),
                  "result" to (r.result ?: ""),
                  "reportCode" to (r.reportCode ?: ""),
              )
            },
    )
  }

  override suspend fun summaryGetDashboardStats(call: RoutingCall): DashboardStats {
    val claims = requireBearer(call, jwt)
    val bundle = summaries.statsBundle(requireTenantId(claims))
    val rows = bundle.receipts
    // oracle today()：new Date().toISOString().slice(0,10)——UTC 日界
    val today = Instant.now().toString().take(UTC_DATE_PREFIX_LENGTH)

    fun byStatus(status: String) = rows.count { it.flowStatus == status }
    val reviewingCount = byStatus("review") + byStatus("approval")
    val issuedCount = byStatus("issuance") + byStatus("archived") + byStatus("completed")

    // I03 今日试验总数：createdAt 起头 OR testStartDate 是今日
    val todayTestCount = rows.count {
      (it.createdAt?.startsWith(today) == true) || it.testStartDate == today
    }

    // I03 报告产出量：按 reportCode truthy + flowStatus 切分（oracle 同款三段）
    val reportOutputByStatus =
        DashboardStatsReportOutputByStatus(
            generated = rows.count { !it.reportCode.isNullOrEmpty() },
            pending = reviewingCount,
            issued = issuedCount,
        )

    // I04 任务漏斗六段（oracle 逐段镜像：testing=data_entry 无 reportCode、reporting=有）
    val funnelByStage =
        DashboardStatsFunnelByStage(
            pendingCollect = byStatus("receiving"),
            received = byStatus("task_assignment"),
            testing = rows.count { it.flowStatus == "data_entry" && it.reportCode.isNullOrEmpty() },
            reporting =
                rows.count { it.flowStatus == "data_entry" && !it.reportCode.isNullOrEmpty() },
            reviewing = reviewingCount,
            issued = issuedCount,
        )

    return DashboardStats(
        contractCount = bundle.contractCount,
        receiptCount = rows.size,
        sampleCount = bundle.sampleCount,
        // 既有三桶（I06 基础字段，oracle 向后兼容段）
        reportCountByStatus =
            DashboardStatsReportCountByStatus(
                draft =
                    byStatus("receiving") + byStatus("task_assignment") + byStatus("data_entry"),
                reviewing = reviewingCount,
                issued = issuedCount,
            ),
        pendingTaskCount =
            byStatus("task_assignment") + byStatus("data_entry") + byStatus("review"),
        todayTestCount = todayTestCount,
        qualifiedRateByMaterial = qualifiedRateByMaterial(rows, bundle.summaryNameByCode),
        reportOutputByStatus = reportOutputByStatus,
        funnelByStage = funnelByStage,
    )
  }

  /** categoryCode → 码表 summaryName 关键词归类；无码 / 无命中 → null（不入桶，laravel MaterialRates 同构）。 */
  private fun materialOf(categoryCode: String?, summaryNameByCode: Map<String, String>): String? {
    val summaryName = summaryNameByCode[categoryCode] ?: ""
    for ((material, keywords) in materialKeywords) {
      if (keywords.any { summaryName.contains(it) }) {
        return material
      }
    }
    return null
  }

  /**
   * 按材料类型合格率：rate 三位小数（Math.round(pass/total*1000)/1000.0，oracle Math.round 逐语义）； 三桶全键必填（CT
   * DashboardStats 契约面 concrete/rebar/sand × total/pass/rate）。
   */
  private fun qualifiedRateByMaterial(
      rows: List<SummaryReceiptRow>,
      summaryNameByCode: Map<String, String>,
  ): DashboardStatsQualifiedRateByMaterial {
    val totals = linkedMapOf("concrete" to 0, "rebar" to 0, "sand" to 0)
    val passes = linkedMapOf("concrete" to 0, "rebar" to 0, "sand" to 0)
    for (row in rows) {
      val material = materialOf(row.categoryCode, summaryNameByCode) ?: continue
      totals[material] = (totals[material] ?: 0) + 1
      if (row.result == "pass") {
        passes[material] = (passes[material] ?: 0) + 1
      }
    }
    fun bucket(material: String): MaterialQualifiedRate {
      val total = totals.getValue(material)
      val pass = passes.getValue(material)
      val rate =
          if (total > 0)
              Math.round(pass.toDouble() * RATE_PRECISION / total) / RATE_PRECISION_DOUBLE
          else 0.0
      return MaterialQualifiedRate(total = total, pass = pass, rate = rate)
    }
    return DashboardStatsQualifiedRateByMaterial(
        concrete = bucket("concrete"),
        rebar = bucket("rebar"),
        sand = bucket("sand"),
    )
  }
}

/** oracle today()=toISOString().slice(0,10)——UTC 日期串截取长度（detekt MagicNumber 顶层常量）。 */
private const val UTC_DATE_PREFIX_LENGTH = 10

/** 合格率三位小数：round(pass/total*1000)/1000.0（oracle Math.round 逐语义）。 */
private const val RATE_PRECISION = 1000
private const val RATE_PRECISION_DOUBLE = 1000.0
