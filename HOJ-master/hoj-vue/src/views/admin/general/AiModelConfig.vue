<template>
  <section class="ai-model-admin-page">
    <header class="ai-model-admin-header">
      <h2>{{ $t('m.AIPool_Page_Title') }}</h2>
      <p>{{ $t('m.AIPool_Page_Desc') }}</p>
    </header>
    <el-tabs v-model="activeTab">
      <el-tab-pane label="共享模型池配置" name="model">
        <AiSharedModelAdminPanel :default-expanded="true" />
      </el-tab-pane>
      <el-tab-pane label="观测看板" name="observability">
        <AiObservabilityPanel v-if="activeTab === 'observability'" />
      </el-tab-pane>
      <el-tab-pane label="风控策略与变更记录" name="policy">
        <AiPolicyAdminPanel v-if="activeTab === 'policy'" />
      </el-tab-pane>
    </el-tabs>
  </section>
</template>

<script>
import AiSharedModelAdminPanel from '@/components/oj/ai/AiSharedModelAdminPanel';
import AiObservabilityPanel from '@/components/admin/AiObservabilityPanel';
import AiPolicyAdminPanel from '@/components/admin/AiPolicyAdminPanel';

export default {
  name: 'AiModelConfig',
  components: { AiSharedModelAdminPanel, AiObservabilityPanel, AiPolicyAdminPanel },
  data() {
    return {
      activeTab: 'model',
    };
  },
};
</script>

<style scoped>
.ai-model-admin-page {
  max-width: 1080px;
}
.ai-model-admin-header {
  margin-bottom: 16px;
}
.ai-model-admin-header h2 {
  margin: 0;
  font-size: 20px;
  color: var(--text, #303133);
}
.ai-model-admin-header p {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--muted, #606266);
}
</style>
