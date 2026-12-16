package io.xr.lab.impl

import io.xr.lab.entity.ContractsTable
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.UpdateContractRequest
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.singleOrNull
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.r2dbc.ExposedR2dbcException
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.deleteWhere
import org.jetbrains.exposed.v1.r2dbc.insert
import org.jetbrains.exposed.v1.r2dbc.selectAll
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.r2dbc.update

/**
 * Exposed+R2DBC 真实现（exposed-bom 1.5.1 + r2dbc-postgresql，suspendTransaction 协程缝；
 * 仓内既有依赖零新增三方件——exposed-r2dbc 与 exposed-core 同 BOM 同 org）。 全列 text（DB-First 反推，ADR-0046），时间戳
 * ISO-8601 字符串（nextjs NOW() 同形状）。
 */
class ExposedContractRepository(private val db: R2dbcDatabase) : ContractRepository {

  override suspend fun listPage(
      tenantId: String,
      keyword: String?,
      status: ContractStatus?,
      page: Int,
      pageSize: Int,
  ): PageResult<Contract> =
      suspendTransaction(db) {
        val total =
            ContractsTable.selectAll().where { contractsWhere(tenantId, keyword, status) }.count()
        val rows =
            ContractsTable.selectAll()
                .where { contractsWhere(tenantId, keyword, status) }
                .orderBy(
                    ContractsTable.updatedAt to SortOrder.DESC,
                    ContractsTable.contractCode to SortOrder.ASC,
                )
                .limit(pageSize)
                .offset((page - 1).toLong() * pageSize)
                .toList()
        PageResult(rows.map(::toContract), total)
      }

  override suspend fun findById(tenantId: String, id: String): Contract? =
      suspendTransaction(db) {
        ContractsTable.selectAll()
            .where { (ContractsTable.id eq id) and (ContractsTable.tenantId eq tenantId) }
            .limit(1)
            .singleOrNull()
            ?.let(::toContract)
      }

  override suspend fun create(tenantId: String, request: CreateContractRequest): Contract {
    val contract = buildContract(tenantId, request)
    insertContract(contract)
    return contract
  }

