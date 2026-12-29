<template>
  <div class="cf-browser-submit">
    <el-button type="primary" size="small" data-hoj-cf-submit :loading="busy" :disabled="disabled || reading || !code.trim() || active && !canRetry"
      :title="account.handle ? '使用 CF 账号 ' + account.handle : undefined"
      @click="submit">{{ canRetry ? '重新连接 CDUTETC Kit' : '远程提交' }}</el-button>
    <el-tooltip v-if="bridge && bridge.state === 'READY'" effect="dark" content="当前站点桥接正常，支持 C++17/20/23 · Python 3 · PyPy 3 · Java" placement="top">
      <span class="cf-bridge-pill is-ready">CDUTETC Kit v{{ bridge.version }} 就绪</span>
    </el-tooltip>
    <span v-else-if="bridge && bridge.state === 'ORIGIN_NOT_CONNECTED'" class="cf-bridge-hint is-warn">
      CDUTETC Kit v{{ bridge.version }} 未连接本站
      <router-link :to="{ name: 'Setting' }">去设置连接</router-link>
      <button type="button" class="cf-bridge-recheck" @click="checkBridge">重检</button>
    </span>
    <span v-else-if="bridge && bridge.state === 'HTTP_ORIGIN_UNSUPPORTED'" class="cf-bridge-hint is-warn">
      非本地 HTTP 访问无法注入 CDUTETC Kit 桥接，请改用 HTTPS 域名访问
    </span>
    <span v-else-if="bridge && bridge.state === 'UNREACHABLE'" class="cf-bridge-hint">
      未检测到 CDUTETC Kit（需启用扩展；HTTPS 站点需在扩展设置开启桥接权限后刷新）
      <button type="button" class="cf-bridge-recheck" @click="checkBridge">重检</button>
    </span>
    <span v-if="message" class="cf-submit-message" role="alert">{{ message }}</span>
    <div v-if="task" class="cf-submit-status" role="status" aria-live="polite">
      {{ taskLabel }}
      <a v-if="sourceUrl" :href="sourceUrl" target="_blank" rel="noopener noreferrer">CF #{{ task.remoteId }}</a>
      <router-link v-if="task.submitId" :to="submissionRoute">本站记录 #{{ task.submitId }}</router-link>
      <router-link v-else-if="virtualRunId && task.state === 'COMPLETED'" :to="{ name: 'ProgrammingVirtualRun', params: { runID: virtualRunId } }">已回写 VP 榜</router-link>
    </div>
  </div>
</template>

<script>
import api from '@/common/api';
import { codeforcesVerdictLabel } from '@/common/externalApi';
import { errorMessage, requestId, responseData } from '@/common/objective';
import { isSupportedCfBrowserLanguage, probeHojkitStatus } from '@/common/hojkitBridge';

const states = {
  QUEUED: '等待 CDUTETC Kit 接收任务', CLAIMED: '正在准备 CF 提交',
  SENT: '正在确认 CF 是否收到代码', VERIFYING: '已取得 CF 提交编号，正在核对判定',
  COMPLETED: 'CF 判题完成',
};
const errors = {
  LOGIN_REQUIRED: '请先在浏览器登录 Codeforces。',
  ACCOUNT_MISMATCH: '请在 CF 登录与 CDUTETC OJ 绑定的账号。',
  SOURCE_UNAVAILABLE: '无法打开 CF 提交页。',
  SOURCE_ACCOUNT_UNREADABLE: '无法确认当前 CF 登录账号，请查看原站页面。',
  SOURCE_FORM_UNAVAILABLE: 'CF 提交表单未就绪，请查看原站页面。',
  SOURCE_HISTORY_UNAVAILABLE: '暂时无法读取 CF 提交记录。',
  LANGUAGE_UNAVAILABLE: 'CF 提交页不支持当前所选语言版本。',
  BRIDGE_FAILED: 'CDUTETC Kit 无法准备这次提交。',
  HOJ_ACCESS_CHANGED: '公开评测已关闭或题目已变化，本次提交已停止。',
  EXPIRED: '这次提交准备超时。',
  RECEIPT_UNKNOWN: '提交待核对，可同步 CF 记录。',
  RECEIPT_MISMATCH: 'CF 记录与本次提交信息不一致。',
  RESULT_UNAVAILABLE: '暂时无法同步 CF 判定。',
  ACCOUNT_CHANGED: 'CDUTETC OJ 绑定的 CF 账号已变更。',
  PROBLEM_CHANGED: 'CDUTETC OJ 题库里的 CF 题号已变更。',
};
const pending = ['QUEUED', 'CLAIMED', 'SENT', 'VERIFYING'];
const channel = 'hoj-codeforces-submit-v1';
const bridgeErrors = {
  HOJ_NOT_CONNECTED: '请在 CDUTETC Kit 设置中连接当前 CDUTETC OJ 站点。',
  USER_CLICK_REQUIRED: 'CDUTETC Kit 没有收到本次点击，请重新点击提交。',
  INTENT_EXPIRED: '本次连接已超时。',
  INVALID_TASK: 'CDUTETC Kit 无法读取本次任务。',
  CLAIM_FAILED: 'CDUTETC Kit 暂未确认本次任务。',
  CLAIM_IN_PROGRESS: 'CDUTETC Kit 正在接收本次任务。',
};

