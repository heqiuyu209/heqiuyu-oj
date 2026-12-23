# HOJ MCP Server

Zero-dependency Python 3.9+ MCP server exposing HOJ over standard **stdio** and **Streamable HTTP** transports so external agents (**Codex**, **DeepSeek Harness**, **Claude Code**) can act as the local brain while HOJ enforces server-side authentication and contest isolation.

## 1. Issue a Personal Access Token (PAT)
1. Sign in to HOJ and open **设置 → MCP / 外部 Agent** (`/setting?tab=Mcp`).
2. Create a token (`STUDENT` for practice/notes/TRD, `ADMIN` for cohort analytics — admins only).
3. Copy the plaintext token shown once (HOJ stores only the SHA-256 hash).

## 2. Mount in Codex / DeepSeek Harness / Claude Desktop (stdio)
```json
{
  "mcpServers": {
    "hoj": {
      "command": "python",
      "args": ["D:/IDEA/HOJ-master/HOJ-master/hoj-mcp/hoj_mcp_server.py", "--transport", "stdio"],
      "env": {
        "HOJ_BASE_URL": "http://127.0.0.1:8080",
        "HOJ_MCP_TOKEN": "hoj_pat_your_token_here"
      }
    }
  }
}
```

## 3. Run over HTTP (optional)
```powershell
$env:HOJ_BASE_URL = "http://127.0.0.1:8080"
$env:HOJ_MCP_TOKEN = "hoj_pat_your_token_here"
python .\HOJ-master\hoj-mcp\hoj_mcp_server.py --transport http --host 127.0.0.1 --port 8765
```
- JSON-RPC endpoint: `POST http://127.0.0.1:8765/mcp`
- Health check: `GET http://127.0.0.1:8765/health`

## 4. Available Tools (10)
- `hoj_whoami`
- `hoj_get_problem`
- `hoj_list_my_submissions`
- `hoj_get_skill_tree`
- `hoj_search_knowledge`
- `hoj_list_review_notes`
- `hoj_create_review_note`
- `hoj_list_trd`
- `hoj_create_trd`
- `hoj_admin_cohort_weakness` (ADMIN scope + live DB role required)

## Security Boundaries
- All student-facing `/api/mcp-bridge/*` routes unconditionally invoke `AiAccessGuard.requireNonContestSilent(uid)` server-side. Active contests, virtual runs, or global `contest_mode` return HTTP 403 (`isError: true` in MCP).
- Admin analytics routes re-check live database roles (`root` / `admin`) on every call, not only the token scope.
- Revoking a token in Settings takes effect immediately.
