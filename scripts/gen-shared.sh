#!/usr/bin/env bash
# scripts/gen-shared.sh — 从家族 shared 契约生成 API 缝 + DTO（openapi-generator kotlin-server/ktor）
#
# 三层生成铁律（suite 硬规则 §4「API 面只认生成物」）：
#   整棵生成区 → src/main/kotlin/io/xr/lab/shared/ 一棵树（openapi-generator，本脚本）：
#     api/                          API 缝（fun Route.XxxApi()，不挂载，Phase 1 spec §3.3）
#     models/                       @Serializable DTO（叶名 models=模板自洽：Paths.kt 硬编码
#                                   {{packageName}}.models.*，见 ADR-0045 §2 修订）
#     Paths.kt                      Resources 路径类（api 文件 import 它）
#     infrastructure/ApiKeyAuth.kt  api 文件 import ApiPrincipal
#   实体   → Phase 2 entity DB-First 时另行接入（本批无）
#
# 生成区每次 regen 先删后写——手改会被机械抹掉；禁止任何绕过脚本的手工编辑。
# 生成的 route 缝不挂载进 Application.kt（Phase 1 spec §3.3）：应用对外仍只有 /health。
# 布局事实与依赖清单见 suite 仓 ADR-0045。
#
# 用法：bash scripts/gen-shared.sh   （无 DB 依赖；L4.codegen.idempotent strict 复放本脚本）

set -euo pipefail

# 本仓是 submodule：git rev-parse 返回外层 suite 根，禁用（fastapi 同款坑）
cd "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/.."

SHARED_PKG=src/main/kotlin/io/xr/lab/shared
SHARED_DIR="$(cd ../lab-management-system-shared && pwd)"
# Swagger 文档面真源（REQ-2026-003）：shared emit 的 openapi.yaml 原样落 resources，
# 应用 /api-docs/openapi.yaml 直接喂 swagger-ui——零手写注解，契约漂移在 regen 即同步。
DOCS_PKG=src/main/resources/api-docs
GEN_TMP=.openapi-tmp/gen
ZONE_ARGS=(-- "$SHARED_PKG" "$DOCS_PKG")

echo "[gen-shared] step 1/4 — shared 仓 emit:openapi（TypeSpec SSOT 单 emit）"
(cd "$SHARED_DIR" && npm run emit:openapi)

echo "[gen-shared] step 1.5/4 — drop 过滤 M06/M04（REQ-2026-044 批④ ADR-0062：gen 面维持批②摘面形状）"
M06_TAGS="calc,calculation-methods,inspection-catalog,inspection-dictionary,report-name-interfaces,param-interfaces,report-names,technical-requirements"
FILTERED="_work/gen/openapi.yaml"
mkdir -p _work/gen
python "$SHARED_DIR/scripts/codegen/filter-openapi.py" \
  "$SHARED_DIR/generated/openapi/openapi.yaml" "$FILTERED" --drop-tags "$M06_TAGS"

echo "[gen-shared] step 2/4 — openapi-generator kotlin-server/ktor（openapitools.json 钉 7.25.0）"
rm -rf "$GEN_TMP"
npx --yes @openapitools/openapi-generator-cli generate \
  -g kotlin-server \
  --library ktor \
  -i "$FILTERED" \
  -o "$GEN_TMP" \
  -t scripts/openapi-templates \
  --package-name io.xr.lab.shared \
  --model-package io.xr.lab.shared.models \
  --api-package io.xr.lab.shared.api \
  --additional-properties=hideGenerationTimestamp=true \
  --additional-properties=delegatePattern=true \
  --type-mappings "object=JsonElement,kotlin.Any=kotlinx.serialization.json.JsonElement" \
  --import-mappings "UUID=kotlin.uuid.Uuid,JsonElement=kotlinx.serialization.json.JsonElement"

echo "[gen-shared] step 3/4 — 搬运生成区（显式白名单四件，先删后写；ADR-0045 §2 修订版布局）"
GEN_SHARED="$GEN_TMP/src/main/kotlin/io/xr/lab/shared"
for d in "$GEN_SHARED/api" "$GEN_SHARED/models"; do
  if [ ! -d "$d" ] || [ -z "$(find "$d" -name '*.kt' -print -quit)" ]; then
    echo "[gen-shared] FATAL: 生成产物包目录缺失或为空：$d（布局漂移？对 ADR-0045）" >&2
    exit 1
  fi
