# 更新日志

格式照 `v<MAJOR>.<MINOR>.<PATCH>-<YYYYMMDD>`（tag 即放行：全量回归绿后打 tag）。

历史版本（tag 底账，明细见 git log）：

- `v0.2.1-20261025`（2026-10-25）— docs(req): REQ-2026-003 收账——状态已完成（v0.2.0-20261025 首航全绿，prod 探针+hash 链闭合）
- `v0.2.0-20261025`（2026-10-25）— feat(docs): REQ-2026-003 swagger 文档面（saas 同款镜像）——shared openapi.yaml 派生零漂移 + webjar + 根跳转
- `v0.1.1-20261025`（2026-10-25）— fix(deploy): HEALTHCHECK --spider 发 HEAD 被 ktor /health 405——改 GET 真拉（首航指纹三）
- `v0.1.0-20261025`（2026-10-25）— fix(deploy): COPY 尾斜杠语义——dist 内容摊进 /app，ENTRYPOINT 改 /app/bin/app（CI 指纹二连）

## [Unreleased]

- chore(cors): **.env.production LAB_CORS_ALLOWED_ORIGINS 补 lab-angular prod origin
  （2026-12-07，angular X15 槽位进 deploy 链前置件收尾，nextjs 30cdb3d 同款）**——
  家族 L0.5 synced key 值漂移收口：nextjs .env.production 已带
  `https://lab-angular.xiangru.uk`，本仓跟进同值；deploy 脚本 bootstrap printf
  初值/append_if_missing 缺省值已含本域，origin 级 reconcile 随下次本仓 tag
  deploy 对存量 env-file 生效。兄弟仓同步清单：lab-aspnetcore / lab-rails /
  lab-springboot 同批同值（本条），lab-nextjs 30cdb3d 在册。


- chore(rename): 系统显示名统一（suite 全家族批）——「实验室管理系统」→「建筑工程实验室管理系统」；「身份平台」名称位（标题/品牌/包描述/UI 标签）→「SaaS 多租户多应用身份平台」，行文短称保留。同批兄弟仓同节奏提交。
