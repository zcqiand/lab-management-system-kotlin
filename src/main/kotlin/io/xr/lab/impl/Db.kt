package io.xr.lab.impl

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
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase

/**
 * list 分页 defaults（nextjs oracle pageOf 语义：page=1、pageSize=20，无 cap——CT pageSize=500 语义保留）。 域
 * service 共用（Task 1 起 contracts，Task 2-4 各域续用）。
 */
internal const val DEFAULT_PAGE = 1
internal const val DEFAULT_PAGE_SIZE = 20

/** list 分页出参（出参 1 基 page/pageSize 编组在 service，repo 只交 items+total）。 */
data class PageResult<T>(val items: List<T>, val total: Long)

/**
 * contracts 域 repository seam（M02.F01；Task 2-4 其他域 repos 照此模式扩：接口在手写区、 真实现走 Exposed+R2DBC、测试经
 * harnessModule 参数缝注 fake——L4 无网无库）。 租户过滤一律显式传参（token claim 解出后进 repo），repo 不再兜底（ADR-0019 同款禁令）。
 */
interface ContractRepository {
  /**
   * keyword 过滤 contractCode/projectName 大小写不敏感 contains；status 精确； 排序 updatedAt DESC, contractCode
   * ASC（nextjs oracle db-queries 语义）。 page 1 基、pageSize 已由 service 归一（≥1）。
   */
  suspend fun listPage(
      tenantId: String,
      keyword: String?,
      status: ContractStatus?,
      page: Int,
      pageSize: Int,
  ): PageResult<Contract>

  suspend fun findById(tenantId: String, id: String): Contract?

  /** id/时间戳由 repo 行物化面生成（UUID 形态，与 aspnetcore/springboot 共库约定一致）；status 默认 active。 */
  suspend fun create(tenantId: String, request: CreateContractRequest): Contract

  /** PATCH 语义：request 非空字段覆盖、其余保持；目标不存在返回 null（service 翻 404）。 */
  suspend fun update(tenantId: String, id: String, request: UpdateContractRequest): Contract?

  /** 目标不存在返回 false（service 翻 404——CT 幂等钉：重复删 404）。 */
  suspend fun delete(tenantId: String, id: String): Boolean
}

/**
 * DATABASE_URL 单串（ADR-0047 决策 3，值形 postgresql://user:pass@host:port/db）→ r2dbc URL （凭据随 URI
 * userinfo 透传）。已是 r2dbc: 前缀的原样透传；其余 scheme fail-fast （禁兜底，suite-hard-rules §1）。
 */
fun r2dbcUrlOf(databaseUrl: String): String =
    when {
      databaseUrl.startsWith("postgresql://") -> "r2dbc:$databaseUrl"
      databaseUrl.startsWith("r2dbc:") -> databaseUrl
      else ->
          error(
              "DATABASE_URL scheme not supported by ktor seam (expect postgresql://): $databaseUrl"
          )
    }

/**
 * samples 域 repository seam（M03.F03.I01-I05 + M03.F01.I07 ext 整体替换；Task 2）。 真实现走 Exposed+R2DBC、测试经
 * harnessModule 参数缝注 fake——L4 无网无库。 租户过滤一律显式传参（token claim 解出后进 repo），repo 不再兜底（ADR-0019 同款禁令）。
 */
interface SampleRepository {
  /**
   * receiptId 精确过滤；keyword 过滤 sampleCode/sampleName 大小写不敏感 contains（nextjs oracle like 语义）； 排序 id
   * ASC（nextjs listSamplesDb orderBy asc(id)）。 page 1 基、pageSize 已由 service 归一（≥1）。
   */
  suspend fun listPage(
      tenantId: String,
      receiptId: String?,
      keyword: String?,
      page: Int,
      pageSize: Int,
  ): PageResult<Sample>

  suspend fun findById(tenantId: String, id: String): Sample?

  /** id/时间戳由 repo 行物化面生成（UUID 形态）；ext 默认 {}（M03.F03.I03 行说明）。 */
  suspend fun create(tenantId: String, request: CreateSampleRequest): Sample

  /** PATCH 语义：request 非空字段覆盖、其余保持；目标不存在返回 null（service 翻 404）。 */
  suspend fun update(tenantId: String, id: String, request: UpdateSampleRequest): Sample?

  /** PUT 语义：ext 整体替换，非合并（UpdateSampleExtRequest KDoc 钉）；目标不存在返回 null。 */
  suspend fun updateExt(tenantId: String, id: String, ext: Map<String, String>): Sample?

  /** 目标不存在返回 false（service 翻 404——CT 幂等钉：重复删 404）。 */
  suspend fun delete(tenantId: String, id: String): Boolean
}

/**
 * test-records 域 repository seam（M03.F03.I06-I11；Task 2）。 真实现走 Exposed+R2DBC、测试经 harnessModule 参数缝注
 * fake——L4 无网无库。 租户过滤一律显式传参（token claim 解出后进 repo），repo 不再兜底（ADR-0019 同款禁令）。
 */
interface TestRecordRepository {
  /**
   * sampleId/parameterCode 精确过滤（契约 query 参数）；排序 id ASC（nextjs listTestRecordsDb orderBy asc(id)）。
   */
  suspend fun listPage(
      tenantId: String,
      sampleId: String?,
      parameterCode: String?,
      page: Int,
      pageSize: Int,
  ): PageResult<TestRecord>

  suspend fun findById(tenantId: String, id: String): TestRecord?

  /** id/时间戳由 repo 行物化面生成（UUID 形态）；ext 缺省 {}（ADR-0056 动态表单采集原值）。 */
  suspend fun create(tenantId: String, request: CreateTestRecordRequest): TestRecord

  /** PATCH 语义：request 非空字段覆盖、其余保持；目标不存在返回 null（service 翻 404）。 */
  suspend fun update(tenantId: String, id: String, request: UpdateTestRecordRequest): TestRecord?

  /** I11 人工改判：只覆盖 verdict、盖 updatedAt 戳；目标不存在返回 null。 */
  suspend fun setVerdict(tenantId: String, id: String, verdict: String): TestRecord?

  /** 目标不存在返回 false（service 翻 404——CT 幂等钉：重复删 404）。 */
  suspend fun delete(tenantId: String, id: String): Boolean
}

/** 同 URL 连接复用（多域 repos 共池；R2dbcDatabase 线程安全，connect 懒建真连接随首笔事务）。 */
private val r2dbcDatabases = java.util.concurrent.ConcurrentHashMap<String, R2dbcDatabase>()

private fun sharedR2dbcDatabase(databaseUrl: String): R2dbcDatabase =
    r2dbcDatabases.computeIfAbsent(r2dbcUrlOf(databaseUrl)) { R2dbcDatabase.connect(it) }

/**
 * 组合根默认装配：connect 懒建（构造期只解析 URL 不触网），真连接随首笔 suspendTransaction。 测试不走此路径（harnessModule 参数缝注 fake）。
 */
fun contractsRepository(databaseUrl: String): ContractRepository =
    ExposedContractRepository(sharedR2dbcDatabase(databaseUrl))

fun sampleRepository(databaseUrl: String): SampleRepository =
    ExposedSampleRepository(sharedR2dbcDatabase(databaseUrl))

fun testRecordRepository(databaseUrl: String): TestRecordRepository =
    ExposedTestRecordRepository(sharedR2dbcDatabase(databaseUrl))
