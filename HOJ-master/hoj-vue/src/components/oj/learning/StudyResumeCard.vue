<template>
  <section v-if="showCard" class="study-resume" :class="{ 'is-standalone': standalone }">
    <template v-if="savedVisible">
      <div class="head">
        <span class="label">{{ isCurrentTarget ? '当前续学目标' : '继续上次自习' }}</span>
        <router-link v-if="!isCurrentTarget && targetRoute" :to="targetRoute" class="title title-link">
          {{ card.target.displayId ? '#' + card.target.displayId + ' ' : '' }}{{ card.target.title }}
        </router-link>
        <span v-else class="title">
          {{ card.target.displayId ? '#' + card.target.displayId + ' ' : '' }}{{ card.target.title }}
        </span>
        <span v-if="liveStatus" class="badge" :class="liveStatus.color">{{ liveStatus.text }}</span>
      </div>
      <p v-if="lastActionText" class="meta">{{ lastActionText }}</p>
      <p v-if="claimCount" class="meta">这段自习有 {{ claimCount }} 条已复核卡点可以直接接回去</p>
      <div class="actions">
        <router-link v-if="!isCurrentTarget && targetRoute" :to="targetRoute" class="el-button el-button--primary el-button--mini resume-jump-btn">
          继续该题
        </router-link>
        <el-button v-if="currentPid && !isCurrentTarget" size="mini" :disabled="busy" @click="makeCurrent">改为续学本题</el-button>
        <el-button size="mini" type="text" :disabled="busy" @click="clear">清除续学</el-button>
      </div>
    </template>
    <template v-else-if="staleVisible">
      <div class="head">
        <span class="label">续学提醒</span>
      </div>
      <p class="meta warn">原来的续学目标已经不可见，你可以重新指定一道题继续自习。</p>
      <div class="actions">
        <el-button v-if="currentPid" size="mini" type="primary" :disabled="busy" @click="makeCurrent">把本题设为续学目标</el-button>
        <el-button size="mini" type="text" :disabled="busy" @click="clear">清除续学</el-button>
      </div>
    </template>
    <template v-else-if="currentPid">
      <div class="head compact-head">
        <span class="label">还没有设置续学目标</span>
        <el-button size="mini" :disabled="busy" @click="makeCurrent">把本题设为续学目标</el-button>
      </div>
    </template>
    <template v-else-if="standalone">
      <div class="head compact-head">
        <div class="compact-copy">
          <span class="label">继续上次自习</span>
          <span class="meta-inline">在公开题目页点击「把本题设为续学目标」，下次可在此一键接回进度。</span>
        </div>
        <router-link to="/problem" class="el-button el-button--primary el-button--mini resume-jump-btn">去题库选题</router-link>
      </div>
    </template>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';
import { JUDGE_STATUS } from '@/common/constants';

const PROBLEM_KIND = 1;

