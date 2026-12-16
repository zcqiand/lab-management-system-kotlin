package io.xr.lab.impl

import io.ktor.server.routing.RoutingCall
import io.xr.lab.shared.api.SamplesApiDelegate
import io.xr.lab.shared.models.CreateSampleRequest
import io.xr.lab.shared.models.Sample
import io.xr.lab.shared.models.SamplesListSamples200Response
import io.xr.lab.shared.models.UpdateSampleExtRequest
import io.xr.lab.shared.models.UpdateSampleRequest

/**
 * M03.F03 样品 CRUD + M03.F01.I07 ext 整体替换 impl（AuthApiServiceImpl 同风格三钉：delegate 永不直接 respond，返回 DTO
 * 或抛 typed 异常由 StatusPages 映射；每 op 首行 requireBearer；租户过滤只吃 token claim）。
 *
 * ext 缺失 400 由生成路由 receive 层兜住：UpdateSampleExtRequest.ext 无 ?（契约必填），缺键/坏 body 在 call.receive 阶段即翻
 * BadRequestException → 400 BAD_REQUEST——schema 校验先于存在性，与 nextjs oracle「缺 ext 不该 因 id 查不到被 404
 * 掩盖」同语义（5.89 批）。impl 收到的 ext 恒非 null。
 */
class SamplesApiServiceImpl(
    private val jwt: JwtIssuer,
    private val samples: SampleRepository,
) : SamplesApiDelegate {

  override suspend fun samplesListSamples(
      page: Int?,
      pageSize: Int?,
      receiptId: String?,
      keyword: String?,
      call: RoutingCall,
  ): SamplesListSamples200Response {
    val claims = requireBearer(call, jwt)
    val tenantId = requireTenantId(claims)
    val p = page?.takeIf { it >= 1 } ?: DEFAULT_PAGE
    val ps = pageSize?.takeIf { it >= 1 } ?: DEFAULT_PAGE_SIZE
    val result =
        samples.listPage(
            tenantId,
            receiptId?.takeIf { it.isNotBlank() },
            keyword?.takeIf { it.isNotBlank() },
            p,
            ps,
        )
    // envelope 四键 page/pageSize/total/items；page/pageSize 回显请求值（CT normalize 比对面，越界不 clamp）
    return SamplesListSamples200Response(
        items = result.items,
        page = p,
        pageSize = ps,
        total = result.total,
    )
  }

  override suspend fun samplesGetSample(id: String, call: RoutingCall): Sample {
    val claims = requireBearer(call, jwt)
    return samples.findById(requireTenantId(claims), id)
        ?: throw NotFoundError("sample not found: $id")
  }

  override suspend fun samplesCreateSample(
      request: CreateSampleRequest,
      call: RoutingCall,
  ): Sample {
    val claims = requireBearer(call, jwt)
    // receiptId/sampleCode 契约必填由 receive 层兜住（DTO 无 ?）；缺失/空值不在此兜底，禁 demo 字面量（ADR-0019）
    return samples.create(requireTenantId(claims), request)
  }

  override suspend fun samplesUpdateSample(
      id: String,
      request: UpdateSampleRequest,
      call: RoutingCall,
  ): Sample {
    val claims = requireBearer(call, jwt)
    return samples.update(requireTenantId(claims), id, request)
        ?: throw NotFoundError("sample not found: $id")
  }

  override suspend fun samplesUpdateSampleExt(
      id: String,
      request: UpdateSampleExtRequest,
      call: RoutingCall,
  ): Sample {
    val claims = requireBearer(call, jwt)
    return samples.updateExt(requireTenantId(claims), id, request.ext)
        ?: throw NotFoundError("sample not found: $id")
  }

  override suspend fun samplesDeleteSample(id: String, call: RoutingCall) {
    val claims = requireBearer(call, jwt)
    if (!samples.delete(requireTenantId(claims), id)) {
      throw NotFoundError("sample not found: $id")
    }
  }
}
