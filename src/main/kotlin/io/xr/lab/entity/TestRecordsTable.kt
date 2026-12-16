// DB-First 生成物（ADR-0046）：scripts/scaffold-entities.mjs 反推自 lab_dev，禁手改。
// 字段语义见 lab-management-system-shared/src/db/schema.ts testRecords。
package io.xr.lab.entity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.date
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.exposed.v1.datetime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

object TestRecordsTable : Table("test_records") {
  val id = text("id")
  val sampleId = text("sample_id")
  val parameterCode = text("parameter_code")
  val standardCode = text("standard_code").nullable()
  val requirement = text("requirement")
  val result = text("result")
  val verdict = text("verdict").nullable()
  val createdAt = timestampWithTimeZone("created_at")
  val updatedAt = timestampWithTimeZone("updated_at")
  val tenantId = text("tenant_id")
  val ext = jsonb<JsonElement>("ext", Json)
  override val primaryKey = PrimaryKey(id)
}
