<template>
  <div class="collection-page">
    <p v-if="error" class="vp-error" role="status">{{ error }}</p>
    <el-button v-if="error && !run" size="small" @click="load">重新加载</el-button>
    <div v-if="run">
      <header class="collection-heading">
        <div><h1>{{ run.title }}</h1><p>虚拟参赛 · 不计 Rating</p></div>
        <strong class="vp-clock" role="timer">{{ remaining > 0 ? countdown : '本轮已结束' }}</strong>
      </header>
      <el-card shadow="never" class="vp-card">
        <div class="vp-card-controls">
          <strong>{{ run.mode === 1 ? '总分 ' + run.result.score : '已通过 ' + run.result.solved + ' / ' + run.problems.length }}</strong>
          <span v-if="run.cfContestId">CF · {{ run.cfHandle }}</span>
          <el-button v-if="run.cfContestId" size="small" :loading="synchronizing" @click="sync">同步 CF 提交</el-button>
          <el-button v-else size="small" :loading="loading" @click="load">刷新成绩</el-button>
          <span v-if="run.cfContestId && remaining > 0" class="vp-hojkit-tip">点开题目即可通过 CDUTETC Kit 扩展直接提交并自动回写 VP 榜</span>
        </div>
        <el-table :data="run.problems" row-key="slotId" size="small">
          <el-table-column prop="displayId" label="题号" min-width="104" />
          <el-table-column label="题目" min-width="175">
            <template slot-scope="{ row }">
              <router-link :to="localProblem(row)">{{ row.title }}</router-link>
            </template>
          </el-table-column>
          <el-table-column label="本轮状态" min-width="126">
            <template slot-scope="{ row }">{{ problemStatus(row.slotId) }}</template>
          </el-table-column>
          <el-table-column v-if="run.cfContestId" label="提交" min-width="112">
            <template slot-scope="{ row }">
              <a :href="cfProblem(row)" target="_blank" rel="noopener noreferrer">去 CF ↗</a>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
      <UpsolveReviewCard
        v-if="run.state === 'ENDED' || remaining <= 0"
        source-type="VP"
        :source-id="run.id"
      />
      <el-tabs>
        <el-tab-pane label="本轮提交">
          <el-table :data="run.submissions.slice().reverse()" size="small" empty-text="本轮暂无提交">
            <el-table-column label="题目" min-width="90"><template slot-scope="{ row }">{{ displayIds[row.slotId] }}</template></el-table-column>
            <el-table-column label="结果" min-width="110"><template slot-scope="{ row }">{{ verdict(row.status) }}</template></el-table-column>
            <el-table-column prop="language" label="语言" min-width="122" />
            <el-table-column label="提交用时" min-width="100"><template slot-scope="{ row }">{{ formatTime(row.elapsedSeconds) }}</template></el-table-column>
            <el-table-column v-if="run.cfContestId" label="CF 记录" min-width="112">
              <template slot-scope="{ row }"><a :href="'https://codeforces.com/contest/' + run.cfContestId + '/submission/' + row.cfSubmitId" target="_blank" rel="noopener noreferrer">#{{ row.cfSubmitId }}</a></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="VP 榜">
          <el-table :data="run.rank" size="small">
            <el-table-column prop="rank" label="排名" width="76" />
            <el-table-column label="选手" min-width="118"><template slot-scope="{ row }">{{ row.username }}{{ row.mine ? '（我）' : '' }}</template></el-table-column>
            <el-table-column prop="score" :label="run.mode === 1 ? '得分' : '通过数'" min-width="88" />
            <el-table-column label="用时" min-width="100"><template slot-scope="{ row }">{{ formatTime(row.seconds) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script>
import api from '@/common/api';
import { JUDGE_STATUS } from '@/common/constants';
import { responseData, errorMessage } from '@/common/objective';
import UpsolveReviewCard from '@/components/oj/learning/UpsolveReviewCard.vue';

export default {
  name: 'ProgrammingVirtualRun',
  components: { UpsolveReviewCard },
  data: () => ({ run: null, error: '', loading: false, synchronizing: false, clock: 0, receivedAt: 0, request: 0 }),
  computed: {
    remaining() { return this.run ? Math.max(0, Math.ceil((this.run.endsAt - this.run.serverNow - this.clock + this.receivedAt) / 1000)) : 0; },
    countdown() { return this.formatTime(this.remaining); },
    displayIds() {
      return Object.fromEntries(this.run.problems.map(problem => [problem.slotId, problem.displayId]));
    },
  },
  watch: {
    '$route.params.runID': { immediate: true, handler() { this.request++; this.run = null; this.loading = false; this.synchronizing = false; this.load(); } },
    remaining(next, previous) {
      if (previous > 0 && next === 0) window.dispatchEvent(new Event('hoj-ai-access-changed'));
    },
  },
  mounted() {
    this.clockTimer = setInterval(() => { this.clock = performance.now(); }, 1000);
    this.refreshTimer = setInterval(() => {
      if (!document.hidden && this.run && (this.remaining > 0 || this.run.submissions.some(row => this.pending(row.status)))) this.load();
    }, 7000);
    document.addEventListener('visibilitychange', this.onVisibilityChange);
  },
  beforeDestroy() {
    this.request++;
    clearInterval(this.clockTimer);
    clearInterval(this.refreshTimer);
    document.removeEventListener('visibilitychange', this.onVisibilityChange);
  },
  methods: {
    onVisibilityChange() {
      if (!document.hidden && this.run) this.load();
    },
    async load() { return this.refresh(false); },
    async sync() { return this.refresh(true); },
    async refresh(sync) {
      if (this.loading || this.synchronizing) return;
      const request = ++this.request;
      const id = this.$route.params.runID;
      this[sync ? 'synchronizing' : 'loading'] = true;
      this.error = '';
      try {
        const response = sync ? await api.syncProgrammingVirtual(id) : await api.programmingVirtualRun(id);
        if (request !== this.request) return;
        this.run = responseData(response);
        this.clock = this.receivedAt = performance.now();
      } catch (error) {
        if (request === this.request) this.error = errorMessage(error);
      } finally {
        if (request === this.request) {
          this.loading = false;
          this.synchronizing = false;
        }
      }
    },
    cfProblem(row) {
      const prefix = 'CF-' + this.run.cfContestId;
      return 'https://codeforces.com/contest/' + this.run.cfContestId + '/problem/' + encodeURIComponent(row.problemId.slice(prefix.length));
    },
    localProblem(row) {
      const training = this.run.kind === 'training';
      const name = training ? (this.run.groupId == null ? 'TrainingFullProblemDetails' : 'GroupTrainingFullProblemDetails') : 'ContestFullProblemDetails';
      const params = { problemID: row.displayId };
      params[training ? 'trainingID' : 'contestID'] = this.run.targetId;
      if (this.run.groupId != null) params.groupID = this.run.groupId;
      return { name, params, query: { vp: this.run.id } };
    },
    pending(status) { return status == null || [5, 6, 7, 9].includes(status); },
    verdict(status) {
      if (status === 0) return '通过';
      if (this.pending(status)) return '评测中';
      return JUDGE_STATUS[status]?.name || '待核对';
    },
    problemStatus(slotId) {
      const submissions = this.run.submissions.filter(row => row.slotId === slotId);
      if (submissions.some(row => row.status === 0)) return '已通过';
      return submissions.length ? this.verdict(submissions[submissions.length - 1].status) : '待提交';
    },
    formatTime(seconds) {
      const value = Math.max(0, Number(seconds) || 0);
      return [Math.floor(value / 3600), Math.floor(value / 60) % 60, Math.floor(value) % 60]
        .map(part => String(part).padStart(2, '0')).join(':');
    },
  },
};
</script>

<style scoped>
.vp-clock { font-size: 21px; font-variant-numeric: tabular-nums; color: var(--accent, #2186a2); white-space: nowrap; }
.vp-card { margin-bottom: 14px; }
.vp-card-controls { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; margin-bottom: 8px; }
.vp-hojkit-tip { font-size: 12px; color: var(--muted, #68828f); }
.vp-error { color: var(--danger, #d64040); }
</style>
