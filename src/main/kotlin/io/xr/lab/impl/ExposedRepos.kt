package io.xr.lab.impl

import io.xr.lab.entity.ContractsTable
import io.xr.lab.entity.SamplesTable
import io.xr.lab.entity.TestRecordsTable
import io.xr.lab.shared.models.Contract
import io.xr.lab.shared.models.ContractStatus
import io.xr.lab.shared.models.CreateContractRequest
import io.xr.lab.shared.models.CreateSampleRequest
import io.xr.lab.shared.models.CreateTestRecordRequest
import io.xr.lab.shared.models.Sample
import io.xr.lab.shared.models.TestRecord
import io.xr.lab.shared.models.UpdateContractRequest
import io.xr.lab.shared.models.UpdateSampleRequest
import io.xr.lab.shared.models.UpdateTestRecordRequest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.flow.singleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
      is JsonObject -> element.entries.associate { (key, value) -> key to value.toString() }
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
