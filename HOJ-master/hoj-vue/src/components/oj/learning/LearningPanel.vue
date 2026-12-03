<template>
  <div class="learning-panel">
    <el-tabs v-model="tab">
      <el-tab-pane v-for="card in cards" :key="card.id" :label="card.title" :name="card.id"
        :class="{ 'learning-action-pane': ['notes', 'todo', 'timer'].includes(card.id) }" lazy>
        <LearningTool :kind="card.id" :active="tab === card.id" :export-problem="exportProblem" :read-code="readCode" />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script>
import { learningCards } from '@/common/learning';
import LearningTool from './LearningTool';

export default {
  components: { LearningTool },
  props: { showRecommendations: Boolean, exportProblem: Object, readCode: Function },
  data: () => ({ tab: 'scratchpad' }),
  computed: {
    cards() { return learningCards.filter(card => !card.practiceOnly || this.showRecommendations); },
  },
  watch: {
    showRecommendations(visible) {
      if (!visible && this.tab === 'recommend') this.tab = 'scratchpad';
    },
  },
};
</script>

<style scoped>
.learning-panel { min-width: 0; }
.learning-panel ::v-deep .el-tabs__header { margin: 0; padding-inline: 10px; }
.learning-panel ::v-deep .el-tabs__item { padding-inline: 7px; font-size: 13px; }
@media (max-width: 767px) {
  /* Let controls scroll above the floating AI assistant at the bottom of the page. */
  .learning-action-pane { padding-bottom: 88px; }
}
</style>
