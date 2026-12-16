package io.xr.lab.impl

import io.xr.lab.entity.ContractsTable
import io.xr.lab.entity.SampleReceiptsTable
import io.xr.lab.entity.SamplesTable
import io.xr.lab.entity.TestRecordsTable
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.CreateSampleReceiptRequest
import io.xr.lab.shared.models.CreateSampleRequest
import io.xr.lab.shared.models.CreateTestRecordRequest
import io.xr.lab.shared.models.FlowAction
import io.xr.lab.shared.models.FlowActionResult
import io.xr.lab.shared.models.FlowHistoryEntry
import io.xr.lab.shared.models.FlowStatus
import io.xr.lab.shared.models.ReceiptResult
import io.xr.lab.shared.models.RetestMode
import io.xr.lab.shared.models.Sample
import io.xr.lab.shared.models.SampleReceipt
import io.xr.lab.shared.models.TestRecord
import io.xr.lab.shared.models.UpdateContractRequest
import io.xr.lab.shared.models.UpdateSampleReceiptRequest
import io.xr.lab.shared.models.UpdateSampleRequest
import io.xr.lab.shared.models.UpdateTestRecordRequest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.flow.singleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.QueryBuilder
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.r2dbc.ExposedR2dbcException
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.deleteWhere
import org.jetbrains.exposed.v1.r2dbc.insert
import org.jetbrains.exposed.v1.r2dbc.selectAll
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.r2dbc.update

/**
 * timestamptz 列 ↔ DTO ISO-8601 字符串转换缝（DB-First 重推后 created_at/updated_at 为
 * timestampWithTimeZone——Entity 列类型 java.time.OffsetDateTime，exposed-kotlin-datetime
 * KotlinOffsetDateTimeColumnType 实证；DTO 面 JSON 仍是 ISO 字符串，nextjs NOW() 同形状）。
 */
private object Timestamps {
  fun parse(iso: String): OffsetDateTime = OffsetDateTime.parse(iso)