  /** id/时间戳由 repo 行物化面生成（UUID 形态）；status 默认 active。 */
  private fun buildContract(tenantId: String, request: CreateContractRequest): Contract {
    val now = Instant.now().toString()
    return Contract(
        id = UUID.randomUUID().toString(),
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
  }

  private suspend fun insertContract(contract: Contract) {
    try {
      suspendTransaction(db) {
        ContractsTable.insert {
          it[id] = contract.id
          it[contractCode] = contract.contractCode
          it[clientUnit] = contract.clientUnit
          it[projectName] = contract.projectName
          it[projectLocation] = contract.projectLocation
          it[constructionUnit] = contract.constructionUnit
          it[inspectionSpecialtyCode] = contract.inspectionSpecialtyCode
          it[buildingUnit] = contract.buildingUnit
          it[supervisorUnit] = contract.supervisorUnit
          it[inspectionPerson] = contract.inspectionPerson
          it[inspectionPhone] = contract.inspectionPhone
          it[witnessUnit] = contract.witnessUnit
          it[witness] = contract.witness
          it[witnessPhone] = contract.witnessPhone
          it[contactPerson] = contract.contactPerson
          it[contactPhone] = contract.contactPhone
          it[entrustedDate] = contract.entrustedDate
          it[status] = contract.status.value
          it[createdAt] = contract.createdAt
          it[updatedAt] = contract.updatedAt
          it[ContractsTable.tenantId] = contract.tenantId
        }
      }
    } catch (err: ExposedR2dbcException) {
      // idx_contracts_tenant_code 唯一索引（同租户 contract_code 撞）→ 400，nextjs 23505 转换同款
      if (err.message?.contains("duplicate key") == true) {
        throw BadRequestError("contract_code duplicated for tenant: ${contract.contractCode}")
      }
      throw err
    }
  }

  override suspend fun update(
      tenantId: String,
      id: String,
      request: UpdateContractRequest,
  ): Contract? =
      suspendTransaction(db) {
        val existing =
            ContractsTable.selectAll()
                .where { (ContractsTable.id eq id) and (ContractsTable.tenantId eq tenantId) }
                .limit(1)
                .singleOrNull()
                ?.let(::toContract)
        if (existing == null) {
          null
        } else {
          val merged = mergeRequest(existing, request)
          ContractsTable.update({
            (ContractsTable.id eq id) and (ContractsTable.tenantId eq tenantId)
          }) {
            it[contractCode] = merged.contractCode
            it[clientUnit] = merged.clientUnit
            it[projectName] = merged.projectName
            it[projectLocation] = merged.projectLocation
            it[constructionUnit] = merged.constructionUnit
            it[inspectionSpecialtyCode] = merged.inspectionSpecialtyCode
            it[buildingUnit] = merged.buildingUnit
            it[supervisorUnit] = merged.supervisorUnit
            it[inspectionPerson] = merged.inspectionPerson
            it[inspectionPhone] = merged.inspectionPhone
            it[witnessUnit] = merged.witnessUnit
            it[witness] = merged.witness
            it[witnessPhone] = merged.witnessPhone
            it[contactPerson] = merged.contactPerson
            it[contactPhone] = merged.contactPhone
            it[entrustedDate] = merged.entrustedDate
            it[status] = merged.status.value
            it[updatedAt] = merged.updatedAt
          }
          merged
        }
      }

  override suspend fun delete(tenantId: String, id: String): Boolean =
      suspendTransaction(db) {
        ContractsTable.deleteWhere {
          (ContractsTable.id eq id) and (ContractsTable.tenantId eq tenantId)
        } > 0
      }

  /** 租户收口 + keyword（contractCode/projectName ilike）+ status 精确过滤。 */
  private fun contractsWhere(
      tenantId: String,
      keyword: String?,
      status: ContractStatus?,
  ): Op<Boolean> {
    var op = ContractsTable.tenantId eq tenantId
    if (!keyword.isNullOrBlank()) {
      val pattern = "%${keyword.trim().lowercase()}%"
      op =
          op and
              ((ContractsTable.contractCode.lowerCase() like pattern) or
                  (ContractsTable.projectName.lowerCase() like pattern))
    }
    if (status != null) op = op and (ContractsTable.status eq status.value)
    return op
  }

  private fun mergeRequest(existing: Contract, request: UpdateContractRequest): Contract =
      existing.copy(
          contractCode = coalesce(request.contractCode, existing.contractCode),
          clientUnit = coalesce(request.clientUnit, existing.clientUnit),
          projectName = coalesce(request.projectName, existing.projectName),
          projectLocation = coalesce(request.projectLocation, existing.projectLocation),
          constructionUnit = coalesce(request.constructionUnit, existing.constructionUnit),
          inspectionSpecialtyCode =
              coalesce(request.inspectionSpecialtyCode, existing.inspectionSpecialtyCode),
          buildingUnit = coalesce(request.buildingUnit, existing.buildingUnit),
          supervisorUnit = coalesce(request.supervisorUnit, existing.supervisorUnit),
          inspectionPerson = coalesce(request.inspectionPerson, existing.inspectionPerson),
          inspectionPhone = coalesce(request.inspectionPhone, existing.inspectionPhone),
          witnessUnit = coalesce(request.witnessUnit, existing.witnessUnit),
          witness = coalesce(request.witness, existing.witness),
          witnessPhone = coalesce(request.witnessPhone, existing.witnessPhone),
          contactPerson = coalesce(request.contactPerson, existing.contactPerson),
          contactPhone = coalesce(request.contactPhone, existing.contactPhone),
          entrustedDate = coalesce(request.entrustedDate, existing.entrustedDate),
          status = coalesce(request.status, existing.status),
          updatedAt = Instant.now().toString(),
      )

  /** PATCH 合并原语（`?:` 的命名形态）——全字段镜像 nextjs oracle merge 语义。 */
  private fun <T> coalesce(requested: T?, current: T): T = requested ?: current

  private fun toContract(row: ResultRow): Contract =
      Contract(
          id = row[ContractsTable.id],
          tenantId = row[ContractsTable.tenantId],
          contractCode = row[ContractsTable.contractCode],
          clientUnit = row[ContractsTable.clientUnit],
          projectName = row[ContractsTable.projectName],
          constructionUnit = row[ContractsTable.constructionUnit],
          witnessUnit = row[ContractsTable.witnessUnit],
          witness = row[ContractsTable.witness],
          status = ContractStatus.fromValue(row[ContractsTable.status]),
          createdAt = row[ContractsTable.createdAt],
          updatedAt = row[ContractsTable.updatedAt],
          projectLocation = row[ContractsTable.projectLocation],
          inspectionSpecialtyCode = row[ContractsTable.inspectionSpecialtyCode],
          buildingUnit = row[ContractsTable.buildingUnit],
          supervisorUnit = row[ContractsTable.supervisorUnit],
          inspectionPerson = row[ContractsTable.inspectionPerson],
          inspectionPhone = row[ContractsTable.inspectionPhone],
          witnessPhone = row[ContractsTable.witnessPhone],
          contactPerson = row[ContractsTable.contactPerson],
          contactPhone = row[ContractsTable.contactPhone],
          entrustedDate = row[ContractsTable.entrustedDate],
      )
}