function askExtension(action, data = {}) {
  return new Promise(resolve => {
    const nonce = requestId();
    const origin = window.location.origin;
    const end = result => {
      clearTimeout(timer);
      window.removeEventListener('message', receive);
      resolve(result);
    };
    function receive(event) {
      const payload = event.data;
      if (event.source === window && event.origin === origin && payload && payload.channel === channel &&
          payload.direction === 'extension' && payload.nonce === nonce) end(payload.result);
    }
    const timer = setTimeout(() => end(null), action === 'start' ? 10000 : 3000);
    window.addEventListener('message', receive);
    window.postMessage({ channel, direction: 'page', action, nonce, ...data }, origin);
  });
}

export default {
  name: 'CodeforcesBrowserSubmit',
  props: {
    problem: { type: String, required: true },
    account: { type: Object, required: true },
    scope: { type: Object, default: null },
    code: { type: String, required: true },
    language: { type: String, required: true },
    disabled: Boolean,
  },
  data: () => ({ task: null, bridge: null, busy: false, reading: false, message: '', timer: null, disposed: false, attempt: null, handoff: null }),
  computed: {
    active() { return this.task && pending.includes(this.task.state); },
    trainingId() { return this.scope && this.scope.trainingId ? Number(this.scope.trainingId) : null; },
    contestId() { return this.scope && this.scope.contestId ? Number(this.scope.contestId) : null; },
    virtualRunId() { return this.scope && this.scope.virtualRunId ? Number(this.scope.virtualRunId) : null; },
    displayId() { return this.scope && this.scope.displayId ? String(this.scope.displayId) : null; },
    groupId() { return this.scope && this.scope.groupId ? Number(this.scope.groupId) : null; },
    submissionRoute() {
      if (this.contestId) {
        return { name: 'ContestSubmissionDetails', params: { contestID: this.contestId, problemID: this.displayId || this.problem, submitID: this.task.submitId } };
      }
      if (this.groupId) {
        return { name: 'GroupSubmissionDetails', params: { groupID: this.groupId, submitID: this.task.submitId } };
      }
      return { name: 'SubmissionDetails', params: { submitID: this.task.submitId } };
    },
    draft() {
      return {
        code: this.code,
        language: this.language,
        accountId: this.account.id,
        problem: this.problem,
        ...(this.virtualRunId ? { virtualRunId: this.virtualRunId } : {}),
        ...(this.contestId ? { contestId: this.contestId } : {}),
        ...(this.displayId ? { displayId: this.displayId } : {}),
        ...(this.trainingId ? { trainingId: this.trainingId } : {}),
        ...(this.groupId ? { groupId: this.groupId } : {}),
      };
    },
    canRetry() {
      return !!(this.task && this.task.state === 'QUEUED' && this.handoff && this.handoff.retry &&
        this.handoff.id === String(this.task.id) && Object.keys(this.draft).every(key => this.handoff.draft[key] === this.draft[key]));
    },
    taskLabel() {
      const { state, error, verdict, sendStarted } = this.task;
      if (state === 'COMPLETED' && verdict) return '本次远程提交 · ' + codeforcesVerdictLabel(verdict);
      if (state === 'FAILED') {
        if (error === 'DUPLICATE_CODE') return 'CF 已拒绝相同代码的重复提交。';
        const status = sendStarted === false ? '代码未发往 CF。' : '提交未完成。';
        return status + (errors[error] || '');
      }
      return errors[error] || states[state] || '请查看 CF 提交记录。';
    },
    contest() { return /^CF-([1-9][0-9]*)(?=[a-z])/i.exec(this.problem); },
    sourceUrl() {
      return this.contest && this.task && /^[0-9]+$/.test(this.task.remoteId || '')
        ? 'https://codeforces.com/contest/' + this.contest[1] + '/submission/' + this.task.remoteId : '';
    },
  },
  created() { this.refresh(); },
  mounted() { this.checkBridge(); },
  beforeDestroy() { this.disposed = true; clearTimeout(this.timer); },
  methods: {
    async checkBridge() {
      const result = await probeHojkitStatus();
      if (!this.disposed) this.bridge = result;
    },
    remember(task) {
      const previous = this.task;
      this.task = task;
      if (this.handoff && (!task || task.state !== 'QUEUED' || this.handoff.id !== String(task.id))) {
        if (this.handoff.retry) this.message = '';
        this.handoff = null;
      }
      if (task && task.state === 'COMPLETED' && (!previous || previous.state !== task.state || previous.id !== task.id)) this.$emit('synced', task.remoteId);
    },
    schedule() {
      clearTimeout(this.timer);
      if (!this.disposed && this.active) this.timer = setTimeout(() => this.refresh(), 5000);
    },
    async refresh() {
      if (this.reading || this.busy || this.disposed) return;
      this.reading = true;
      try {
        const response = this.task
          ? await api.codeforcesBrowserSubmission(this.task.id)
          : await api.latestCodeforcesBrowserSubmission(this.problem, {
              ...(this.virtualRunId ? { virtualRunId: this.virtualRunId } : {}),
              ...(this.contestId ? { contestId: this.contestId } : {}),
              ...(this.displayId ? { displayId: this.displayId } : {}),
              ...(this.trainingId ? { trainingId: this.trainingId } : {}),
              ...(this.groupId ? { groupId: this.groupId } : {}),
            });
        if (!this.disposed) this.remember(responseData(response));
      } catch (_) {
        // The next scheduled check retries reads for a pending submission.
      } finally {
        this.reading = false;
        this.schedule();
      }
    },
    async handOver(attempt, permit) {
      const ack = await askExtension('start', { id: attempt.id, claim: attempt.claim, permit });
      if (this.disposed) return;
      if (ack && ack.ok) {
        this.handoff = null;
        await this.readHandoff(attempt.id);
        return;
      }
      attempt.retry = true;
      this.message = ((ack && bridgeErrors[ack.reason]) || 'CDUTETC Kit 暂未响应。') + '可重新连接本次任务。';
      await this.readHandoff(attempt.id);
    },
    async readHandoff(id) {
      const response = await api.codeforcesBrowserSubmission(id);
      if (!this.disposed) this.remember(responseData(response));
    },
    async submit() {
      if (this.disposed || this.disabled || this.busy || this.reading || this.active && !this.canRetry || !this.code.trim()) return;
      this.message = '';
      if (!isSupportedCfBrowserLanguage(this.language)) {
        this.message = '请选择 C++17/20/23、Python 3、PyPy 3 或 Java。';
        return;
      }
      this.busy = true;
      try {
        const extension = await askExtension('prepare');
        if (this.disposed) return;
        if (!extension || !extension.ok || !extension.permit) {
          this.checkBridge();
          this.message = (extension && bridgeErrors[extension.reason]) ||
            'CDUTETC Kit 暂未响应。请重新加载扩展，再刷新题页。';
          return;
        }
        if (extension.submitMode !== 'background') {
          this.message = '当前 CDUTETC Kit 不支持后台提交。请更新扩展，再刷新题页。';
          return;
        }
        this.checkBridge();
        if (this.canRetry) {
          const handingOver = this.handoff;
          await this.readHandoff(handingOver.id);
          if (!this.disposed && this.canRetry) await this.handOver(handingOver, extension.permit);
          return;
        }
        const draft = this.draft;
        if (!this.attempt || Object.keys(draft).some(key => this.attempt[key] !== draft[key])) {
          const bytes = window.crypto.getRandomValues(new Uint8Array(32));
          const claim = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
          this.attempt = { ...draft, claim, requestId: requestId() };
        }
        const task = responseData(await api.createCodeforcesBrowserSubmission(this.attempt));
        const claim = this.attempt.claim;
        this.attempt = null;
        if (this.disposed) return;
        this.remember(task);
        if (task.state !== 'QUEUED') return;
        this.handoff = { id: String(task.id), claim, draft, retry: false };
        await this.handOver(this.handoff, extension.permit);
      } catch (error) {
        if (!this.disposed) this.message = errorMessage(error);
        if (error.data && error.data.status) this.attempt = null;
      } finally {
        this.busy = false;
        this.schedule();
      }
    },
  },
};
</script>

<style scoped>
.cf-browser-submit { display: contents; }
.cf-browser-submit > .el-button { margin: 0; }
.cf-submit-message, .cf-submit-status, .cf-bridge-hint { flex: 0 0 100%; min-width: 0; font-size: 12px; line-height: 1.7; }
.cf-bridge-pill { font-size: 12px; color: var(--accent, #2086a2); padding: 2px 8px; border-radius: 999px; background: var(--soft, #f1f7fa); }
.cf-bridge-hint { color: var(--muted, #68828f); }
.cf-bridge-hint.is-warn { color: #b76e00; }
.cf-bridge-hint a { margin-left: 6px; color: var(--accent, #2086a2); }
.cf-bridge-recheck { margin-left: 6px; padding: 0; border: 0; background: transparent; color: var(--accent, #2086a2); font-size: 12px; cursor: pointer; }
.cf-submit-message { color: var(--danger, #b23b34); }
.cf-submit-status { color: var(--muted, #68828f); }
.cf-submit-status a { margin-left: 6px; color: var(--accent, #2086a2); }
</style>
