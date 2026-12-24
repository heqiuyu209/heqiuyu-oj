<template>
  <section class="ai-policy-panel">
    <div class="ai-policy-toolbar">
      <h3>风控策略配置</h3>
      <el-button size="small" icon="el-icon-refresh" :loading="loading" @click="loadAll">刷新</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" class="ai-policy-alert" />

    <el-table :data="rules" size="small" border v-loading="loading" empty-text="暂无策略配置">
      <el-table-column label="策略名称" min-width="190">
        <template slot-scope="scope">
          <div class="ai-policy-name">{{ labelOf(scope.row.ruleKey) }}</div>
          <code class="ai-policy-key">{{ scope.row.ruleKey }}</code>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="76" align="center">
        <template slot-scope="scope">
          <el-tag :type="scope.row.enabled ? 'success' : 'info'" size="mini">
            {{ scope.row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="当前参数" min-width="210">
        <template slot-scope="scope">
          <code class="ai-policy-json">{{ scope.row.valueJson }}</code>
        </template>
      </el-table-column>
      <el-table-column prop="updatedBy" label="更新人" width="110" />
      <el-table-column label="操作" width="90" align="center">
        <template slot-scope="scope">
          <el-button type="text" size="small" @click="openEdit(scope.row)">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="ai-policy-audit-header">
      <h3>变更审计记录</h3>
      <el-radio-group v-model="auditDays" size="small" @change="loadAudit">
        <el-radio-button :label="7">近 7 天</el-radio-button>
        <el-radio-button :label="30">近 30 天</el-radio-button>
        <el-radio-button :label="90">近 90 天</el-radio-button>
      </el-radio-group>
    </div>

    <el-table :data="auditItems" size="small" border empty-text="暂无变更记录">
      <el-table-column prop="gmtCreate" label="时间" width="170" />
      <el-table-column prop="operatorUid" label="操作人" width="110" />
      <el-table-column prop="ruleKey" label="策略键" min-width="180" />
      <el-table-column label="旧值" min-width="140">
        <template slot-scope="scope"><code class="ai-policy-json">{{ scope.row.oldValueJson || '-' }}</code></template>
      </el-table-column>
      <el-table-column label="新值" min-width="140">
        <template slot-scope="scope"><code class="ai-policy-json">{{ scope.row.newValueJson }}</code></template>
      </el-table-column>
      <el-table-column prop="reason" label="变更原因" min-width="140" />
    </el-table>

    <el-dialog :visible.sync="dialogVisible" :title="'编辑策略：' + labelOf(editing.ruleKey)" width="460px">
      <el-form label-width="96px" size="small">
        <el-form-item label="策略键">
          <code>{{ editing.ruleKey }}</code>
        </el-form-item>
        <el-form-item label="启用状态">
          <el-switch v-model="editing.enabled" />
        </el-form-item>
        <el-form-item label="参数 JSON">
          <el-input type="textarea" :rows="4" v-model="editing.valueText" />
        </el-form-item>
        <el-form-item label="变更原因">
          <el-input v-model="editing.reason" maxlength="255" placeholder="例如：校赛期间开启全局熔断" />
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button size="small" @click="dialogVisible = false">取消</el-button>
        <el-button size="small" type="primary" :loading="saving" @click="saveRule">保存</el-button>
      </span>
    </el-dialog>
  </section>
</template>

<script>
import aiApi from '@/common/aiApi';

const RULE_LABELS = {
  'site.contest_mode': '全局赛中一键熔断',
  'quota.shared_daily_limit': '公共模型池日上限',
  'quota.cbm_user_daily_limit': '单用户 CBM 核验日上限',
  'rate.mcp_token_rpm': 'MCP 单 Token RPM 限流',
  'cbm.min_fail_streak_bounds': 'CBM 连续失败阈值边界',
  'cbm.cooldown_seconds': 'CBM 冷却时长边界（秒）',
  'degrade.fallback_to_l0_on_quota_or_timeout': '配额/超时自动退化 L0',
};

export default {
  name: 'AiPolicyAdminPanel',
  data() {
    return {
      loading: false,
      saving: false,
      error: '',
      rules: [],
      auditDays: 30,
      auditItems: [],
      dialogVisible: false,
      editing: {
        ruleKey: '',
        enabled: true,
        valueText: '{}',
        reason: '',
      },
    };
  },
  mounted() {
    this.loadAll();
  },
  methods: {
    labelOf(key) {
      return RULE_LABELS[key] || key || '';
    },
    async loadAll() {
      this.loading = true;
      this.error = '';
      try {
        const [rulesRes, auditRes] = await Promise.all([
          aiApi.adminGetAiPolicyRules(),
          aiApi.adminGetAiPolicyAudit(this.auditDays),
        ]);
        const rulesData = rulesRes && rulesRes.data && rulesRes.data.data;
        const auditData = auditRes && auditRes.data && auditRes.data.data;
        this.rules = (rulesData && rulesData.rules) || [];
        this.auditItems = (auditData && auditData.items) || [];
      } catch (err) {
        this.error = (err && err.response && err.response.data && err.response.data.msg) || '加载风控策略失败';
      } finally {
        this.loading = false;
      }
    },
    async loadAudit() {
      try {
        const res = await aiApi.adminGetAiPolicyAudit(this.auditDays);
        const data = res && res.data && res.data.data;
        this.auditItems = (data && data.items) || [];
      } catch (err) {
        this.error = (err && err.response && err.response.data && err.response.data.msg) || '加载审计记录失败';
      }
    },
    openEdit(row) {
      this.editing = {
        ruleKey: row.ruleKey,
        enabled: !!row.enabled,
        valueText: row.valueJson || '{}',
        reason: '',
      };
      this.dialogVisible = true;
    },
    async saveRule() {
      let parsed;
      try {
        parsed = JSON.parse(this.editing.valueText);
      } catch (_) {
        this.$message.error('参数 JSON 格式无效');
        return;
      }
      this.saving = true;
      try {
        await aiApi.adminUpdateAiPolicyRule(this.editing.ruleKey, {
          value: parsed,
          enabled: this.editing.enabled,
          reason: this.editing.reason,
        });
        this.$message.success('策略已更新并写入审计日志');
        this.dialogVisible = false;
        await this.loadAll();
      } catch (err) {
        const msg = (err && err.response && err.response.data && err.response.data.msg) || '保存策略失败';
        this.$message.error(msg);
      } finally {
        this.saving = false;
      }
    },
  },
};
</script>

<style scoped>
.ai-policy-toolbar,
.ai-policy-audit-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.ai-policy-audit-header {
  margin-top: 24px;
}
.ai-policy-toolbar h3,
.ai-policy-audit-header h3 {
  margin: 0;
  font-size: 15px;
}
.ai-policy-alert {
  margin-bottom: 12px;
}
.ai-policy-name {
  font-weight: 500;
}
.ai-policy-key,
.ai-policy-json {
  font-size: 12px;
  color: #606266;
}
</style>
