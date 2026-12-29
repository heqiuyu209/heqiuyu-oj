<template>
  <section v-if="available" class="programming-vp-entry" aria-label="虚拟参赛">
    <div class="vp-entry-controls">
      <strong>虚拟参赛</strong>
      <el-button v-if="run" size="small" :type="active ? 'primary' : 'default'" @click="openRun(run)">
        {{ active ? '继续 VP' : '查看上轮' }}
      </el-button>
      <template v-if="!active && info">
        <template v-if="info.cfContestId">
          <el-select v-if="info.accounts.length > 1" v-model="accountId" size="small" aria-label="CF 账号">
            <el-option v-for="account in info.accounts" :key="account.id" :label="account.handle" :value="account.id" />
          </el-select>
          <el-button size="small" type="primary" :disabled="!accountId" @click="openCodeforces">去 CF 开始 VP ↗</el-button>
          <el-button size="small" :disabled="!accountId" :loading="starting" @click="start">同步 CF VP</el-button>
        </template>
        <template v-else>
          <label v-if="kind === 'training'" class="vp-duration">
            <el-input-number v-model="minutes" size="small" :min="1" :max="1440" :precision="0" :controls="false" aria-label="VP 时长" />
            <span>分钟</span>
          </label>
          <span v-else class="vp-entry-feedback">{{ info.minutes }} 分钟</span>
          <el-button type="primary" size="small" :loading="starting" @click="start">{{ run ? '再练一轮' : '开始 VP' }}</el-button>
        </template>
      </template>
    </div>
    <p v-if="info && info.cfContestId && !active" class="vp-entry-feedback">
      {{ accountId ? '在 CF 开始虚拟参赛。首条提交可查询后，CDUTETC OJ 会按 CF 的开赛时间计时。' : '在账号设置验证 CF 账号后可同步源站 VP。' }}
    </p>
    <p v-if="error" class="vp-entry-feedback vp-entry-error" role="status">{{ error }}</p>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage, requestId } from '@/common/objective';

export default {
  props: {
    kind: { type: String, required: true },
    targetId: { type: [Number, String], required: true },
    eligible: { type: Boolean, default: true },
  },
  data: () => ({ info: null, run: null, minutes: 120, accountId: null, error: '', starting: false, sourceOpened: false, nonce: null, request: 0, clock: Date.now() }),
  computed: {
    available() { return this.eligible && this.$store.getters.isAuthenticated; },
    identity() { return [this.kind, this.targetId, this.available, this.$store.getters.userInfo.uid].join(':'); },
    active() { return this.run && this.run.serverNow + this.clock - this.receivedAt < this.run.endsAt; },
  },
  watch: {
    identity: { immediate: true, handler() { this.load(); } },
  },
  mounted() {
    this.timer = window.setInterval(() => { this.clock = Date.now(); }, 1000);
    window.addEventListener('focus', this.checkSource);
  },
  beforeDestroy() {
    this.request++;
    clearInterval(this.timer);
    window.removeEventListener('focus', this.checkSource);
  },
  methods: {
    async load() {
      const request = ++this.request;
      this.info = null;
      this.run = null;
      this.error = '';
      this.starting = false;
      this.sourceOpened = false;
      this.nonce = null;
      if (!this.available) return;
      try {
        const info = responseData(await api.programmingVirtualCurrent(this.kind, this.targetId));
        if (request !== this.request) return;
        this.info = info;
        this.run = info.run;
        this.receivedAt = this.clock = Date.now();
        this.minutes = info.minutes || 120;
        this.accountId = info.accounts.length ? info.accounts[0].id : null;
      } catch (error) {
        if (request === this.request) this.error = errorMessage(error);
      }
    },
    openCodeforces() {
      this.sourceOpened = true;
      window.open('https://codeforces.com/contest/' + this.info.cfContestId, '_blank', 'noopener,noreferrer');
    },
    checkSource() {
      if (this.sourceOpened) {
        this.sourceOpened = false;
        this.start();
      }
    },
    async start() {
      if (this.starting || !this.available || !this.info) return;
      const request = this.request;
      this.starting = true;
      this.error = '';
      this.nonce = this.nonce || requestId();
      try {
        const run = responseData(await api.startProgrammingVirtual(this.kind, this.targetId, {
          requestId: this.nonce,
          minutes: this.minutes,
          accountId: this.accountId,
        }));
        if (request !== this.request) return;
        this.run = run;
        this.receivedAt = this.clock = Date.now();
        this.nonce = null;
        this.openRun(run);
      } catch (error) {
        if (request === this.request) this.error = errorMessage(error);
      } finally {
        if (request === this.request) this.starting = false;
      }
    },
    openRun(run) {
      window.dispatchEvent(new Event('hoj-ai-access-changed'));
      this.$router.push({ name: 'ProgrammingVirtualRun', params: { runID: run.id } });
    },
  },
};
</script>

<style scoped>
.programming-vp-entry { padding: 12px 0; }
.vp-entry-controls, .vp-duration { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.vp-entry-controls .el-button { margin: 0; }
.vp-duration .el-input-number { width: 78px; }
.vp-entry-feedback { color: var(--muted, #637b8b); font-size: 13px; margin: 8px 0 0; }
span.vp-entry-feedback { margin: 0; }
.vp-entry-error { color: var(--danger, #d64040); }
</style>
