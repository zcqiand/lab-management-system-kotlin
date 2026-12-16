package io.xr.lab.impl

import io.ktor.server.routing.RoutingCall
import io.xr.lab.shared.api.ContractsApiDelegate
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.ContractsListContracts200Response
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.UpdateContractRequest

/** list 分页 defaults（nextjs oracle pageOf 语义：page=1、pageSize=20，无 cap——CT pageSize=500 语义保留）。 */
private const val DEFAULT_PAGE = 1
private const val DEFAULT_PAGE_SIZE = 20

/**
 * M02.F01 合同管理 impl（AuthApiServiceImpl 同风格三钉：delegate 永不直接 respond，返回 DTO 或抛 typed 异常由 StatusPages
 * 映射；每 op 首行 requireBearer；租户过滤只吃 token claim）。
 */
class ContractsApiServiceImpl(
    private val jwt: JwtIssuer,
    private val contracts: ContractRepository,
) : ContractsApiDelegate {

  override suspend fun contractsListContracts(
      page: Int?,
      pageSize: Int?,
      keyword: String?,
      status: ContractStatus?,
      call: RoutingCall,
  ): ContractsListContracts200Response {
    val claims = requireBearer(call, jwt)
    val tenantId = requireTenantId(claims)
    val p = page?.takeIf { it >= 1 } ?: DEFAULT_PAGE
    val ps = pageSize?.takeIf { it >= 1 } ?: DEFAULT_PAGE_SIZE
    val result = contracts.listPage(tenantId, keyword?.takeIf { it.isNotBlank() }, status, p, ps)
    // envelope 四键 page/pageSize/total/items；page/pageSize 回显请求值（CT normalize 比对面）
    return ContractsListContracts200Response(
        items = result.items,
        page = p,
        pageSize = ps,
        total = result.total,
    )
  }

  override suspend fun contractsGetContract(id: String, call: RoutingCall): Contract {
    val claims = requireBearer(call, jwt)
    val contract = contracts.findById(requireTenantId(claims), id)
    return contract ?: throw NotFoundError("contract not found: $id")
  }

  override suspend fun contractsCreateContract(
      request: CreateContractRequest,
      call: RoutingCall,
  ): Contract {
    val claims = requireBearer(call, jwt)
    // 必填 6 项（nextjs route 同语义：缺/空 → 400，message 逐字段点名）
    val missing =
        listOf(
                "contractCode" to request.contractCode,
                "clientUnit" to request.clientUnit,
                "projectName" to request.projectName,
                "constructionUnit" to request.constructionUnit,
                "witnessUnit" to request.witnessUnit,
                "witness" to request.witness,
            )
            .filter { it.second.isBlank() }
            .map { it.first }
    if (missing.isNotEmpty()) {
      throw BadRequestError("${missing.joinToString(" / ")} are required")
    }
    return contracts.create(requireTenantId(claims), request)
  }

  override suspend fun contractsUpdateContract(
      id: String,
      request: UpdateContractRequest,
      call: RoutingCall,
  ): Contract {
    val claims = requireBearer(call, jwt)
    val updated = contracts.update(requireTenantId(claims), id, request)
    return updated ?: throw NotFoundError("contract not found: $id")
  }

  override suspend fun contractsDeleteContract(id: String, call: RoutingCall) {
    val claims = requireBearer(call, jwt)
    if (!contracts.delete(requireTenantId(claims), id)) {
      throw NotFoundError("contract not found: $id")
    }
  }
}
