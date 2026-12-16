package io.xr.lab.impl

import io.jsonwebtoken.Claims
import io.ktor.server.routing.RoutingCall

/**
 * Bearer 验签面（fastapi security.py require_bearer 镜像）：生成路由无全局鉴权兜底， impl 首行显式挂——不用 ktor Authentication
 * 插件（错误仍走 StatusPages 单通道，ADR-0049 决策 1）。
 */
fun requireBearer(call: RoutingCall, jwt: JwtIssuer): Claims {
  val header = call.request.headers["Authorization"]
  if (header == null || !header.startsWith("Bearer ")) {
    throw InvalidCredentialsError("Bearer token required")
  }
  return jwt.verify(header.removePrefix("Bearer ").trim())
}

/**
 * 域 op 租户收口缝（M02+ 域 impl 每个读/写 op 在 requireBearer 之后取）：租户过滤只吃 token 的 tenant_id claim，缺失即 401——禁
 * demo 目录/字面量兜底（L0.no_fallback "TENANT-001" 规则；ADR-0019 身份字段禁兜底同源）。
 */
fun requireTenantId(claims: Claims): String {
  val tenantId = claims.get("tenant_id") as? String
  if (tenantId.isNullOrBlank()) {
    throw InvalidCredentialsError("tenant_id claim required")
  }
  return tenantId
}