done
for f in Paths.kt infrastructure/ApiKeyAuth.kt; do
  if [ ! -f "$GEN_SHARED/$f" ]; then
    echo "[gen-shared] FATAL: 生成产物支撑件缺失：$GEN_SHARED/$f（布局漂移？对 ADR-0045）" >&2
    exit 1
  fi
done
rm -rf "$SHARED_PKG"
# 空名枚举项定点补名：generator 对空串枚举值给空标识符（产非法 Kotlin `("")`）；
# 覆写模板已用 @SerialName 保 wire 值，此处补名对齐 java generator 的 EMPTY 惯例
# （java 端对空/保留字即落 EMPTY）。对 generator 新输出跑，天然幂等。
find "$GEN_SHARED" -name '*.kt' -exec sed -i -E 's/^    \(""\)([,;]?)$/    EMPTY("")\1/' {} +
# decimal（BigDecimal）支撑件注线（2026-12-13 techreq decimal 契约批，queue 件 2 lab-kotlin，
# 镜像 android 正典 scripts/gen-shared-support/BigDecimalJsonSupport.kt 三件套移植）：
# kotlin-server/ktor 生成面对 tsp decimal 落裸 `val x: java.math.BigDecimal?`（无 @Contextual，
# 与 client 生成器不同）——序列化插件编译期即红「Serializer was not found for type 'BigDecimal?'」
# （TechnicalRequirement 三件 6 处实锤）。本后处理给含 BigDecimal 的生成文件加文件级
# @file:UseContextualSerialization（context serializer 兜底，编译面闭合）；运行期 serializer 由
# BigDecimalJsonSupport.module 提供（组合根 Application.kt ContentNegotiation json 注线，
# 手写面同批接线；支撑件本体单源在 scripts/gen-shared-support/，本脚本复制落位）。
# 用 python 不用 sed——Git Bash sed 不展开替换串里的 \n（android 仓 2026-10-19 实证）。
find "$GEN_SHARED" -name '*.kt' -print0 | python -c '
import re, sys
for path in sys.stdin.buffer.read().split(b"\0"):
    if not path:
        continue
    p = path.decode("utf-8")
    with open(p, encoding="utf-8") as f:
        text = f.read()
    if "java.math.BigDecimal" in text and "UseContextualSerialization" not in text:
        text = re.sub(r"^(package .*)$",
                      "@file:kotlinx.serialization.UseContextualSerialization(java.math.BigDecimal::class)\n\n\\1",
                      text, count=1, flags=re.M)
        with open(p, "w", encoding="utf-8", newline="") as f:
            f.write(text)
'
mkdir -p "$SHARED_PKG"
cp -r "$GEN_SHARED/api" "$SHARED_PKG/api"
cp -r "$GEN_SHARED/models" "$SHARED_PKG/models"
cp "$GEN_SHARED/Paths.kt" "$SHARED_PKG/Paths.kt"
cp -r "$GEN_SHARED/infrastructure" "$SHARED_PKG/infrastructure"
# decimal 支撑件落位（单源模板 scripts/gen-shared-support/BigDecimalJsonSupport.kt → 生成区 infrastructure/）
cp "scripts/gen-shared-support/BigDecimalJsonSupport.kt" "$SHARED_PKG/infrastructure/"
mkdir -p "$DOCS_PKG"
cp "$FILTERED" "$DOCS_PKG/openapi.yaml"
rm -rf .openapi-tmp

# 漂移 fail-loud（fastapi 同款）：生成区与 git HEAD 不一致即红。untracked 也算——
# 防生成漏 git add 后门禁读旧产物假绿（池项 5.31 教训）。
if ! git diff --exit-code --quiet "${ZONE_ARGS[@]}" 2>/dev/null \
  || [ -n "$(git ls-files --others --exclude-standard -- "$SHARED_PKG" "$DOCS_PKG")" ]; then
  echo "[gen-shared] FATAL: 生成区与 git HEAD 不一致（含 untracked 新文件）" >&2
  echo "[gen-shared]        处理：确认 shared .tsp 变更合法后 git add 生成区并 commit，再重跑本脚本核绿" >&2
  exit 1
fi
echo "[gen-shared] OK — 生成区已与 HEAD 同步（API 面只认生成物，硬规则 §4）"