export default {
  name: 'StudyResumeCard',
  props: {
    currentProblem: { type: Object, default: null },
    standalone: { type: Boolean, default: false },
    hideWhenEmpty: { type: Boolean, default: false },
  },
  data: () => ({ card: null, loaded: false, busy: false, error: '' }),
  computed: {
    signedIn() {
      return !!this.$store.getters.isAuthenticated;
    },
    uid() {
      return this.$store.getters.userInfo && this.$store.getters.userInfo.uid || '';
    },
    currentPid() {
      const p = this.currentProblem;
      if (!p || !p.id || Number(p.id) <= 0) return null;
      if (p.auth !== 1 || p.gid != null || p.isGroup) return null;
      const params = this.$route.params || {};
      const query = this.$route.query || {};
      if (params.contestID || params.groupID || query.vp) return null;
      return Number(p.id);
    },
    savedVisible() {
      const target = this.card && this.card.target;
      return !!target && target.available === 'OK' && !!target.title;
    },
    staleVisible() {
      return !this.savedVisible && !!(this.card && this.card.degraded === 'STALE_TARGET');
    },
    isCurrentTarget() {
      if (!this.savedVisible || !this.currentPid) return false;
      const target = this.card.target;
      return target.kind === PROBLEM_KIND && Number(target.id) === this.currentPid;
    },
    targetRoute() {
      if (!this.savedVisible) return null;
      const target = this.card.target;
      if (target.displayId) {
        return { name: 'ProblemDetails', params: { problemID: String(target.displayId) } };
      }
      return this.standalone ? null : { name: 'LearningWorkbench' };
    },
    showCard() {
      if (!this.signedIn || !this.loaded) return false;
      if (this.savedVisible || this.staleVisible || !!this.currentPid) return true;
      return this.standalone && !this.hideWhenEmpty;
    },
    liveStatus() {
      const live = this.card && this.card.liveStatus;
      if (!live || live.submitId == null) return null;
      const status = JUDGE_STATUS[String(live.status)] || {};
      return { text: '最新判题 ' + (status.short || live.status), color: status.color || 'gray' };
    },
    lastActionText() {
      const last = this.card && this.card.lastAction;
      if (!last || !last.eventAt) return '';
      return '最后一项操作发生在 ' + String(last.eventAt).replace('T', ' ');
    },
    claimCount() {
      const claims = this.card && this.card.claims;
      return Array.isArray(claims) ? claims.length : 0;
    },
  },
  watch: {
    uid() {
      this.load();
    },
    showCard: {
      immediate: true,
      handler(val) {
        this.$emit('visibility-change', val);
      },
    },
  },
  mounted() {
    this.load();
    this.$root.$on('hoj:practice-submitted', this.onPracticeSubmitted);
    this.$root.$on('hoj:study-resume-changed', this.load);
  },
  beforeDestroy() {
    this.$root.$off('hoj:practice-submitted', this.onPracticeSubmitted);
    this.$root.$off('hoj:study-resume-changed', this.load);
  },
  methods: {
    async load() {
      this.error = '';
      if (!this.signedIn) {
        this.card = null;
        this.loaded = false;
        return;
      }
      try {
        this.card = responseData(await api.studyResume({}));
      } catch (e) {
        this.card = null;
      } finally {
        this.loaded = true;
      }
    },
    async epoch() {
      const state = responseData(await api.studyResumeState());
      if (!state || state.resumeEpoch == null) throw new Error('当前账号暂时无法保存续学状态');
      return state.resumeEpoch;
    },
    async makeCurrent() {
      if (!this.currentPid) return;
      this.busy = true;
      this.error = '';
      try {
        const resumeEpoch = await this.epoch();
        await api.studyResumeSwitchTarget({
          resumeEpoch,
          targetKind: PROBLEM_KIND,
          targetId: String(this.currentPid),
        });
        await this.load();
        this.$root.$emit('hoj:study-resume-changed');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.busy = false;
      }
    },
    async clear() {
      this.busy = true;
      this.error = '';
      try {
        const resumeEpoch = await this.epoch();
        await api.studyResumeClearTarget(resumeEpoch);
        await this.load();
        this.$root.$emit('hoj:study-resume-changed');
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.busy = false;
      }
    },
    async onPracticeSubmitted(payload) {
      if (!payload || !payload.submitId || !this.isCurrentTarget || Number(payload.pid) !== this.currentPid) {
        return;
      }
      try {
        const resumeEpoch = await this.epoch();
        await api.studyResumeRecordAction({
          resumeEpoch,
          lastActionRef: 'submit:' + payload.submitId,
        });
        await this.load();
      } catch (_) {
      }
    },
  },
};
</script>

<style scoped>
.study-resume {
  margin: 0 0 10px;
  padding: 10px 12px;
  border: 1px solid var(--line, #d8e5eb);
  border-left: 3px solid var(--accent, #217c9e);
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  box-sizing: border-box;
}
.study-resume.is-standalone {
  margin: 0;
  padding: 12px 16px;
  border-radius: 14px;
  background: var(--surface, #ffffff);
}
.head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; }
.compact-head { align-items: center; justify-content: space-between; }
.compact-copy { display: flex; align-items: baseline; flex-wrap: wrap; gap: 6px 10px; min-width: 0; }
.meta-inline { font-size: 12px; color: var(--muted, #657c88); }
.label { font-size: 12px; color: var(--muted, #657c88); }
.title { font-weight: 600; word-break: break-all; color: var(--text, #233e4c); }
.title-link { color: var(--accent, #217c9e); text-decoration: none; }
.title-link:hover { text-decoration: underline; }
.badge { font-size: 12px; font-variant-numeric: tabular-nums; }
.badge.gray { color: var(--muted, #657c88); }
.badge.red { color: #d15b58; }
.badge.yellow { color: #c78b2a; }
.badge.green { color: #2b8a5b; }
.badge.purple { color: #676fc1; }
.meta { margin: 6px 0 0; font-size: 12px; color: var(--muted, #657c88); }
.meta.warn { color: #c78b2a; }
.actions { margin-top: 8px; display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.resume-jump-btn { text-decoration: none; }
.error { margin: 6px 0 0; font-size: 12px; color: #d15b58; }
</style>
