package io.xr.lab.impl

import io.ktor.server.routing.RoutingCall
import io.xr.lab.shared.api.TestRecordsApiDelegate
import io.xr.lab.shared.models.CreateTestRecordRequest
import io.xr.lab.shared.models.TestRecord
import io.xr.lab.shared.models.TestRecordsListTestRecords200Response
import io.xr.lab.shared.models.TestRecordsSetVerdictRequest
import io.xr.lab.shared.models.UpdateTestRecordRequest

/**
 * M03.F03 检测记录 CRUD + I11 人工改判 impl（AuthApiServiceImpl 同风格三钉：delegate 永不直接 respond，返回 DTO 或抛 typed
 * 异常由 StatusPages 映射；每 op 首行 requireBearer；租户过滤只吃 token claim）。
 * sampleId/parameterCode/requirement/result 契约必填由 receive 层兜住（DTO 无 ?）；禁 demo 字面量兜底（ADR-0019）。
 */
class TestRecordsApiServiceImpl(
    private val jwt: JwtIssuer,
    private val testRecords: TestRecordRepository,
) : TestRecordsApiDelegate {

  override suspend fun testRecordsListTestRecords(
      page: Int?,
      pageSize: Int?,
      sampleId: String?,
      parameterCode: String?,
      call: RoutingCall,
  ): TestRecordsListTestRecords200Response {
    val claims = requireBearer(call, jwt)
    val tenantId = requireTenantId(claims)
    val p = page?.takeIf { it >= 1 } ?: DEFAULT_PAGE
    val ps = pageSize?.takeIf { it >= 1 } ?: DEFAULT_PAGE_SIZE
    val result =
        testRecords.listPage(
            tenantId,
            sampleId?.takeIf { it.isNotBlank() },
            parameterCode?.takeIf { it.isNotBlank() },
            p,
            ps,
        )
    // envelope 四键 page/pageSize/total/items；page/pageSize 回显请求值（CT normalize 比对面，越界不 clamp）
    return TestRecordsListTestRecords200Response(
        items = result.items,
        page = p,
        pageSize = ps,
        total = result.total,
    )
  }

  override suspend fun testRecordsGetTestRecord(id: String, call: RoutingCall): TestRecord {
    val claims = requireBearer(call, jwt)
    return testRecords.findById(requireTenantId(claims), id)
        ?: throw NotFoundError("test record not found: $id")
  }

  override suspend fun testRecordsCreateTestRecord(
      request: CreateTestRecordRequest,
      call: RoutingCall,
  ): TestRecord {
    val claims = requireBearer(call, jwt)
    return testRecords.create(requireTenantId(claims), request)
  }

  override suspend fun testRecordsUpdateTestRecord(
      id: String,
      request: UpdateTestRecordRequest,
      call: RoutingCall,
  ): TestRecord {
    val claims = requireBearer(call, jwt)
    return testRecords.update(requireTenantId(claims), id, request)
        ?: throw NotFoundError("test record not found: $id")
  }

  override suspend fun testRecordsSetVerdict(
      id: String,
      request: TestRecordsSetVerdictRequest,
      call: RoutingCall,
  ): TestRecord {
    val claims = requireBearer(call, jwt)
    return testRecords.setVerdict(requireTenantId(claims), id, request.verdict)
        ?: throw NotFoundError("test record not found: $id")
  }

  override suspend fun testRecordsDeleteTestRecord(id: String, call: RoutingCall) {
    val claims = requireBearer(call, jwt)
    if (!testRecords.delete(requireTenantId(claims), id)) {
      throw NotFoundError("test record not found: $id")
    }
  }
}
