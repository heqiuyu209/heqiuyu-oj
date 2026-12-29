<template>
  <section class="mcp-token-panel" aria-label="MCP 访问令牌管理">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="将 CDUTETC OJ 作为标准 MCP Server 接入外部 Codex / DeepSeek Harness / Claude Code"
      description="所有学生侧 MCP 调用在服务端强制执行比赛熔断（参赛期间自动返回 403）。令牌仅在数据库保存 SHA-256 哈希，明文只在签发瞬间展示一次。"
      class="mcp-intro"
    />

    <div class="mcp-mint-card">
      <h3>签发新令牌</h3>
      <div class="mcp-mint-form">
        <el-input v-model="form.name" size="small" placeholder="令牌名称，例如：本地 Codex / DeepSeek Harness" maxlength="80" class="mint-name" />
        <el-select v-model="form.scope" size="small" class="mint-scope">
          <el-option label="STUDENT（学习与复盘）" value="STUDENT" />
          <el-option v-if="isAdmin" label="ADMIN（含学情分析）" value="ADMIN" />
        </el-select>
        <el-input-number v-model="form.expiresInDays" size="small" :min="1" :max="365" controls-position="right" class="mint-days" />
        <span class="mint-days-label">天有效</span>
        <el-button type="primary" size="small" :loading="creating" @click="createToken">签发令牌</el-button>
      </div>
    </div>

    <div v-if="issuedToken" class="mcp-reveal-card">
      <div class="mcp-reveal-head">
        <strong><i class="el-icon-key" /> 新令牌已生成（仅展示一次，请立即保存）</strong>
        <el-button size="mini" type="primary" plain @click="copyText(issuedToken.token, '已复制令牌明文')">复制令牌</el-button>
      </div>
      <code class="mcp-secret-line">{{ issuedToken.token }}</code>
      <p class="mcp-snippet-label">Codex / DeepSeek Harness / MCP 客户端配置示例：</p>
      <pre class="mcp-snippet">{{ clientConfigSnippet }}</pre>
      <el-button size="mini" @click="copyText(clientConfigSnippet, '已复制 MCP 配置')">复制配置 JSON</el-button>
    </div>

    <el-table :data="tokens" v-loading="loading" size="small" class="mcp-table" empty-text="尚未签发任何 MCP 访问令牌">
      <el-table-column prop="name" label="名称" min-width="160" />
      <el-table-column prop="tokenPrefix" label="前缀" width="160">
        <template slot-scope="{ row }">
          <code>{{ row.tokenPrefix }}…</code>
        </template>
      </el-table-column>
      <el-table-column prop="scope" label="范围" width="100">
        <template slot-scope="{ row }">
          <el-tag size="mini" :type="row.scope === 'ADMIN' ? 'warning' : 'success'">{{ row.scope }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="过期时间" width="160">
        <template slot-scope="{ row }">{{ formatTime(row.expiresAt) || '永久' }}</template>
      </el-table-column>
      <el-table-column label="最近使用" width="160">
        <template slot-scope="{ row }">{{ formatTime(row.lastUsedAt) || '未使用' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="90" align="right">
        <template slot-scope="{ row }">
          <el-button type="text" size="mini" class="danger-text" @click="revoke(row)">吊销</el-button>
        </template>
      </el-table-column>
    </el-table>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'McpTokenManager',
  data() {
    return {
      loading: false,
      creating: false,
      tokens: [],
      issuedToken: null,
      form: {
        name: '',
        scope: 'STUDENT',
        expiresInDays: 90,
      },
    };
  },
  computed: {
    isAdmin() {
      const roles = (this.$store.getters.userInfo && this.$store.getters.userInfo.roleList) || [];
      return roles.some(r => r === 'root' || r === 'admin');
    },
    clientConfigSnippet() {
      const baseUrl = window.location.origin;
      const token = this.issuedToken ? this.issuedToken.token : 'hoj_pat_your_token';
      return JSON.stringify({
        mcpServers: {
          hoj: {
            command: 'python',
            args: ['HOJ-master/hoj-mcp/hoj_mcp_server.py', '--transport', 'stdio'],
            env: {
              HOJ_BASE_URL: baseUrl,
              HOJ_MCP_TOKEN: token,
            },
          },
        },
      }, null, 2);
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.loading = true;
      try {
        this.tokens = responseData(await api.mcpTokens()) || [];
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.loading = false;
      }
    },
    async createToken() {
      if (!this.form.name.trim()) {
        this.$message.warning('请输入令牌名称');
        return;
      }
      this.creating = true;
      try {
        const res = responseData(await api.createMcpToken({
          name: this.form.name.trim(),
          scope: this.form.scope,
          expiresInDays: this.form.expiresInDays,
        }));
        this.issuedToken = res;
        this.form.name = '';
        this.$message.success('令牌已签发');
        await this.load();
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.creating = false;
      }
    },
    async revoke(row) {
      try {
        await this.$confirm('确认吊销令牌「' + row.name + '」吗？吊销后外部客户端将立即失效。', '吊销确认', { type: 'warning' });
        await api.revokeMcpToken(row.id);
        this.$message.success('已吊销');
        await this.load();
      } catch (_) {
        return;
      }
    },
    async copyText(text, msg) {
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          await navigator.clipboard.writeText(text);
        }
        this.$message.success(msg);
      } catch (_) {
        this.$message.error('复制失败，请手动复制');
      }
    },
    formatTime(val) {
      if (!val) return '';
      return String(val).replace('T', ' ').slice(0, 16);
    },
  },
};
</script>

<style scoped>
.mcp-intro { margin-bottom: 16px; }
.mcp-mint-card {
  padding: 14px 16px;
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 10px;
  background: var(--soft, #f8fafc);
  margin-bottom: 16px;
}
.mcp-mint-card h3 {
  margin: 0 0 10px;
  font-size: 14px;
  color: var(--text, #1f2937);
}
.mcp-mint-form {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.mint-name { width: 250px; }
.mint-scope { width: 190px; }
.mint-days { width: 96px; }
.mint-days-label { font-size: 12px; color: var(--muted, #6b7280); }
.mcp-reveal-card {
  padding: 14px 16px;
  border: 1px solid rgba(33, 126, 157, 0.35);
  background: rgba(33, 126, 157, 0.05);
  border-radius: 10px;
  margin-bottom: 16px;
}
.mcp-reveal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  font-size: 13px;
}
.mcp-secret-line {
  display: block;
  padding: 8px 10px;
  background: #fff;
  border: 1px solid var(--line, #d1d5db);
  border-radius: 6px;
  word-break: break-all;
  font-size: 12.5px;
}
.mcp-snippet-label {
  margin: 10px 0 6px;
  font-size: 12px;
  color: var(--muted, #4b5563);
}
.mcp-snippet {
  margin: 0 0 8px;
  padding: 10px;
  background: #0f172a;
  color: #e2e8f0;
  border-radius: 6px;
  font-size: 12px;
  overflow-x: auto;
}
.mcp-table { width: 100%; }
.danger-text { color: #dc2626; }
</style>
