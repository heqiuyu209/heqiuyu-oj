<template>
  <el-card shadow="never" class="shared-ai-admin-card">
    <div slot="header" class="shared-ai-head">
      <div>
        <strong><i class="el-icon-cpu" aria-hidden="true" /> 集训队公共 AI 模型池与日配额</strong>
        <small>开启后，未填写个人 API Key 的队员可直接免配置使用公共模型（个人 Key 始终优先且不占公共额度）。</small>
      </div>
      <el-button type="text" @click="expanded = !expanded">{{ expanded ? '收起配置' : '展开配置' }}</el-button>
    </div>

    <div class="shared-ai-summary" v-if="loaded">
      <el-tag size="small" :type="state.enabled && state.hasKey ? 'success' : 'info'">
        {{ state.enabled && state.hasKey ? '已启用公共模型：' + state.model : '未启用' }}
      </el-tag>
      <span class="shared-ai-meta">每人每日额度：{{ state.dailyLimit === 0 ? '不限' : state.dailyLimit + ' 次' }}</span>
      <span class="shared-ai-meta">今日全队消耗：{{ state.todayTotalUsed }} 次（{{ state.todayActiveUsers }} 位队员）</span>
    </div>

    <el-form v-if="expanded" label-position="top" class="shared-ai-form" @submit.native.prevent="save">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="shared-ai-alert" />
      <el-alert v-if="diagnostic" :title="diagnostic.text" :type="diagnostic.ok ? 'success' : 'error'" :closable="false" show-icon class="shared-ai-alert" />

      <div class="shared-ai-grid">
        <el-form-item label="启用公共模型池">
          <el-switch v-model="form.enabled" :disabled="saving || testing" />
        </el-form-item>
        <el-form-item label="每人每日额度（0 表示不限）">
          <el-input-number v-model="form.dailyLimit" :min="0" :max="10000" :step="5" :disabled="saving || testing" />
        </el-form-item>
      </div>

      <el-form-item label="API 基础地址（HTTPS，省略 /chat/completions）">
        <el-input v-model="form.baseUrl" placeholder="https://api.deepseek.com/v1" :maxlength="512" :disabled="saving || testing" />
      </el-form-item>

      <div class="shared-ai-grid">
        <el-form-item label="模型名称">
          <el-input v-model="form.model" placeholder="deepseek-chat" :maxlength="120" :disabled="saving || testing" />
        </el-form-item>
        <el-form-item label="API Key（后端 AES-GCM 加密保存）">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" :maxlength="4096"
            :placeholder="state.hasKey ? '已保存，留空保留原密钥' : '填写团队公共 API Key'" :disabled="saving || testing" />
        </el-form-item>
      </div>

      <div class="shared-ai-actions">
        <el-button native-type="submit" type="primary" size="small" :loading="saving" :disabled="testing">保存公共模型</el-button>
        <el-button v-if="state.hasKey" size="small" :loading="testing" :disabled="saving" @click="test">测试连接</el-button>
        <el-button v-if="state.hasKey" type="text" size="small" :disabled="saving || testing" @click="remove">清空配置</el-button>
      </div>
    </el-form>
  </el-card>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'AiSharedModelAdminPanel',
  data: () => ({
    expanded: false,
    loaded: false,
    saving: false,
    testing: false,
    error: '',
    diagnostic: null,
    state: { enabled: false, baseUrl: '', model: '', hasKey: false, dailyLimit: 20, todayTotalUsed: 0, todayActiveUsers: 0 },
    form: { enabled: false, baseUrl: '', model: '', apiKey: '', dailyLimit: 20 },
  }),
  created() {
    this.load();
  },
  methods: {
    applyState(data) {
      this.state = data;
      this.form = {
        enabled: !!data.enabled,
        baseUrl: data.baseUrl || '',
        model: data.model || '',
        apiKey: '',
        dailyLimit: data.dailyLimit != null ? Number(data.dailyLimit) : 20,
      };
      this.loaded = true;
    },
    async load() {
      this.error = '';
      try {
        this.applyState(responseData(await api.adminGetSharedAiModel()));
      } catch (e) {
        this.error = errorMessage(e);
      }
    },
    async save() {
      if (this.saving || this.testing) return;
      this.saving = true;
      this.error = '';
      this.diagnostic = null;
      try {
        this.applyState(responseData(await api.adminSaveSharedAiModel({ ...this.form })));
        this.$message.success('团队公共模型配置已保存');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.saving = false;
      }
    },
    async test() {
      if (this.saving || this.testing) return;
      this.testing = true;
      this.error = '';
      this.diagnostic = null;
      try {
        const res = responseData(await api.adminTestSharedAiModel());
        this.diagnostic = { ok: true, text: '连接成功 · 模型 ' + (res.model || this.state.model) };
      } catch (e) {
        this.diagnostic = { ok: false, text: errorMessage(e) };
      } finally {
        this.testing = false;
      }
    },
    async remove() {
      try {
        await this.$confirm('清空后将立即关闭团队公共模型，未填个人 Key 的队员无法使用公共额度。', '清空公共模型', { type: 'warning' });
      } catch (_) {
        return;
      }
      this.saving = true;
      this.error = '';
      this.diagnostic = null;
      try {
        this.applyState(responseData(await api.adminDeleteSharedAiModel()));
        this.$message.success('团队公共模型配置已清空');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.saving = false;
      }
    },
  },
};
</script>

<style scoped>
.shared-ai-admin-card { margin-bottom: 18px; border-radius: 8px; }
.shared-ai-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.shared-ai-head strong { display: block; font-size: 15px; color: var(--text, #303133); }
.shared-ai-head small { display: block; margin-top: 4px; color: var(--muted, #606266); font-size: 12px; }
.shared-ai-summary { display: flex; align-items: center; flex-wrap: wrap; gap: 14px; font-size: 13px; color: var(--muted, #606266); }
.shared-ai-form { margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--line, #ebeef5); }
.shared-ai-alert { margin-bottom: 12px; }
.shared-ai-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
.shared-ai-actions { display: flex; align-items: center; gap: 10px; margin-top: 6px; }
@media (max-width: 720px) {
  .shared-ai-grid { grid-template-columns: 1fr; }
}
</style>
