<template>
  <section v-if="visible" class="study-resume">
    <div class="head">
      <span class="label">继续上次自习</span>
      <span class="title">{{ card.target.title }}</span>
      <span v-if="liveStatus" class="badge" :class="liveStatus.color">{{ liveStatus.text }}</span>
    </div>
    <p v-if="lastActionText" class="meta">{{ lastActionText }}</p>
    <p v-if="claimCount" class="meta">这段自习有 {{ claimCount }} 条已复核卡点可以直接接回去</p>
    <p v-if="staleNote" class="meta warn">{{ staleNote }}</p>
    <div class="actions">
      <el-button size="mini" :disabled="busy" @click="makeCurrent">把本题设为续学目标</el-button>
      <el-button size="mini" type="text" :disabled="busy" @click="clear">清除续学</el-button>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
  </section>
</template>

<script>
/**
 * 续学接续卡片。
 *
 * 只读取 study_resume 的当前快照，不做任何隐式写入：只有用户点“设为续学目标”或“清除续学”
 * 才发写请求，且写入必须带 resumeEpoch，由后端做 CAS，避免乱序回包把状态写脏。
 * 未登录、不在题目页、后端返回降级（无快照 / 目标不可见）时整卡不渲染，不打扰用户。
 */
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';
import { JUDGE_STATUS } from '@/common/constants';

const PROBLEM_KIND = 1;
const PROBLEM_ID = /^[1-9][0-9]{0,17}$/;

export default {
  data: () => ({ card: null, busy: false, error: '' }),
  computed: {
    targetId() {
      const params = this.$route.params || {};
      const value = String(params.problemID || '');
      return PROBLEM_ID.test(value) ? value : null;
    },
    signedIn() {
      return !!this.$store.getters.isAuthenticated;
    },
    visible() {
      const target = this.card && this.card.target;
      return !!target && target.available === 'OK' && !!target.title;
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
      return '最后一项操作发生在 ' + last.eventAt;
    },
    claimCount() {
      const claims = this.card && this.card.claims;
      return Array.isArray(claims) ? claims.length : 0;
    },
    staleNote() {
      return this.card && this.card.degraded === 'STALE_TARGET' ? '原来的续学目标已经不可见，进度仍保留着' : '';
    },
  },
  watch: {
    targetId() {
      this.load();
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.card = null;
      this.error = '';
      if (!this.signedIn || !this.targetId) return;
      try {
        this.card = responseData(await api.studyResume({ targetKind: PROBLEM_KIND, targetId: this.targetId }));
      } catch (e) {
        // 无权限、无快照或后端未开放都属于正常情况，静默不显示。
        this.card = null;
      }
    },
    async epoch() {
      const state = responseData(await api.studyResumeState());
      if (!state || state.resumeEpoch == null) throw new Error('当前账号暂时无法保存续学状态');
      return state.resumeEpoch;
    },
    async makeCurrent() {
      this.busy = true;
      this.error = '';
      try {
        const resumeEpoch = await this.epoch();
        await api.studyResumeSwitchTarget({ resumeEpoch, targetKind: PROBLEM_KIND, targetId: this.targetId });
        await this.load();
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
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.busy = false;
      }
    },
  },
};
</script>

<style scoped>
.study-resume {
  margin: 0 0 10px;
  padding: 10px 12px;
  border: 1px solid #ebeef5;
  border-left: 3px solid #409eff;
  border-radius: 4px;
  background: #fafcff;
  box-sizing: border-box;
}
.head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; }
.label { font-size: 12px; color: #909399; }
.title { font-weight: 600; word-break: break-all; }
.badge { font-size: 12px; font-variant-numeric: tabular-nums; }
.badge.gray { color: #909399; }
.badge.red { color: #f56c6c; }
.badge.yellow { color: #e6a23c; }
.badge.green { color: #67c23a; }
.badge.purple { color: #676fc1; }
.meta { margin: 6px 0 0; font-size: 12px; color: #606266; }
.meta.warn { color: #e6a23c; }
.actions { margin-top: 8px; display: flex; align-items: center; gap: 6px; }
.error { margin: 6px 0 0; font-size: 12px; color: #f56c6c; }
</style>