  fun text(value: OffsetDateTime): String = value.toString()
}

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
          it[createdAt] = Timestamps.parse(contract.createdAt)
          it[updatedAt] = Timestamps.parse(contract.updatedAt)
          it[ContractsTable.tenantId] = contract.tenantId
        }
      }
    } catch (err: ExposedR2dbcException) {
      // idx_contracts_tenant_code 唯一索引（同租户 contract_code 撞）→ 400，nextjs 23505 转换同款；
      // 判定优先 sqlState（Task 2 review 携入：message.contains 脆弱，sqlState 正典 + message 兜底）
      if (err.sqlState == "23505" || err.message?.contains("duplicate key") == true) {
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
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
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
          createdAt = Timestamps.text(row[ContractsTable.createdAt]),
          updatedAt = Timestamps.text(row[ContractsTable.updatedAt]),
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

/** ext Map<String,String> ↔ samples.ext jsonb 互转（DTO 面字符串原值，jsonb 面字符串 JSON）。 */
private fun extToJson(ext: Map<String, String>): JsonElement = buildJsonObject {
  ext.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
}

private fun jsonToExt(element: JsonElement): Map<String, String> =
    when (element) {
      is JsonObject ->
          element.entries.associate { (key, value) ->
            // JsonPrimitive.toString() 是带引号的序列化形（"B1"）——字符串值必须取 content 原值，
            // 否则 ext 读回全值带引号（round-trip 不等，Task 3 修正）
            key to ((value as? JsonPrimitive)?.content ?: value.toString())
          }
      else -> emptyMap()
    }

/**
 * samples 域真实现（M03.F03.I01-I05 + M03.F01.I07 ext 整体替换；域切片批 Task 2）。 排序 id ASC（nextjs listSamplesDb
 * 同款）； idx_samples_tenant_code 唯一索引（同租户 sample_code 撞）→ 400。
 */
class ExposedSampleRepository(private val db: R2dbcDatabase) : SampleRepository {

  override suspend fun listPage(
      tenantId: String,
      receiptId: String?,
      keyword: String?,
      page: Int,
      pageSize: Int,
  ): PageResult<Sample> =
      suspendTransaction(db) {
        val total =
            SamplesTable.selectAll().where { samplesWhere(tenantId, receiptId, keyword) }.count()
        val rows =
            SamplesTable.selectAll()
                .where { samplesWhere(tenantId, receiptId, keyword) }
                .orderBy(SamplesTable.id to SortOrder.ASC)
                .limit(pageSize)
                .offset((page - 1).toLong() * pageSize)
                .toList()
        PageResult(rows.map(::toSample), total)
      }

  override suspend fun findById(tenantId: String, id: String): Sample? =
      suspendTransaction(db) {
        SamplesTable.selectAll()
            .where { (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId) }
            .limit(1)
            .singleOrNull()
            ?.let(::toSample)
      }

  override suspend fun create(tenantId: String, request: CreateSampleRequest): Sample {
    val sample = buildSample(tenantId, request)
    insertSample(sample)
    return sample
  }

  /** id/时间戳由 repo 行物化面生成（UUID 形态）；ext 默认 {}（M03.F03.I03 行说明）。 */
  private fun buildSample(tenantId: String, request: CreateSampleRequest): Sample {
    val now = Instant.now().toString()
    return Sample(
        id = UUID.randomUUID().toString(),
        tenantId = tenantId,
        receiptId = request.receiptId,
        sampleCode = request.sampleCode,
        ext = request.ext ?: emptyMap(),
        createdAt = now,
        updatedAt = now,
        sampleName = request.sampleName,
        model = request.model,
        specification = request.specification,
        grade = request.grade,
        brand = request.brand,
        manufacturer = request.manufacturer,
        structuralPart = request.structuralPart,
        representQuantity = request.representQuantity,
        sampleQuantity = request.sampleQuantity,
        batchNumber = request.batchNumber,
        supplyUnit = request.supplyUnit,
        arrivalDate = request.arrivalDate,
        samplingDate = request.samplingDate,
        remark = request.remark,
    )
  }

  private suspend fun insertSample(sample: Sample) {
    try {
      suspendTransaction(db) {
        SamplesTable.insert {
          it[id] = sample.id
          it[receiptId] = sample.receiptId
          it[sampleCode] = sample.sampleCode
          it[sampleName] = sample.sampleName
          it[model] = sample.model
          it[specification] = sample.specification
          it[grade] = sample.grade
          it[brand] = sample.brand
          it[manufacturer] = sample.manufacturer
          it[structuralPart] = sample.structuralPart
          it[representQuantity] = sample.representQuantity
          it[sampleQuantity] = sample.sampleQuantity
          it[batchNumber] = sample.batchNumber
          it[supplyUnit] = sample.supplyUnit
          it[arrivalDate] = sample.arrivalDate
          it[samplingDate] = sample.samplingDate
          it[ext] = extToJson(sample.ext)
          it[remark] = sample.remark
          it[createdAt] = Timestamps.parse(sample.createdAt)
          it[updatedAt] = Timestamps.parse(sample.updatedAt)
          it[SamplesTable.tenantId] = sample.tenantId
        }
      }
    } catch (err: ExposedR2dbcException) {
      // idx_samples_tenant_code 唯一索引（同租户 sample_code 撞）→ 400，nextjs 23505 转换同款
      if (err.sqlState == "23505" || err.message?.contains("duplicate key") == true) {
        throw BadRequestError("sample_code duplicated for tenant: ${sample.sampleCode}")
      }
      throw err
    }
  }

  override suspend fun update(
      tenantId: String,
      id: String,
      request: UpdateSampleRequest,
  ): Sample? =
      suspendTransaction(db) {
        val existing =
            SamplesTable.selectAll()
                .where { (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId) }
                .limit(1)
                .singleOrNull()
                ?.let(::toSample)
        if (existing == null) {
          null
        } else {
          val merged = mergeRequest(existing, request)
          SamplesTable.update({ (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId) }) {
            it[receiptId] = merged.receiptId
            it[sampleCode] = merged.sampleCode
            it[sampleName] = merged.sampleName
            it[model] = merged.model
            it[specification] = merged.specification
            it[grade] = merged.grade
            it[brand] = merged.brand
            it[manufacturer] = merged.manufacturer
            it[structuralPart] = merged.structuralPart
            it[representQuantity] = merged.representQuantity
            it[sampleQuantity] = merged.sampleQuantity
            it[batchNumber] = merged.batchNumber
            it[supplyUnit] = merged.supplyUnit
            it[arrivalDate] = merged.arrivalDate
            it[samplingDate] = merged.samplingDate
            it[ext] = extToJson(merged.ext)
            it[remark] = merged.remark
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  override suspend fun updateExt(tenantId: String, id: String, ext: Map<String, String>): Sample? =
      suspendTransaction(db) {
        val existing =
            SamplesTable.selectAll()
                .where { (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId) }
                .limit(1)
                .singleOrNull()
                ?.let(::toSample)
        if (existing == null) {
          null
        } else {
          // PUT 语义：整体替换，非合并（UpdateSampleExtRequest KDoc 钉）
          val merged = existing.copy(ext = ext, updatedAt = Instant.now().toString())
          SamplesTable.update({ (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId) }) {
            // 参数名 ext 遮蔽列引用，须全限定
            it[SamplesTable.ext] = extToJson(merged.ext)
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  override suspend fun delete(tenantId: String, id: String): Boolean =
      suspendTransaction(db) {
        SamplesTable.deleteWhere {
          (SamplesTable.id eq id) and (SamplesTable.tenantId eq tenantId)
        } > 0
      }

  /** 租户收口 + receiptId 精确 + keyword（sampleCode/sampleName ilike）过滤。 */
  private fun samplesWhere(
      tenantId: String,
      receiptId: String?,
      keyword: String?,
  ): Op<Boolean> {
    var op = SamplesTable.tenantId eq tenantId
    if (!receiptId.isNullOrBlank()) op = op and (SamplesTable.receiptId eq receiptId)
    if (!keyword.isNullOrBlank()) {
      val pattern = "%${keyword.trim().lowercase()}%"
      op =
          op and
              ((SamplesTable.sampleCode.lowerCase() like pattern) or
                  (SamplesTable.sampleName.lowerCase() like pattern))
    }
    return op
  }

  private fun mergeRequest(existing: Sample, request: UpdateSampleRequest): Sample =
      existing.copy(
          receiptId = coalesce(request.receiptId, existing.receiptId),
          sampleCode = coalesce(request.sampleCode, existing.sampleCode),
          sampleName = coalesce(request.sampleName, existing.sampleName),
          model = coalesce(request.model, existing.model),
          specification = coalesce(request.specification, existing.specification),
          grade = coalesce(request.grade, existing.grade),
          brand = coalesce(request.brand, existing.brand),
          manufacturer = coalesce(request.manufacturer, existing.manufacturer),
          structuralPart = coalesce(request.structuralPart, existing.structuralPart),
          representQuantity = coalesce(request.representQuantity, existing.representQuantity),
          sampleQuantity = coalesce(request.sampleQuantity, existing.sampleQuantity),
          batchNumber = coalesce(request.batchNumber, existing.batchNumber),
          supplyUnit = coalesce(request.supplyUnit, existing.supplyUnit),
          arrivalDate = coalesce(request.arrivalDate, existing.arrivalDate),
          samplingDate = coalesce(request.samplingDate, existing.samplingDate),
          ext = coalesce(request.ext, existing.ext),
          remark = coalesce(request.remark, existing.remark),
          updatedAt = Instant.now().toString(),
      )

  /** PATCH 合并原语（`?:` 的命名形态）——全字段镜像 nextjs oracle merge 语义。 */
  private fun <T> coalesce(requested: T?, current: T): T = requested ?: current

  private fun toSample(row: ResultRow): Sample =
      Sample(
          id = row[SamplesTable.id],
          tenantId = row[SamplesTable.tenantId],
          receiptId = row[SamplesTable.receiptId],
          sampleCode = row[SamplesTable.sampleCode],
          ext = jsonToExt(row[SamplesTable.ext]),
          createdAt = Timestamps.text(row[SamplesTable.createdAt]),
          updatedAt = Timestamps.text(row[SamplesTable.updatedAt]),
          sampleName = row[SamplesTable.sampleName],
          model = row[SamplesTable.model],
          specification = row[SamplesTable.specification],
          grade = row[SamplesTable.grade],
          brand = row[SamplesTable.brand],
          manufacturer = row[SamplesTable.manufacturer],
          structuralPart = row[SamplesTable.structuralPart],
          representQuantity = row[SamplesTable.representQuantity],
          sampleQuantity = row[SamplesTable.sampleQuantity],
          batchNumber = row[SamplesTable.batchNumber],
          supplyUnit = row[SamplesTable.supplyUnit],
          arrivalDate = row[SamplesTable.arrivalDate],
          samplingDate = row[SamplesTable.samplingDate],
          remark = row[SamplesTable.remark],
      )
}

/**
 * test-records 域真实现（M03.F03.I06-I11；域切片批 Task 2）。 排序 id ASC（nextjs listTestRecordsDb 同款）； ext jsonb
 * 直通（Map<String, JsonElement> ↔ JsonObject，ADR-0056 动态表单采集原值）。
 */
class ExposedTestRecordRepository(private val db: R2dbcDatabase) : TestRecordRepository {

  override suspend fun listPage(
      tenantId: String,
      sampleId: String?,
      parameterCode: String?,
      page: Int,
      pageSize: Int,
  ): PageResult<TestRecord> =
      suspendTransaction(db) {
        val total =
            TestRecordsTable.selectAll()
                .where { testRecordsWhere(tenantId, sampleId, parameterCode) }
                .count()
        val rows =
            TestRecordsTable.selectAll()
                .where { testRecordsWhere(tenantId, sampleId, parameterCode) }
                .orderBy(TestRecordsTable.id to SortOrder.ASC)
                .limit(pageSize)
                .offset((page - 1).toLong() * pageSize)
                .toList()
        PageResult(rows.map(::toTestRecord), total)
      }

  override suspend fun findById(tenantId: String, id: String): TestRecord? =
      suspendTransaction(db) {
        TestRecordsTable.selectAll()
            .where { (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId) }
            .limit(1)
            .singleOrNull()
            ?.let(::toTestRecord)
      }

  override suspend fun create(tenantId: String, request: CreateTestRecordRequest): TestRecord {
    val record = buildTestRecord(tenantId, request)
    suspendTransaction(db) {
      TestRecordsTable.insert {
        it[id] = record.id
        it[sampleId] = record.sampleId
        it[parameterCode] = record.parameterCode
        it[standardCode] = record.standardCode
        it[requirement] = record.requirement
        it[result] = record.result
        it[verdict] = record.verdict
        it[ext] = JsonObject(record.ext)
        it[createdAt] = Timestamps.parse(record.createdAt)
        it[updatedAt] = Timestamps.parse(record.updatedAt)
        it[TestRecordsTable.tenantId] = record.tenantId
      }
    }
    return record
  }

  /** id/时间戳由 repo 行物化面生成（UUID 形态）；ext 缺省 {}（ADR-0056）。 */
  private fun buildTestRecord(tenantId: String, request: CreateTestRecordRequest): TestRecord {
    val now = Instant.now().toString()
    return TestRecord(
        id = UUID.randomUUID().toString(),
        tenantId = tenantId,
        sampleId = request.sampleId,
        parameterCode = request.parameterCode,
        ext = request.ext ?: emptyMap(),
        requirement = request.requirement,
        result = request.result,
        createdAt = now,
        updatedAt = now,
        standardCode = request.standardCode,
        verdict = request.verdict,
    )
  }

  override suspend fun update(
      tenantId: String,
      id: String,
      request: UpdateTestRecordRequest,
  ): TestRecord? =
      suspendTransaction(db) {
        val existing =
            TestRecordsTable.selectAll()
                .where { (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId) }
                .limit(1)
                .singleOrNull()
                ?.let(::toTestRecord)
        if (existing == null) {
          null
        } else {
          val merged = mergeRequest(existing, request)
          TestRecordsTable.update({
            (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId)
          }) {
            it[sampleId] = merged.sampleId
            it[parameterCode] = merged.parameterCode
            it[standardCode] = merged.standardCode
            it[ext] = JsonObject(merged.ext)
            it[requirement] = merged.requirement
            it[result] = merged.result
            it[verdict] = merged.verdict
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  override suspend fun setVerdict(tenantId: String, id: String, verdict: String): TestRecord? =
      suspendTransaction(db) {
        val existing =
            TestRecordsTable.selectAll()
                .where { (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId) }
                .limit(1)
                .singleOrNull()
                ?.let(::toTestRecord)
        if (existing == null) {
          null
        } else {
          val merged = existing.copy(verdict = verdict, updatedAt = Instant.now().toString())
          TestRecordsTable.update({
            (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId)
          }) {
            // 参数名 verdict 遮蔽列引用，须全限定
            it[TestRecordsTable.verdict] = merged.verdict
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  override suspend fun delete(tenantId: String, id: String): Boolean =
      suspendTransaction(db) {
        TestRecordsTable.deleteWhere {
          (TestRecordsTable.id eq id) and (TestRecordsTable.tenantId eq tenantId)
        } > 0
      }

  /** 租户收口 + sampleId/parameterCode 精确过滤。 */
  private fun testRecordsWhere(
      tenantId: String,
      sampleId: String?,
      parameterCode: String?,
  ): Op<Boolean> {
    var op = TestRecordsTable.tenantId eq tenantId
    if (!sampleId.isNullOrBlank()) op = op and (TestRecordsTable.sampleId eq sampleId)
    if (!parameterCode.isNullOrBlank())
        op = op and (TestRecordsTable.parameterCode eq parameterCode)
    return op
  }

  private fun mergeRequest(existing: TestRecord, request: UpdateTestRecordRequest): TestRecord =
      existing.copy(
          sampleId = coalesce(request.sampleId, existing.sampleId),
          parameterCode = coalesce(request.parameterCode, existing.parameterCode),
          standardCode = coalesce(request.standardCode, existing.standardCode),
          ext = coalesce(request.ext, existing.ext),
          requirement = coalesce(request.requirement, existing.requirement),
          result = coalesce(request.result, existing.result),
          verdict = coalesce(request.verdict, existing.verdict),
          updatedAt = Instant.now().toString(),
      )

  /** PATCH 合并原语（`?:` 的命名形态）——全字段镜像 nextjs oracle merge 语义。 */
  private fun <T> coalesce(requested: T?, current: T): T = requested ?: current

  private fun toTestRecord(row: ResultRow): TestRecord =
      TestRecord(
          id = row[TestRecordsTable.id],
          tenantId = row[TestRecordsTable.tenantId],
          sampleId = row[TestRecordsTable.sampleId],
          parameterCode = row[TestRecordsTable.parameterCode],
          ext = (row[TestRecordsTable.ext] as? JsonObject) ?: JsonObject(emptyMap()),
          requirement = row[TestRecordsTable.requirement],
          result = row[TestRecordsTable.result],
          createdAt = Timestamps.text(row[TestRecordsTable.createdAt]),
          updatedAt = Timestamps.text(row[TestRecordsTable.updatedAt]),
          standardCode = row[TestRecordsTable.standardCode],
          verdict = row[TestRecordsTable.verdict],
      )
}

/**
 * jsonb string 数组（judgment_basis/testing_basis/test_parameters）↔ List<String>。 null 列保持 null、
 * 空数组保持空列表（nextjs jsonb 直通同形）。
 */
private fun stringListFromJson(element: JsonElement?): List<String>? =
    (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }

private fun stringListToJson(values: List<String>?): JsonElement? = values?.let { list ->
  buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
}

/** flow_history jsonb ↔ List<FlowHistoryEntry>（action/from/to 枚举值域 DB CHECK 兜底，条目不全 fail-fast）。 */
private fun historyFromJson(element: JsonElement): List<FlowHistoryEntry> =
    (element as? JsonArray)?.mapNotNull { entry ->
      val obj = entry as? JsonObject ?: return@mapNotNull null
      fun str(key: String): String = (obj[key] as? JsonPrimitive)?.content ?: ""
      FlowHistoryEntry(
          action = FlowAction.fromValue(str("action")),
          from = FlowStatus.fromValue(str("from")),
          to = FlowStatus.fromValue(str("to")),
          operator = str("operator"),
          at = str("at"),
          reason = (obj["reason"] as? JsonPrimitive)?.content,
      )
    } ?: emptyList()

private fun historyToJson(entries: List<FlowHistoryEntry>): JsonElement = buildJsonArray {
  entries.forEach { entry ->
    add(
        buildJsonObject {
          put("action", JsonPrimitive(entry.action.value))
          put("from", JsonPrimitive(entry.from.value))
          put("to", JsonPrimitive(entry.to.value))
          put("operator", JsonPrimitive(entry.operator))
          put("at", JsonPrimitive(entry.at))
          entry.reason?.let { put("reason", JsonPrimitive(it)) }
        },
    )
  }
}

/** 裸 SQL 布尔谓词（jsonb_array_length / jsonb_array_elements exists 族——Exposed 无 jsonb 函数映射）。 */
private class RawSqlPredicate(private val sql: String) : Op<Boolean>() {
  override fun toQueryBuilder(queryBuilder: QueryBuilder) {
    queryBuilder.append(sql)
  }
}

/** 全限定列名（WHERE 裸 SQL 内引用；无参数拼接，值面全是 enum/常量字面量）。 */
private fun qualified(column: Column<*>): String =
    "${column.table.tableName}.${column.nameInDatabaseCase()}"

/**
 * receipts 域真实现（M03.F01.I01-I08 + M03.F02.I01/I05 + M03.F03.I12 + M03.F05-F08 act 收敛行；域切片批 Task 3）。
 * 排序 commissionDate DESC, commissionCode ASC（家族约定，同日期平局防堆序漂移，nextjs oracle 同款）；
 * idx_receipts_tenant_commission 唯一索引（同租户 commission_code 撞）→ 400、contract/category FK（23503）→ 400；
 * act 状态机语义在 ReceiptFlow.kt 纯函数单源（oracle actForStageDb 逐条镜像）。
 */
class ExposedReceiptRepository(private val db: R2dbcDatabase) : ReceiptRepository {

  override suspend fun listPage(
      tenantId: String,
      contractId: String?,
      flowStatus: FlowStatus?,
      filter: String?,
      keyword: String?,
      page: Int,
      pageSize: Int,
  ): PageResult<SampleReceipt> =
      suspendTransaction(db) {
        val total =
            SampleReceiptsTable.selectAll()
                .where { receiptsWhere(tenantId, contractId, flowStatus, filter, keyword) }
                .count()
        val rows =
            SampleReceiptsTable.selectAll()
                .where { receiptsWhere(tenantId, contractId, flowStatus, filter, keyword) }
                .orderBy(
                    SampleReceiptsTable.commissionDate to SortOrder.DESC,
                    SampleReceiptsTable.commissionCode to SortOrder.ASC,
                )
                .limit(pageSize)
                .offset((page - 1).toLong() * pageSize)
                .toList()
        PageResult(rows.map(::toReceipt), total)
      }

  override suspend fun findById(tenantId: String, id: String): SampleReceipt? =
      suspendTransaction(db) {
        SampleReceiptsTable.selectAll()
            .where { (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId) }
            .limit(1)
            .singleOrNull()
            ?.let(::toReceipt)
      }

  override suspend fun create(
      tenantId: String,
      request: CreateSampleReceiptRequest,
  ): SampleReceipt {
    val receipt = buildReceipt(tenantId, request)
    insertReceipt(receipt)
    return receipt
  }

  /**
   * id/时间戳由 repo 行物化面生成（UUID 形态）；flowStatus=receiving 起步 + flowHistory=[] + ext={} + retestMode 缺省
   * none。
   */
  private fun buildReceipt(tenantId: String, request: CreateSampleReceiptRequest): SampleReceipt {
    val now = Instant.now().toString()
    return SampleReceipt(
        id = UUID.randomUUID().toString(),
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
        retestMode = request.retestMode ?: RetestMode.none,
        remark = request.remark,
        judgmentBasis = request.judgmentBasis,
        testingBasis = request.testingBasis,
        testParameters = request.testParameters,
    )
  }

  // SQLSTATE 映射面（23503 FK / 23505 撞键 / rethrow）三出口是错误转换形状本身，合并会吃掉可读的逐码分支（Task 2 正典延续）
  @Suppress("ThrowsCount")
  private suspend fun insertReceipt(receipt: SampleReceipt) {
    try {
      suspendTransaction(db) {
        SampleReceiptsTable.insert {
          it[SampleReceiptsTable.id] = receipt.id
          it[contractId] = receipt.contractId
          it[commissionCode] = receipt.commissionCode
          it[commissionDate] = receipt.commissionDate
          it[commissionRegisterCode] = receipt.commissionRegisterCode
          it[commissionRegisterDate] = receipt.commissionRegisterDate
          it[categoryCode] = receipt.categoryCode
          it[projectName] = receipt.projectName
          it[clientUnit] = receipt.clientUnit
          it[buildingUnit] = receipt.buildingUnit
          it[supervisorUnit] = receipt.supervisorUnit
          it[constructionUnit] = receipt.constructionUnit
          it[witnessUnit] = receipt.witnessUnit
          it[samplingLocation] = receipt.samplingLocation
          it[witness] = receipt.witness
          it[witnessPhone] = receipt.witnessPhone
          it[inspector] = receipt.inspector
          it[inspectorPhone] = receipt.inspectorPhone
          it[receivedBy] = receipt.receivedBy
          it[sampleSource] = receipt.sampleSource
          it[testCategory] = receipt.testCategory
          it[testEnvironment] = receipt.testEnvironment
          it[mainEquipment] = receipt.mainEquipment
          it[testOperator] = receipt.testOperator
          it[testStartDate] = receipt.testStartDate
          it[testEndDate] = receipt.testEndDate
          it[originalRecordNo] = receipt.originalRecordNo
          // 参数名 retestMode 遮蔽列引用，须全限定（Task 2 samples 同款）
          it[SampleReceiptsTable.retestMode] = receipt.retestMode?.value ?: "none"
          it[remark] = receipt.remark
          it[judgmentBasis] = stringListToJson(receipt.judgmentBasis)
          it[testingBasis] = stringListToJson(receipt.testingBasis)
          it[testParameters] = stringListToJson(receipt.testParameters)
          it[SampleReceiptsTable.ext] = JsonObject(emptyMap())
          it[flowStatus] = receipt.flowStatus.value
          it[flowHistory] = historyToJson(receipt.flowHistory)
          it[SampleReceiptsTable.lastSubmittedBy] = null
          it[createdAt] = Timestamps.parse(receipt.createdAt)
          it[updatedAt] = Timestamps.parse(receipt.updatedAt)
          it[SampleReceiptsTable.tenantId] = receipt.tenantId
        }
      }
    } catch (err: ExposedR2dbcException) {
      // 判定优先 sqlState（Task 2 review 正典：sqlState + message 兜底）
      if (err.sqlState == "23503" || err.message?.contains("violates foreign key") == true) {
        // nextjs oracle：contract/category FK 23503 → 400 契约面（CONTRACT_NOT_FOUND），不是 500
        throw BadRequestError("contractId 不存在")
      }
      if (err.sqlState == "23505" || err.message?.contains("duplicate key") == true) {
        throw BadRequestError("commission_code duplicated for tenant: ${receipt.commissionCode}")
      }
      throw err
    }
  }

  override suspend fun update(
      tenantId: String,
      id: String,
      request: UpdateSampleReceiptRequest,
  ): SampleReceipt? =
      suspendTransaction(db) {
        val existing =
            SampleReceiptsTable.selectAll()
                .where {
                  (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
                }
                .limit(1)
                .singleOrNull()
                ?.let(::toReceipt)
        if (existing == null) {
          null
        } else {
          val merged = mergeRequest(existing, request)
          SampleReceiptsTable.update({
            (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
          }) {
            it[contractId] = merged.contractId
            it[commissionCode] = merged.commissionCode
            it[commissionDate] = merged.commissionDate
            it[commissionRegisterCode] = merged.commissionRegisterCode
            it[commissionRegisterDate] = merged.commissionRegisterDate
            it[categoryCode] = merged.categoryCode
            it[projectName] = merged.projectName
            it[clientUnit] = merged.clientUnit
            it[buildingUnit] = merged.buildingUnit
            it[supervisorUnit] = merged.supervisorUnit
            it[constructionUnit] = merged.constructionUnit
            it[witnessUnit] = merged.witnessUnit
            it[samplingLocation] = merged.samplingLocation
            it[witness] = merged.witness
            it[witnessPhone] = merged.witnessPhone
            it[inspector] = merged.inspector
            it[inspectorPhone] = merged.inspectorPhone
            it[receivedBy] = merged.receivedBy
            it[sampleSource] = merged.sampleSource
            it[testCategory] = merged.testCategory
            it[testEnvironment] = merged.testEnvironment
            it[mainEquipment] = merged.mainEquipment
            it[testOperator] = merged.testOperator
            it[testStartDate] = merged.testStartDate
            it[testEndDate] = merged.testEndDate
            it[originalRecordNo] = merged.originalRecordNo
            it[SampleReceiptsTable.retestMode] = merged.retestMode?.value ?: "none"
            it[remark] = merged.remark
            it[judgmentBasis] = stringListToJson(merged.judgmentBasis)
            it[testingBasis] = stringListToJson(merged.testingBasis)
            it[testParameters] = stringListToJson(merged.testParameters)
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  override suspend fun setTask(
      tenantId: String,
      id: String,
      assigneeId: String?,
      assigneeName: String?,
      plannedTestDate: String?,
  ): SampleReceipt? =
      suspendTransaction(db) {
        val existing =
            SampleReceiptsTable.selectAll()
                .where {
                  (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
                }
                .limit(1)
                .singleOrNull()
                ?.let(::toReceipt)
        if (existing == null) {
          null
        } else {
          val merged =
              existing.copy(
                  assigneeId = assigneeId,
                  assigneeName = assigneeName,
                  plannedTestDate = plannedTestDate,
                  updatedAt = Instant.now().toString(),
              )
          SampleReceiptsTable.update({
            (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
          }) {
            // 参数名 assigneeId/assigneeName/plannedTestDate 遮蔽列引用，须全限定
            it[SampleReceiptsTable.assigneeId] = merged.assigneeId
            it[SampleReceiptsTable.assigneeName] = merged.assigneeName
            it[SampleReceiptsTable.plannedTestDate] = merged.plannedTestDate
            it[updatedAt] = Timestamps.parse(merged.updatedAt)
          }
          merged
        }
      }

  /**
   * 7 阶段全 act（stage-guard）：ids 逐单独立事务（oracle「单条失败不拖垮整批」）；not found/stage mismatch/invalid
   * transition 都返回 ok:false，不抛异常不 404（CT receipts-act 形状：2xx 裸数组）。
   */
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
      suspendTransaction(db) {
        val existing =
            SampleReceiptsTable.selectAll()
                .where {
                  (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
                }
                .limit(1)
                .singleOrNull()
                ?.let(::toReceipt)
        when {
          existing == null ->
              FlowActionResult(id = id, ok = false, message = "Receipt not found: $id")
          existing.flowStatus != required ->
              FlowActionResult(
                  id = id,
                  ok = false,
                  message =
                      "Stage mismatch: requires ${required.value} but is ${existing.flowStatus.value}",
              )
          else -> {
            val to = receiptTransitionTo(required, existing.flowStatus, action)
            if (to == null) {
              FlowActionResult(
                  id = id,
                  ok = false,
                  message =
                      "Invalid transition from ${existing.flowStatus.value} with ${action.value}",
              )
            } else {
              val merged =
                  applyFlowAction(
                      existing,
                      action,
                      to,
                      operator,
                      reason
                          ?: if (required == FlowStatus.archived) ARCHIVED_AUDIT_REASON else null,
                      Instant.now().toString(),
                  )
              SampleReceiptsTable.update({
                (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
              }) {
                it[flowStatus] = merged.flowStatus.value
                it[flowHistory] = historyToJson(merged.flowHistory)
                it[SampleReceiptsTable.lastSubmittedBy] = merged.lastSubmittedBy
                it[issuedAt] = merged.issuedAt?.let(Timestamps::parse)
                it[updatedAt] = Timestamps.parse(merged.updatedAt)
              }
              FlowActionResult(id = id, ok = true, flowStatus = to)
            }
          }
        }
      }
    }
  }

  override suspend fun historyOf(tenantId: String, id: String): List<FlowHistoryEntry>? =
      findById(tenantId, id)?.flowHistory

  override suspend fun delete(tenantId: String, id: String): Boolean =
      suspendTransaction(db) {
        SampleReceiptsTable.deleteWhere {
          (SampleReceiptsTable.id eq id) and (SampleReceiptsTable.tenantId eq tenantId)
        } > 0
      }

  /**
   * 租户收口 + contractId/flowStatus 精确 + filter 三态（oracle listReceiptsDb 逐条镜像）+ keyword
   * （commissionCode/reportCode/receivedBy ilike）。
   */
  private fun receiptsWhere(
      tenantId: String,
      contractId: String?,
      flowStatus: FlowStatus?,
      filter: String?,
      keyword: String?,
  ): Op<Boolean> {
    var op: Op<Boolean> = SampleReceiptsTable.tenantId eq tenantId
    if (!contractId.isNullOrBlank()) op = op and (SampleReceiptsTable.contractId eq contractId)
    when (filter?.takeIf { it.isNotBlank() }) {
      // not_yet = 停在本环节待提交（无 flowStatus 时 = 无流转记录的新单）
      "not_yet" ->
          op =
              op and
                  (flowStatus?.let { SampleReceiptsTable.flowStatus eq it.value }
                      ?: rawPredicate(
                          "jsonb_array_length(${qualified(SampleReceiptsTable.flowHistory)}) = 0",
                      ))
      // submitted = 已从本环节 submit 至下一环节（history 有 submit from 本环节且当前不在本环节）；
      // 无 flowStatus 时 = 有流转记录且记录了提交人（last_submitted_by 收紧锁，5.69）
      "submitted" ->
          op =
              op and
                  (flowStatus?.let {
                    (SampleReceiptsTable.flowStatus neq it.value) and
                        rawPredicate(
                            "exists (select 1 from jsonb_array_elements(" +
                                "${qualified(SampleReceiptsTable.flowHistory)}) h " +
                                "where h->>'action' = 'submit' and h->>'from' = '${it.value}')",
                        )
                  }
                      ?: rawPredicate(
                          "jsonb_array_length(${qualified(SampleReceiptsTable.flowHistory)}) > 0 and " +
                              "${qualified(SampleReceiptsTable.lastSubmittedBy)} is not null",
                      ))
      else ->
          if (flowStatus != null) op = op and (SampleReceiptsTable.flowStatus eq flowStatus.value)
    }
    if (!keyword.isNullOrBlank()) {
      val pattern = "%${keyword.trim().lowercase()}%"
      op =
          op and
              ((SampleReceiptsTable.commissionCode.lowerCase() like pattern) or
                  (SampleReceiptsTable.reportCode.lowerCase() like pattern) or
                  (SampleReceiptsTable.receivedBy.lowerCase() like pattern))
    }
    return op
  }

  private fun rawPredicate(sql: String): Op<Boolean> = RawSqlPredicate(sql)

  private fun mergeRequest(
      existing: SampleReceipt,
      request: UpdateSampleReceiptRequest,
  ): SampleReceipt =
      existing.copy(
          contractId = coalesce(request.contractId, existing.contractId),
          commissionCode = coalesce(request.commissionCode, existing.commissionCode),
          commissionDate = coalesce(request.commissionDate, existing.commissionDate),
          commissionRegisterCode =
              coalesce(request.commissionRegisterCode, existing.commissionRegisterCode),
          commissionRegisterDate =
              coalesce(request.commissionRegisterDate, existing.commissionRegisterDate),
          categoryCode = coalesce(request.categoryCode, existing.categoryCode),
          projectName = coalesce(request.projectName, existing.projectName),
          clientUnit = coalesce(request.clientUnit, existing.clientUnit),
          buildingUnit = coalesce(request.buildingUnit, existing.buildingUnit),
          supervisorUnit = coalesce(request.supervisorUnit, existing.supervisorUnit),
          constructionUnit = coalesce(request.constructionUnit, existing.constructionUnit),
          witnessUnit = coalesce(request.witnessUnit, existing.witnessUnit),
          samplingLocation = coalesce(request.samplingLocation, existing.samplingLocation),
          witness = coalesce(request.witness, existing.witness),
          witnessPhone = coalesce(request.witnessPhone, existing.witnessPhone),
          inspector = coalesce(request.inspector, existing.inspector),
          inspectorPhone = coalesce(request.inspectorPhone, existing.inspectorPhone),
          receivedBy = coalesce(request.receivedBy, existing.receivedBy),
          sampleSource = coalesce(request.sampleSource, existing.sampleSource),
          testCategory = coalesce(request.testCategory, existing.testCategory),
          testEnvironment = coalesce(request.testEnvironment, existing.testEnvironment),
          mainEquipment = coalesce(request.mainEquipment, existing.mainEquipment),
          testOperator = coalesce(request.testOperator, existing.testOperator),
          testStartDate = coalesce(request.testStartDate, existing.testStartDate),
          testEndDate = coalesce(request.testEndDate, existing.testEndDate),
          originalRecordNo = coalesce(request.originalRecordNo, existing.originalRecordNo),
          retestMode = coalesce(request.retestMode, existing.retestMode),
          remark = coalesce(request.remark, existing.remark),
          judgmentBasis = coalesce(request.judgmentBasis, existing.judgmentBasis),
          testingBasis = coalesce(request.testingBasis, existing.testingBasis),
          testParameters = coalesce(request.testParameters, existing.testParameters),
          updatedAt = Instant.now().toString(),
      )

  /** PATCH 合并原语（`?:` 的命名形态）——全字段镜像 nextjs oracle merge 语义。 */
  private fun <T> coalesce(requested: T?, current: T): T = requested ?: current

  private fun toReceipt(row: ResultRow): SampleReceipt =
      SampleReceipt(
          id = row[SampleReceiptsTable.id],
          tenantId = row[SampleReceiptsTable.tenantId],
          contractId = row[SampleReceiptsTable.contractId],
          commissionCode = row[SampleReceiptsTable.commissionCode],
          commissionDate = row[SampleReceiptsTable.commissionDate],
          categoryCode = row[SampleReceiptsTable.categoryCode],
          receivedBy = row[SampleReceiptsTable.receivedBy],
          sampleSource = row[SampleReceiptsTable.sampleSource],
          testCategory = row[SampleReceiptsTable.testCategory],
          flowStatus = FlowStatus.fromValue(row[SampleReceiptsTable.flowStatus]),
          flowHistory = historyFromJson(row[SampleReceiptsTable.flowHistory]),
          createdAt = Timestamps.text(row[SampleReceiptsTable.createdAt]),
          updatedAt = Timestamps.text(row[SampleReceiptsTable.updatedAt]),
          commissionRegisterCode = row[SampleReceiptsTable.commissionRegisterCode],
          commissionRegisterDate = row[SampleReceiptsTable.commissionRegisterDate],
          projectName = row[SampleReceiptsTable.projectName],
          clientUnit = row[SampleReceiptsTable.clientUnit],
          buildingUnit = row[SampleReceiptsTable.buildingUnit],
          supervisorUnit = row[SampleReceiptsTable.supervisorUnit],
          constructionUnit = row[SampleReceiptsTable.constructionUnit],
          witnessUnit = row[SampleReceiptsTable.witnessUnit],
          samplingLocation = row[SampleReceiptsTable.samplingLocation],
          witness = row[SampleReceiptsTable.witness],
          witnessPhone = row[SampleReceiptsTable.witnessPhone],
          inspector = row[SampleReceiptsTable.inspector],
          inspectorPhone = row[SampleReceiptsTable.inspectorPhone],
          testEnvironment = row[SampleReceiptsTable.testEnvironment],
          mainEquipment = row[SampleReceiptsTable.mainEquipment],
          testOperator = row[SampleReceiptsTable.testOperator],
          testStartDate = row[SampleReceiptsTable.testStartDate],
          testEndDate = row[SampleReceiptsTable.testEndDate],
          originalRecordNo = row[SampleReceiptsTable.originalRecordNo],
          retestMode = RetestMode.fromValue(row[SampleReceiptsTable.retestMode]),
          remark = row[SampleReceiptsTable.remark],
          judgmentBasis = stringListFromJson(row[SampleReceiptsTable.judgmentBasis]),
          testingBasis = stringListFromJson(row[SampleReceiptsTable.testingBasis]),
          testParameters = stringListFromJson(row[SampleReceiptsTable.testParameters]),
          lastSubmittedBy = row[SampleReceiptsTable.lastSubmittedBy],
          assigneeId = row[SampleReceiptsTable.assigneeId],
          assigneeName = row[SampleReceiptsTable.assigneeName],
          plannedTestDate = row[SampleReceiptsTable.plannedTestDate],
          reportCode = row[SampleReceiptsTable.reportCode],
          reportDate = row[SampleReceiptsTable.reportDate],
          conclusion = row[SampleReceiptsTable.conclusion],
          result = row[SampleReceiptsTable.result]?.let { ReceiptResult.fromValue(it) },
          issuedAt = row[SampleReceiptsTable.issuedAt]?.let(Timestamps::text),
      )
}

/**
 * 码表只读面（M05.F01.I03 材料归类专用：inspection_report_names.code → summary_name）。 M06/M04
 * 摘面（ADR-0062）后本仓对该表无 写路径、不进实体区 scaffold——DB-First 真源仍是 lab shared drizzle schema（nextjs
 * buildMaterialMap 同源同表）。
 */
private object InspectionReportNamesReadTable : Table("inspection_report_names") {
  val code = text("code")
  val summaryName = text("summary_name")
}

/**
 * summary 域真实现（M05.F01.I01/I03/I04/I06；域切片批 Task 4）。 排序 id ASC（nextjs listSummaryReceiptsDb /
 * getSummaryStatsDb 同款）；聚合逻辑（状态桶/漏斗/合格率/报告产出）在 SummaryApiServiceImpl 单源——repo 只交行与计数（oracle
 * db-queries/route 分层同构）。
 */
class ExposedSummaryRepository(private val db: R2dbcDatabase) : SummaryRepository {

  override suspend fun summaryRows(
      tenantId: String,
      categoryCode: String?,
  ): List<SummaryReceiptRow> =
      suspendTransaction(db) {
        SampleReceiptsTable.selectAll()
            .where { summaryWhere(tenantId, categoryCode) }
            .orderBy(SampleReceiptsTable.id to SortOrder.ASC)
            .toList()
            .map(::summaryRow)
      }

  override suspend fun statsBundle(tenantId: String): SummaryStatsBundle =
      suspendTransaction(db) {
        val receipts =
            SampleReceiptsTable.selectAll()
                .where { SampleReceiptsTable.tenantId eq tenantId }
                .orderBy(SampleReceiptsTable.id to SortOrder.ASC)
                .toList()
                .map(::summaryRow)
        val contractCount =
            ContractsTable.selectAll().where { ContractsTable.tenantId eq tenantId }.count()
        val sampleCount =
            SamplesTable.selectAll().where { SamplesTable.tenantId eq tenantId }.count()
        val summaryNameByCode =
            InspectionReportNamesReadTable.selectAll().toList().associate {
              it[InspectionReportNamesReadTable.code] to
                  (it[InspectionReportNamesReadTable.summaryName] ?: "")
            }
        SummaryStatsBundle(
            receipts = receipts,
            contractCount = contractCount.toInt(),
            sampleCount = sampleCount.toInt(),
            summaryNameByCode = summaryNameByCode,
        )
      }

  /** 租户收口 + categoryCode 精确过滤（null/ALL 不过滤面在 service 层折 null）。 */
  private fun summaryWhere(tenantId: String, categoryCode: String?): Op<Boolean> {
    var op: Op<Boolean> = SampleReceiptsTable.tenantId eq tenantId
    if (!categoryCode.isNullOrBlank()) {
      op = op and (SampleReceiptsTable.categoryCode eq categoryCode)
    }
    return op
  }

  private fun summaryRow(row: ResultRow): SummaryReceiptRow =
      SummaryReceiptRow(
          commissionCode = row[SampleReceiptsTable.commissionCode],
          categoryCode = row[SampleReceiptsTable.categoryCode],
          projectName = row[SampleReceiptsTable.projectName],
          flowStatus = row[SampleReceiptsTable.flowStatus],
          result = row[SampleReceiptsTable.result],
          reportCode = row[SampleReceiptsTable.reportCode],
          createdAt = Timestamps.text(row[SampleReceiptsTable.createdAt]),
          testStartDate = row[SampleReceiptsTable.testStartDate],
      )
}
