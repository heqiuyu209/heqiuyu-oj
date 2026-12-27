# HOJ 单机云服务器部署手册

本文覆盖基于 `HOJ-master/compose.yaml` + `HOJ-master/compose.cloud.yaml` 的生产单机部署、密钥配置、Nacos 暴露收敛、知识库发布包导入与部署后验收流程。

## 1. 准备条件

- Docker Engine 与 Docker Compose v2，建议内存 >= 8 GB（含 `hoj-rag` ONNX BGE-M3 时建议 >= 12 GB）。
- 仅开放公网 `80/443` 端口；MySQL (`3306`)、Redis (`6379`)、Nacos (`8848`) 必须通过云安全组或绑定 `127.0.0.1` 限制访问。

## 2. 必填环境变量（写入受保护的 `app.env`，严禁提交 Git）

| 变量 | 说明 | 建议值 / 来源 |
| --- | --- | --- |
| `HOJ_APP_IP` | 应用主机内网 IP | 例如 `10.0.0.10`（供 MySQL/Redis 绑定内网） |
| `HOJ_APP_PASSWORD` | `hoj_app` 应用账号密码 | 32 位随机强密码 |
| `HOJ_DB_ROOT` | MySQL root 管理员密码 | 32 位随机强密码 |
| `HOJ_REDIS_PASSWORD` | Redis 访问密码 | 32 位随机强密码 |
| `HOJ_REGISTRY_PASSWORD` | Nacos 注册数据库账号密码 | 32 位随机强密码 |
| `HOJ_NACOS_PASSWORD` | Nacos 控制台登录密码 | 32 位随机强密码 |
| `HOJ_NACOS_TOKEN` | Nacos Token（Base64） | 32+ 字节随机值 Base64 |
| `HOJ_NACOS_IDENTITY` | Nacos 节点身份值 | 随机强字符串 |
| `HOJ_NACOS_BIND_IP` | Nacos 端口绑定地址 | **保持 `127.0.0.1`**（勿改 `0.0.0.0`） |
| `HOJ_JWT_SECRET` | JWT 签名密钥 | 64 位随机 hex |
| `HOJ_JUDGE_TOKEN` | 判题机通信 Token | 32 位随机 hex |
| `HOJ_CASES_DIR` | 测试点宿主机共享目录 | 例如 `/opt/hoj/testcases` |
| `HOJ_BOOTSTRAP_SQL` | 云端账号初始化 SQL 路径 | 例如 `/opt/hoj/99-cloud.sql` |
| `HOJ_RAG_MIN_SCORE` | 启用 RAG 时的最小相似度阈值 | **`0.52`**（实测 28 正向 100% 召回 / 8 负向 0% 误召回） |

> 注意：`compose.yaml` 当前内置的 Nacos 1.4.2 会忽略 Nacos 2.2+ 的部分鉴权环境变量。请务必将 `HOJ_NACOS_BIND_IP` 保持为 `127.0.0.1` 并在云防火墙阻断公网访问 `8848` 端口。

## 3. 启动服务（从外层 Git 根目录执行）

```bash
docker compose --project-name hoj-prod \
  --env-file ./app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  config --quiet

docker compose --project-name hoj-prod \
  --env-file ./app.env \
  -f ./HOJ-master/compose.yaml \
  -f ./HOJ-master/compose.cloud.yaml \
  up -d
```

如需同时启用本地 CPU 知识库检索（`hoj-rag`），追加 `-f ./HOJ-master/compose.rag.yaml` 并提供 `HOJ_RAG_SOURCE_DIR`、`HOJ_RAG_MODEL_DIR`、`HOJ_RAG_EMBED_ONNX_DIR` 与 `HOJ_RAG_MIN_SCORE=0.52`。

## 4. 一键导入公测发布包（讲义 / 题库 / 测试点 / 客观题 / 题集 / TRD）

先做 `--dry-run` 校验包哈希与表清单，再执行正式导入：

```bash
python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle ./hoj-public-beta-bundle-v3.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1 \
  --dry-run

python3 HOJ-master/scripts/import-knowledge-bundle.py \
  --bundle ./hoj-public-beta-bundle-v3.tar.gz \
  --mysql-container hoj-prod-hoj-mysql-1 \
  --rag-container hoj-prod-hoj-rag-1 \
  --backend-container hoj-prod-hoj-backend-1
```

## 5. 部署后验收

1. 确认所有核心容器状态为 `Up` / `healthy`。
2. 管理员登录后，确认 `/api/admin/knowledge/sync-status` 同步全部已发布文档（当前公测包为 `26 / 26`）。
3. 执行端到端冒烟验证脚本（将 `--base-url` 替换为目标地址）：

```bash
python3 HOJ-master/scripts/verify-hoj-e2e.py \
  --base-url http://127.0.0.1 \
  --username root \
  --password "<管理员密码>"
```

确认输出 `E2E_SUMMARY: 11/11 passed`（包含登录、本地判题 AC/WA/TLE、RAG 正负样本、CBM 云朵契约、赛中 403 熔断、MCP 令牌生命周期与客观题判分）。

## 6. 升级与安全注意事项

- 升级应用镜像后使用 `docker image prune -f` 清理旧悬挂镜像，**严禁执行 `docker volume prune`**。
- 管理员后台「用户管理 → 外站账号归属审核」支持对校内成员一键核验外部平台账号。
- 若启用公共 AI 模型池，请仅在管理后台填入受控密钥并设置每日配额上限，勿将任何真实 API Key 写入前端或代码仓库。
