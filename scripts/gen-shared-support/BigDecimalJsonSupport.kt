@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package io.xr.lab.shared.infrastructure

import java.math.BigDecimal
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.contextual

/**
 * wire decimal ⇄ java.math.BigDecimal（生成区支撑件，由 scripts/gen-shared.sh 后处理复制落位，
 * 禁手改——2026-12-13 techreq decimal 契约批 queue 件 2 lab-kotlin，镜像 android 正典）。
 *
 * 起因：shared tsp decimal 生成面给 `val minValue: java.math.BigDecimal?`——kotlin-server
 * 生成器不落 @Contextual（与 client 生成器不同），序列化插件编译期即红「Serializer was
 * not found for type 'BigDecimal?'」；运行期 serializer 由本件 BigDecimalJsonSupport.module
 * 经组合根 Application.kt ContentNegotiation json(serializersModule=…) 注线闭合。
 *
 * wire 形状：number 字面量（0.4 / 1.2 / 1e-11），序列化走 JsonUnquotedLiteral 保数字
 * 语义（不落字符串——ajv number 校验拒字符串）；反序列化吃 primitive 原文，
 * BigDecimal 全量精度无 float 损（e-11 级小数限值解码炸的根治位）。
 */
object BigDecimalSerializer : KSerializer<BigDecimal> {
  override val descriptor: SerialDescriptor =
      PrimitiveSerialDescriptor("java.math.BigDecimal", PrimitiveKind.STRING)

  override fun serialize(encoder: Encoder, value: BigDecimal) {
    when (encoder) {
      is JsonEncoder -> encoder.encodeJsonElement(JsonUnquotedLiteral(value.toPlainString()))
      else -> encoder.encodeString(value.toPlainString())
    }
  }

  override fun deserialize(decoder: Decoder): BigDecimal {
    val primitive = (decoder as JsonDecoder).decodeJsonElement().jsonPrimitive
    if (primitive is kotlinx.serialization.json.JsonNull) {
      throw SerializationException("BigDecimal wire 值不接受 null（空值走生成面可空位）")
    }
    return BigDecimal(primitive.content)
  }
}

/** 生成区 Json 注线单源：组合根 Application.kt ContentNegotiation 的 serializersModule 引本 holder。 */
object BigDecimalJsonSupport {
  val module: SerializersModule = SerializersModule {
    contextual(BigDecimal::class, BigDecimalSerializer)
  }
}
