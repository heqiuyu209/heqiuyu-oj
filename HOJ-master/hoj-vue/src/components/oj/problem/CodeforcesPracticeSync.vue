<template>
  <div class="cf-record-sync">
    <el-select v-if="accounts.length > 1" v-model="accountId" class="cf-sync-account" size="small"
      aria-label="Codeforces 账号" :disabled="loading" @change="schedule">
      <el-option v-for="account in accounts" :key="account.id" :label="account.handle" :value="account.id" />
    </el-select>
    <div class="cf-sync-controls">
      <a v-if="submitUrl && allowSync" :href="submitUrl" target="_blank" rel="noopener noreferrer"
        class="el-button el-button--default el-button--small">去 CF 提交 <i class="el-icon-top-right" aria-hidden="true" /></a>
      <template v-if="selected">
        <el-button v-if="allowSync" size="small" :loading="requesting" :disabled="loading || waiting && !scope" @click="refresh(true)">同步 CF 记录</el-button>
        <CodeforcesBrowserSubmit
          v-if="browserSubmit"
          :problem="problem" :account="selected" :scope="scope" :code="code" :language="language" :disabled="disabled || loading"
          @synced="submissionSynced"
        />
        <span v-if="!allowSync && !browserSubmit" class="cf-sync-disabled">当前管理员未开放 CF 同步或插件提交</span>
      </template>
      <span v-else-if="loading" role="status">正在读取关联账号</span>
      <el-button v-else-if="error" size="small" @click="refresh()">重新读取账号</el-button>
      <router-link v-else :to="{ name: 'Setting' }" class="cf-bind-guide">未绑定已验证 CF 账号，点击前往「设置 → 跨平台账号关联」</router-link>
    </div>
    <p v-if="error" class="cf-sync-error" role="alert">{{ error }}</p>
    <p v-else-if="status" role="status">{{ status }}</p>
    <p v-if="latest" class="cf-last-submission">
      <span>最近 CF 提交</span>
      <a :href="latest.url" target="_blank" rel="noopener noreferrer">#{{ latest.id }}</a>
      <strong :class="{ accepted: latest.verdict === 'OK' }">{{ latestVerdict }}</strong>
    </p>
  </div>
</template>

<script>
import api from '@/common/api';
import { codeforcesVerdictLabel } from '@/common/externalApi';
import { errorMessage, responseData } from '@/common/objective';
import CodeforcesBrowserSubmit from './CodeforcesBrowserSubmit.vue';

export default {
  name: 'CodeforcesPracticeSync',
  components: { CodeforcesBrowserSubmit },
  props: {
    problem: { type: String, required: true },
    submitUrl: { type: String, default: '' },
    scope: { type: Object, default: null },
    allowSync: { type: Boolean, default: true },
    browserSubmit: Boolean,
    code: { type: String, default: '' },
    language: { type: String, default: '' },
    disabled: Boolean,
  },
  data: () => ({ accounts: [], accountId: null, browserReceiptId: null, manualSyncAccountId: null, loading: false, requesting: false, error: '', timer: null, disposed: false }),
  computed: {
    userHome() { return { name: 'UserHome', query: { username: this.$store.getters.userInfo.username } }; },
    selected() { return this.accounts.find(account => account.id === this.accountId); },
    latest() {
      const submission = !this.scope && this.selected && this.selected.latestSubmission;
      return submission && (!this.browserSubmit || String(submission.id) !== this.browserReceiptId) ? submission : null;
    },
    latestVerdict() { return this.latest && codeforcesVerdictLabel(this.latest.verdict); },
    waiting() {
      const account = this.selected;
      return !!account && (account.projectionPending || account.scheduledSoon || ['QUEUED', 'RUNNING'].includes(account.syncState));
    },
    status() {
      if (!this.selected || this.manualSyncAccountId !== this.selected.id) return '';
      const { syncState, projectionPending, scheduledSoon } = this.selected;
      const progress = { QUEUED: '等待同步 CF 记录', RUNNING: '正在同步 CF 记录', BACKOFF: 'CF 同步稍后重试' }[syncState];
      if (progress) return progress;
      if (projectionPending) return '正在更新本站结果';
      return scheduledSoon ? '等待同步 CF 记录' : '';
    },
  },
  created() { this.refresh(); },
  beforeDestroy() { this.disposed = true; clearTimeout(this.timer); },
  methods: {
    submissionSynced(remoteId) {
      this.browserReceiptId = remoteId ? String(remoteId) : null;
      this.$emit('synced');
      this.refresh();
    },
    current(authEpoch) { return !this.disposed && authEpoch === this.$store.getters.authEpoch; },
    schedule() {
      clearTimeout(this.timer);
      if (this.waiting || this.selected && this.selected.syncState === 'BACKOFF') this.timer = setTimeout(() => this.refresh(), 10000);
    },
    async refresh(requestSync = false) {
      if (this.loading || this.disposed || requestSync && (!this.selected || this.waiting && !this.scope)) return;
      const authEpoch = this.$store.getters.authEpoch;
      clearTimeout(this.timer);
      this.loading = true;
      this.requesting = requestSync;
      if (requestSync) this.manualSyncAccountId = this.accountId;
      this.error = '';
      try {
        const config = { hojInlineError: true, params: this.scope ? {} : { cfProblem: this.problem } };
        const previous = this.selected && this.selected.projectionAt;
        const response = requestSync
          ? await api.requestCodeforcesSync(this.accountId, { problem: this.problem, ...this.scope }, config)
          : await api.codeforcesSyncState(config);
        const result = responseData(response);
        if (!this.current(authEpoch)) return;
        this.accounts = result.accounts.filter(account => account.platform === 'CODEFORCES' && account.verified);
        if (!this.selected) this.accountId = this.accounts.length ? this.accounts[0].id : null;
        if (this.selected && !this.selected.projectionPending && this.selected.projectionAt && this.selected.projectionAt !== previous) {
          this.$emit('synced');
        }
      } catch (error) {
        if (this.current(authEpoch) && (!this.selected || this.manualSyncAccountId === this.accountId)) {
          this.error = errorMessage(error);
        }
      } finally {
        if (this.current(authEpoch)) {
          this.loading = false;
          this.requesting = false;
          if (this.manualSyncAccountId === this.accountId && !this.waiting && this.selected?.syncState !== 'BACKOFF') {
            this.manualSyncAccountId = null;
          }
          this.schedule();
        }
      }
    },
  },
};
</script>

<style scoped>
.cf-record-sync { margin-top: 12px; }
.cf-sync-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 13px; }
.cf-sync-account { width: 10em; max-width: 100%; margin-bottom: 8px; }
.cf-sync-controls .el-button { margin: 0; }
.cf-sync-controls a.el-button { text-decoration: none; }
.cf-sync-controls a:not(.el-button) { color: var(--accent, #2086a2); }
.cf-record-sync p { margin: 6px 0 0; color: var(--muted, #68828f); font-size: 12px; line-height: 1.7; }
.cf-record-sync .cf-sync-error { color: var(--danger, #b23b34); }
.cf-last-submission { display: flex; flex-wrap: wrap; gap: 0 8px; align-items: baseline; }
.cf-last-submission a { color: var(--accent, #2086a2); }
.cf-last-submission strong { color: var(--text, #294653); }
.cf-last-submission strong.accepted { color: var(--accent, #2086a2); }
</style>
