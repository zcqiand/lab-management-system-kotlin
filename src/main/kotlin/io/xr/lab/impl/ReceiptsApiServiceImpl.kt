package io.xr.lab.impl

import io.ktor.server.routing.RoutingCall
import io.xr.lab.shared.api.ReceiptsApiDelegate
import io.xr.lab.shared.models.AssignTaskRequest
import io.xr.lab.shared.models.CreateSampleReceiptRequest
import io.xr.lab.shared.models.FlowActionRequest
import io.xr.lab.shared.models.FlowActionResult
import io.xr.lab.shared.models.FlowHistoryEntry
import io.xr.lab.shared.models.FlowStatus
import io.xr.lab.shared.models.ReceiptsListReceipts200Response
import io.xr.lab.shared.models.SampleReceipt
import io.xr.lab.shared.models.UpdateSampleReceiptRequest

/**
 * receipts 域 impl（M03.F01.I01-I08 + M03.F02.I01/I05 + M03.F03.I12 + M03.F05-F08 act 收敛行； 域切片批 Task
 * 3）。 AuthApiServiceImpl/ContractsApiServiceImpl 同风格三钉：delegate 永不直接 respond，返回 DTO 或抛 typed 异常由
 * StatusPages 映射；每 op 首行 requireBearer；租户过滤只吃 token claim。 7 阶段 act 端点共用 act() 缝：operator
 * 契约必填（缺失=DTO 解析即 400；空串=BadRequestError("operator is required")， SSOT nextjs act-route 同款），校验先于 id
 * 查找（CT receipts-act-history 5.75 形状）。
 */
class ReceiptsApiServiceImpl(
    private val jwt: JwtIssuer,
    private val receipts: ReceiptRepository,
) : ReceiptsApiDelegate {

  override suspend fun receiptsListReceipts(
      page: Int?,
      pageSize: Int?,
      keyword: String?,
      contractId: String?,
      flowStatus: FlowStatus?,
      filter: String?,
      call: RoutingCall,
  ): ReceiptsListReceipts200Response {
    val claims = requireBearer(call, jwt)
    // page/pageSize 回显请求值（CT normalize 比对面；缺省 1/20）；越界高页 echo 不 clamp
    // （单裁 2026-12-16——单裁只罩高页回显）；<1 非法值钳回缺省（ContractsApiServiceImpl
    // 同款 takeIf 守卫，终审 Important 单修波：oracle num() 语义 n>0 才收，未钳制侧
    // Exposed offset 负数 → Postgres 500）
    val p = page?.takeIf { it >= 1 } ?: DEFAULT_PAGE
    val ps = pageSize?.takeIf { it >= 1 } ?: DEFAULT_PAGE_SIZE
    val result =
        receipts.listPage(
            requireTenantId(claims),
            contractId?.takeIf { it.isNotBlank() },
            flowStatus,
            filter?.takeIf { it.isNotBlank() },
            keyword?.takeIf { it.isNotBlank() },
            p,
            ps,
        )
    return ReceiptsListReceipts200Response(
        items = result.items,
        page = p,
        pageSize = ps,
        total = result.total,
    )
  }

  override suspend fun receiptsGetReceipt(id: String, call: RoutingCall): SampleReceipt {
    val claims = requireBearer(call, jwt)
    return receipts.findById(requireTenantId(claims), id)
        ?: throw NotFoundError("receipt not found: $id")
  }

  override suspend fun receiptsCreateReceipt(
      request: CreateSampleReceiptRequest,
      call: RoutingCall,
  ): SampleReceipt {
    val claims = requireBearer(call, jwt)
    // 必填 7 项（DTO 非空字段；nextjs route 同语义：缺/空 → 400，message 逐字段点名）
    val missing =
        listOf(
                "contractId" to request.contractId,
                "commissionCode" to request.commissionCode,
                "commissionDate" to request.commissionDate,
                "categoryCode" to request.categoryCode,
                "receivedBy" to request.receivedBy,
                "sampleSource" to request.sampleSource,
                "testCategory" to request.testCategory,
            )
            .filter { it.second.isBlank() }
            .map { it.first }
    if (missing.isNotEmpty()) {
      throw BadRequestError("${missing.joinToString(" / ")} are required")
    }
    return receipts.create(requireTenantId(claims), request)
  }

  override suspend fun receiptsUpdateReceipt(
      id: String,
      request: UpdateSampleReceiptRequest,
      call: RoutingCall,
  ): SampleReceipt {
    val claims = requireBearer(call, jwt)
    return receipts.update(requireTenantId(claims), id, request)
        ?: throw NotFoundError("receipt not found: $id")
  }

  override suspend fun receiptsDeleteReceipt(id: String, call: RoutingCall) {
    val claims = requireBearer(call, jwt)
    if (!receipts.delete(requireTenantId(claims), id)) {
      throw NotFoundError("receipt not found: $id")
    }
  }

  override suspend fun receiptsGetReceiptHistory(
      id: String,
      call: RoutingCall,
  ): List<FlowHistoryEntry> {
    val claims = requireBearer(call, jwt)
    // 存在但无历史 → 200 空数组（CT receipts-act-history 逐条断言面）；不存在 → 404
    return receipts.historyOf(requireTenantId(claims), id)
        ?: throw NotFoundError("receipt not found: $id")
  }

  override suspend fun receiptsAssignTask(
      id: String,
      request: AssignTaskRequest,
      call: RoutingCall,
  ): SampleReceipt {
    val claims = requireBearer(call, jwt)
    return receipts.setTask(
        requireTenantId(claims),
        id,
        request.assigneeId,
        request.assigneeName,
        request.plannedTestDate,
    ) ?: throw NotFoundError("receipt not found: $id")
  }

  override suspend fun receiptsActFlowReceiving(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.RECEIVING)

  override suspend fun receiptsActFlowAssigning(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.ASSIGNING)

  override suspend fun receiptsActFlowDataEntry(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.DATA_ENTRY)

  override suspend fun receiptsActFlowReview(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.REVIEW)

  override suspend fun receiptsActFlowApprove(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.APPROVE)

  override suspend fun receiptsActFlowIssuance(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.ISSUANCE)

  override suspend fun receiptsActFlowArchived(
      request: FlowActionRequest,
      call: RoutingCall,
  ): List<FlowActionResult> = act(call, request, ActStage.ARCHIVED)

  /** 7 act 端点共用缝：operator 校验先于 id 查找（SSOT act-route 顺序，死 id 探针即测）。 */
  private suspend fun act(
      call: RoutingCall,
      request: FlowActionRequest,
      stage: ActStage,
  ): List<FlowActionResult> {
    val claims = requireBearer(call, jwt)
    if (request.operator.isBlank()) {
      throw BadRequestError("operator is required")
    }
    return receipts.actForStage(
        requireTenantId(claims),
        stage,
        request.ids,
        request.action,
        request.operator,
        request.reason,
    )
  }
}
