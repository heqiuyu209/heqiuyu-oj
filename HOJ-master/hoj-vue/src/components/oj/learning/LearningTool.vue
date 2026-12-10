<template>
  <div class="learning-tool" :class="{ 'standalone-tool': standalone, 'tiled-note': tiled && kind === 'notes' }">
    <ProblemScratchpad v-if="kind === 'scratchpad'" :active="active || standalone" />
    <LearningProblemNotes v-else-if="kind === 'notes'" :notes-key="notesKey" :active="active || standalone"
      :problem="exportProblem" :read-code="readCode" :allow-ai="!!viewerUid && !$route.params.contestID" />
    <template v-else-if="kind === 'todo'">
      <LearningTodoList :key="todoKey + ':' + $store.getters.authEpoch" :uid="$route.params.contestID ? null : viewerUid"
        :storage-key="todoKey" :legacy-plan-key="legacyPlanKey" :active="active" />
    </template>
    <LearningPomodoro v-else-if="kind === 'timer'" :storage-key="timerKey" />
    <LearningClaimList v-else-if="kind === 'claims'" :active="active || standalone" />
    <ProblemSampleVisualizer v-else-if="kind === 'visualizer'" :problem="exportProblem" :active="active || standalone" />
    <template v-else-if="kind === 'recommend'">
      <LearningRecommendations v-if="viewerUid" :uid="viewerUid" compact />
      <el-button v-else type="text" @click="login">登录查看推荐</el-button>
    </template>
  </div>
</template>

<script>
import { draftKey, problemWorkspaceKey } from '@/common/learning';
import ProblemScratchpad from '@/components/oj/problem/ProblemScratchpad';
import LearningProblemNotes from './LearningProblemNotes';
import LearningTodoList from './LearningTodoList';
import LearningPomodoro from './LearningPomodoro';
import { pomodoroKey } from '@/common/pomodoro';
import LearningRecommendations from './LearningRecommendations';
import LearningClaimList from './LearningClaimList';
import ProblemSampleVisualizer from '@/components/oj/problem/ProblemSampleVisualizer';

export default {
  components: {
    ProblemScratchpad, LearningProblemNotes, LearningTodoList, LearningPomodoro, LearningRecommendations,
    LearningClaimList, ProblemSampleVisualizer,
  },
  props: {
    kind: { type: String, required: true }, active: Boolean, standalone: Boolean, tiled: Boolean,
    exportProblem: Object, readCode: Function,
  },
  computed: {
    viewerUid() {
      const { userInfo, isAuthenticated } = this.$store.getters;
      return isAuthenticated ? userInfo.uid : null;
    },
    notesKey() { return 'notes:' + problemWorkspaceKey(this.viewerUid, this.$route); },
    legacyPlanKey() { return 'notes:' + draftKey(this.viewerUid, this.$route.params); },
    todoKey() {
      const { contestID, groupID } = this.$route.params;
      return 'todos:' + draftKey(this.viewerUid, contestID ? { contestID, groupID } : {});
    },
    timerKey() { return pomodoroKey(this.viewerUid); },
  },
  methods: {
    login() { this.$store.dispatch('changeModalStatus', { mode: 'login', visible: true }); },
  },
};
</script>

<style scoped>
.learning-tool { min-width: 0; }
.standalone-tool { padding: 14px; box-sizing: border-box; }
.standalone-tool ::v-deep .learning-pomodoro { gap: 12px; }
.standalone-tool ::v-deep .pomodoro-dial { width: min(100%, 132px); }
.tiled-note { height: 100%; display: flex; flex-direction: column; }
.tiled-note ::v-deep .learning-note-editor { flex: 1; min-height: 130px; grid-template-rows: max-content minmax(0, 1fr); }
.tiled-note ::v-deep .CodeMirror { height: 100%; min-height: 0; }
</style>
