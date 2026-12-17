<template>
  <section class="ai-model-admin-page">
    <header class="ai-model-admin-header">
      <h2>{{ $t('m.AIPool_Page_Title') }}</h2>
      <p>{{ $t('m.AIPool_Page_Desc') }}</p>
    </header>
    <AiSharedModelAdminPanel :default-expanded="true" />
  </section>
</template>

<script>
import AiSharedModelAdminPanel from '@/components/oj/ai/AiSharedModelAdminPanel';

export default {
  name: 'AiModelConfig',
  components: { AiSharedModelAdminPanel },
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
