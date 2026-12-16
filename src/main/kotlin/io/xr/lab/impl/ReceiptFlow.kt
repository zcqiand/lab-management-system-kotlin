package io.xr.lab.impl

import io.xr.lab.shared.models.FlowAction
import io.xr.lab.shared.models.FlowHistoryEntry
import io.xr.lab.shared.models.FlowStatus
import io.xr.lab.shared.models.SampleReceipt

/**
 * M03 接样单流程 act 状态机纯函数（域切片批 Task 3；SSOT=lab-nextjs src/lib/db-queries.ts actForStageDb /
 * actOneForStage oracle 语义，7 阶段全 act 模式）。 Exposed 真实现与测试 fake repo 共用本模块——状态机语义单源，repo 只管行读写。
 *
 * 语义钉（oracle 逐条镜像）：
 * - receipt 必须处于路径 stage 对应的 flowStatus，不匹配该条 ok:false "Stage mismatch: requires X but is Y"（信封由
 *   service 层组装，此处只出 to=null）。
 * - submit→下一阶 / return→上一阶；withdraw 仅 receiving 合法（自转移）。
 * - archived 终态只收 submit（自转移，history 追加当 audit，reason 缺省 ARCHIVED_AUDIT_REASON）。
 * - 附加维护：submit 写 lastSubmittedBy、进入 issuance 补 issuedAt；withdraw 清 lastSubmittedBy； return 保留。
 */
enum class ActStage(val required: FlowStatus) {
  /** POST /api/receipts/receiving/act（M03.F01.I08）。 */
  RECEIVING(FlowStatus.receiving),

  /** POST /api/receipts/assigning/act（M03.F02.I05）。 */
  ASSIGNING(FlowStatus.task_assignment),

  /** POST /api/receipts/data-entry/act（M03.F03.I12）。 */
  DATA_ENTRY(FlowStatus.data_entry),

  /** POST /api/receipts/review/act（M03.F05.I07）。 */
  REVIEW(FlowStatus.review),

  /** POST /api/receipts/approve/act（M03.F06.I05）。 */
  APPROVE(FlowStatus.approval),

  /** POST /api/receipts/issuance/act（M03.F07.I05）。 */
  ISSUANCE(FlowStatus.issuance),

  /** POST /api/receipts/archived/act（M03.F08.I05）。 */
  ARCHIVED(FlowStatus.archived),
}

/** archived 终态 audit 历史 reason 缺省值（oracle 逐字）。 */
const val ARCHIVED_AUDIT_REASON = "archived: post-archive audit"

/** 8 阶段全序（FlowStatus 枚举值序 = oracle FLOW_ORDER_FULL 同序）。 */
private val flowOrder: List<FlowStatus> = FlowStatus.entries.toList()

/**
 * 动作转移求值（纯函数）：返回动作后阶段；null = 非法转移（service 翻 "Invalid transition from {current} with {action}"）。
 * archived 终态只收 submit（自转移）。
 */
internal fun receiptTransitionTo(
    required: FlowStatus,
    current: FlowStatus,
    action: FlowAction,
): FlowStatus? {
  if (required == FlowStatus.archived) {
    return if (action == FlowAction.submit) FlowStatus.archived else null
  }
  val idx = flowOrder.indexOf(current)
  return when (action) {
    FlowAction.submit -> flowOrder.getOrNull(idx + 1)
    FlowAction.`return` -> flowOrder.getOrNull(idx - 1)
    // withdraw 仅 receiving 合法（自转移，对齐 springboot/aspnetcore）
    FlowAction.withdraw -> if (current == FlowStatus.receiving) FlowStatus.receiving else null
  }
}

/**
 * 动作落行（纯函数）：flowHistory append（action 真值，5.75 纪律）+ lastSubmittedBy/issuedAt 维护规则 + updatedAt 盖戳。 at
 * 由调用方注入（Exposed 面与 fake 面各取自身时钟）。
 */
// 状态机纯函数六入参（receipt/action/to/operator/reason/at）是语义单源形状本身：reason 与 at 拆对象反增仪式
@Suppress("LongParameterList")
internal fun applyFlowAction(
    receipt: SampleReceipt,
    action: FlowAction,
    to: FlowStatus,
    operator: String,
    reason: String?,
    at: String,
): SampleReceipt =
    receipt.copy(
        flowStatus = to,
        flowHistory =
            receipt.flowHistory +
                FlowHistoryEntry(
                    action = action,
                    from = receipt.flowStatus,
                    to = to,
                    operator = operator,
                    at = at,
                    reason = reason,
                ),
        lastSubmittedBy =
            when (action) {
              FlowAction.submit -> operator
              FlowAction.withdraw -> null
              FlowAction.`return` -> receipt.lastSubmittedBy
            },
        issuedAt =
            if (action == FlowAction.submit && to == FlowStatus.issuance) at else receipt.issuedAt,
        updatedAt = at,
    )
