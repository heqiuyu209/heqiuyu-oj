<template>
  <el-card shadow="never" class="shared-ai-admin-card">
    <div slot="header" class="shared-ai-head">
      <div>
        <strong><i class="el-icon-cpu" aria-hidden="true" /> {{ $t('m.AIPool_Card_Title') }}</strong>
        <small>{{ $t('m.AIPool_Card_Desc') }}</small>
      </div>
      <el-button type="text" @click="expanded = !expanded">{{ expanded ? $t('m.AIPool_Collapse') : $t('m.AIPool_Expand') }}</el-button>
    </div>

    <div class="shared-ai-summary" v-if="loaded">
      <el-tag size="small" :type="state.enabled && state.hasKey ? 'success' : 'info'">
        {{ state.enabled && state.hasKey ? $t('m.AIPool_Enabled_Tag', { model: state.model }) : $t('m.AIPool_Disabled_Tag') }}
      </el-tag>
      <span class="shared-ai-meta">{{ $t('m.AIPool_Daily_Limit_Meta', { limit: state.dailyLimit === 0 ? $t('m.AIPool_Unlimited') : $t('m.AIPool_Count_Unit', { n: state.dailyLimit }) }) }}</span>
      <span class="shared-ai-meta">{{ $t('m.AIPool_Today_Usage_Meta', { used: state.todayTotalUsed, users: state.todayActiveUsers }) }}</span>
    </div>

    <el-form v-if="expanded" label-position="top" class="shared-ai-form" @submit.native.prevent="save">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="shared-ai-alert" />
      <el-alert v-if="diagnostic" :title="diagnostic.text" :type="diagnostic.ok ? 'success' : 'error'" :closable="false" show-icon class="shared-ai-alert" />

      <div class="shared-ai-grid">
        <el-form-item :label="$t('m.AIPool_Enable_Switch')">
          <el-switch v-model="form.enabled" :disabled="saving || testing" />
        </el-form-item>
        <el-form-item :label="$t('m.AIPool_Daily_Limit_Label')">
          <el-input-number v-model="form.dailyLimit" :min="0" :max="10000" :step="5" :disabled="saving || testing" />
        </el-form-item>
      </div>

      <el-form-item :label="$t('m.AIPool_Base_Url_Label')">
        <el-input v-model="form.baseUrl" placeholder="https://api.deepseek.com/v1" :maxlength="512" :disabled="saving || testing" />
      </el-form-item>

      <div class="shared-ai-grid">
        <el-form-item :label="$t('m.AIPool_Api_Key_Label')">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" :maxlength="4096"
            :placeholder="state.hasKey ? $t('m.AIPool_Api_Key_Saved_PH') : $t('m.AIPool_Api_Key_Empty_PH')" :disabled="saving || testing || fetchingModels" />
        </el-form-item>
        <el-form-item :label="$t('m.AIPool_Model_Name_Label')">
          <div class="shared-model-picker">
            <el-select
              v-model="form.model"
              filterable
              :disabled="saving || testing || fetchingModels"
              :placeholder="modelOptions.length ? $t('m.AIPool_Model_Select_PH') : $t('m.AIPool_Model_Fetch_PH')"
              :no-data-text="$t('m.AIPool_Model_No_Data')"
              class="shared-model-select"
            >
              <el-option v-for="item in modelOptions" :key="item" :label="item" :value="item" />
            </el-select>
            <el-button
              size="small"
              icon="el-icon-refresh"
              :loading="fetchingModels"
              :disabled="saving || testing || !form.baseUrl.trim()"
              @click="fetchModels"
            >{{ $t('m.AIPool_Fetch_Models') }}</el-button>
          </div>
        </el-form-item>
      </div>

      <div class="shared-ai-actions">
        <el-button native-type="submit" type="primary" size="small" :loading="saving" :disabled="testing">{{ $t('m.AIPool_Save_Btn') }}</el-button>
        <el-button v-if="state.hasKey" size="small" :loading="testing" :disabled="saving" @click="test">{{ $t('m.AIPool_Test_Btn') }}</el-button>
        <el-button v-if="state.hasKey" type="text" size="small" :disabled="saving || testing" @click="remove">{{ $t('m.AIPool_Clear_Btn') }}</el-button>
      </div>
    </el-form>
  </el-card>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'AiSharedModelAdminPanel',
  props: {
    defaultExpanded: { type: Boolean, default: false },
  },
  data() {
    return {
      expanded: this.defaultExpanded,
      loaded: false,
      saving: false,
      testing: false,
      fetchingModels: false,
      availableModels: [],
      error: '',
      diagnostic: null,
      state: { enabled: false, baseUrl: '', model: '', hasKey: false, dailyLimit: 20, todayTotalUsed: 0, todayActiveUsers: 0 },
      form: { enabled: false, baseUrl: '', model: '', apiKey: '', dailyLimit: 20 },
    };
  },
  computed: {
    modelOptions() {
      const list = Array.isArray(this.availableModels) ? this.availableModels.slice() : [];
      if (this.form.model && !list.includes(this.form.model)) {
        list.unshift(this.form.model);
      }
      return list;
    },
  },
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
        this.$message.success(this.$t('m.AIPool_Save_Success'));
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
        this.diagnostic = { ok: true, text: this.$t('m.AIPool_Test_Success', { model: res.model || this.state.model }) };
      } catch (e) {
        this.diagnostic = { ok: false, text: errorMessage(e) };
      } finally {
        this.testing = false;
      }
    },
    async remove() {
      try {
        await this.$confirm(this.$t('m.AIPool_Confirm_Clear_Msg'), this.$t('m.AIPool_Confirm_Clear_Title'), { type: 'warning' });
      } catch (_) {
        return;
      }
      this.saving = true;
      this.error = '';
      this.diagnostic = null;
      try {
        this.applyState(responseData(await api.adminDeleteSharedAiModel()));
        this.availableModels = [];
        this.$message.success(this.$t('m.AIPool_Clear_Success'));
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.saving = false;
      }
    },
    async fetchModels() {
      if (this.fetchingModels || this.saving || this.testing) return;
      const baseUrl = (this.form.baseUrl || '').trim();
      if (!baseUrl) {
        this.error = this.$t('m.AIPool_Base_Url_Required');
        return;
      }
      this.fetchingModels = true;
      this.error = '';
      try {
        const res = responseData(await api.adminListSharedAiModels({ baseUrl, apiKey: this.form.apiKey || '' }));
        const models = Array.isArray(res && res.models) ? res.models : [];
        this.availableModels = models;
        if (models.length && !models.includes(this.form.model)) {
          this.form.model = models[0];
        }
        this.$message.success(this.$t('m.AIPool_Fetch_Models_Success', { count: models.length }));
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.fetchingModels = false;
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
.shared-model-picker { display: flex; align-items: center; gap: 8px; }
.shared-model-select { flex: 1 1 auto; min-width: 0; }
.shared-ai-actions { display: flex; align-items: center; gap: 10px; margin-top: 6px; }
@media (max-width: 720px) {
  .shared-ai-grid { grid-template-columns: 1fr; }
}
</style>
