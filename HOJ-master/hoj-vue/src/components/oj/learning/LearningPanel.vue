<template>
  <div class="learning-panel">
    <StudyResumeCard :current-problem="exportProblem" />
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
import StudyResumeCard from './StudyResumeCard';

export default {
  components: { LearningTool, StudyResumeCard },
  props: { showRecommendations: Boolean, showVisualizer: { type: Boolean, default: true }, exportProblem: Object, readCode: Function },
  data: () => ({ tab: 'scratchpad' }),
  computed: {
    cards() {
      return learningCards.filter(card =>
        (!card.practiceOnly || this.showRecommendations) &&
        (!card.programmingOnly || this.showVisualizer));
    },
  },
  watch: {
    showRecommendations(visible) {
      if (!visible && this.tab === 'recommend') this.tab = 'scratchpad';
    },
    showVisualizer(visible) {
      if (!visible && this.tab === 'visualizer') this.tab = 'scratchpad';
    },
  },
  methods: {
    openTab(id) {
      if (this.cards.some(card => card.id === id)) this.tab = id;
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
