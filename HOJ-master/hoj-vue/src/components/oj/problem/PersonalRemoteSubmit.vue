<template>
  <section class="personal-remote-submit" aria-label="远程提交">
    <div class="remote-heading">
      <strong><i class="el-icon-connection" /> {{ platformName }} 提交</strong>
      <el-radio-group v-if="!isNowCoder && !codeforcesPracticeUrl && policy.allowPublic" v-model="mode" size="mini" :disabled="busy" @change="modeChanged">
        <el-radio-button label="personal">本人账号</el-radio-button>
        <el-radio-button label="public">公共账号</el-radio-button>
      </el-radio-group>
    </div>
    <div v-if="codeforcesPracticeUrl" class="remote-browser">
      <CodeforcesPracticeSync
        v-if="actor"
        :key="actor + ':' + $store.getters.authEpoch + ':' + sourceProblem"
        :problem="sourceProblem"
        :submit-url="codeforcesPracticeUrl"
        :scope="codeforcesSyncScope"
        :allow-sync="policy.allowSync && !scope.virtualRunId"
        :browser-submit="policy.allowPlugin && ($route.path.startsWith('/problem/') || Boolean(scope.tid) || Boolean(scope.cid) || Boolean(scope.virtualRunId))"
        :code="code"
        :language="language"
        :disabled="disabled"
        @synced="$emit('synced')"
      />
      <div v-else class="remote-tools">
        <a :href="codeforcesPracticeUrl" target="_blank" rel="noopener noreferrer" class="el-button el-button--default el-button--small">去 CF 提交 <i class="el-icon-top-right" aria-hidden="true" /></a>
        <el-button type="text" size="small" @click="login">登录 CDUTETC OJ</el-button>
      </div>
    </div>
    <div v-else-if="sourceSubmitUrl" class="remote-browser">
      <div class="remote-tools">
        <el-button v-if="actor" type="primary" size="small" :aria-expanded="String(showSiteSubmit)" @click="toggleSiteSubmit">
          {{ showSiteSubmit ? '收起本站代交' : '在本站代交' }}
        </el-button>
        <a :href="sourceSubmitUrl" target="_blank" rel="noopener noreferrer" class="el-button el-button--default el-button--small">去牛客提交 <i class="el-icon-top-right" aria-hidden="true" /></a>
        <el-button size="small" icon="el-icon-document-copy" :disabled="!code.trim()" @click="copyCode">复制代码</el-button>
      </div>
    </div>
    <p v-if="mode === 'public' && !codeforcesPracticeUrl" class="remote-note">使用站点提供的远程判题账号，点击下方提交按钮。</p>
    <template v-else-if="!codeforcesPracticeUrl && (!sourceSubmitUrl || showSiteSubmit)">
      <div v-if="!actor" class="remote-empty"><span>登录后，使用自己的平台账号提交。</span><el-button size="small" @click="login">登录</el-button></div>
      <template v-else>
        <el-alert v-if="error" :title="error" type="warning" :closable="false" class="remote-error" />
        <p v-if="submissionSupported !== false" class="remote-note">在下方编辑器写好代码，选已授权账号，读取并选择源站语言，再点「提交代码到 {{ platformName }}」。</p>
        <div class="remote-fields">
          <label>平台账号
            <el-select v-model="accountId" :loading="loadingAccounts" :disabled="busy" placeholder="选择已关联账号" size="small" @change="accountChanged">
              <el-option v-for="account in accounts" :key="account.id" :label="account.handle + (account.authorized ? '' : account.ownershipVerified ? '（待授权）' : '（待验证归属）')" :value="account.id" />
            </el-select>
          </label>
          <label>源站语言
            <el-select v-model="languageId" :loading="loadingLanguages" :disabled="busy || !offerId" placeholder="先读取源站语言" size="small">
              <el-option v-for="(label, id) in languages" :key="id" :label="label" :value="id" />
            </el-select>
          </label>
        </div>
        <div class="remote-actions">
          <div class="remote-tools">
            <el-button size="small" :loading="loadingLanguages" :disabled="busy || !selected || !selected.authorized" @click="loadLanguages">读取源站语言</el-button>
            <RemoteCredentialSettings v-if="selected && selected.ownershipVerified" :key="selected.id" :account="selected" @changed="refreshAccounts" />
            <router-link :to="{ name: 'Setting', query: { tab: 'Platforms' } }">关联与验证账号</router-link>
            <el-button v-if="!accounts.length && !loadingAccounts" type="text" size="small" @click="refreshAccounts">刷新</el-button>
          </div>
          <el-button type="primary" size="small" :loading="busy" :disabled="!canSubmit" @click="submit">{{ submissionSupported === false ? '提交暂未开放' : pending && !submitId ? '按原请求重试' : '提交代码到 ' + platformName }}</el-button>
        </div>
        <p v-if="isNowCoder && submissionSupported === false" class="remote-note remote-preflight">牛客提交当前暂未开放，可先核对账号与源站语言。</p>
        <p v-else-if="isNowCoder" class="remote-note remote-preflight">牛客使用本人账号和源站语言提交。若源站是否受理尚未确认，本次提交会保留待核对，请先核对状态。</p>
      </template>
    </template>
    <div v-if="showProgress" class="remote-progress" role="status" aria-live="polite">
      <div><strong>{{ progressLabel }}</strong><span v-if="submitId" class="remote-id">OJ 记录 #{{ submitId }}</span></div>
      <p v-if="task && task.error_code">{{ taskError }}</p>
      <p v-else-if="pending && !submitId && !busy && !codeforcesPracticeUrl">请先核对这次提交。按原请求重试时会沿用同一个请求编号。</p>
      <p v-if="codeforcesPracticeUrl && error">{{ error }}</p>
      <div v-if="!task || activeTask" class="remote-progress-actions">
        <el-button type="text" size="small" :disabled="busy" @click="check">核对状态</el-button>
        <el-button v-if="task && task.state === 'NEEDS_REVIEW'" type="text" size="small" :disabled="busy" @click="reconcile">核对源站结果</el-button>
        <el-button v-if="canCloseUnconfirmed" type="text" size="small" :disabled="busy" @click="closeUnconfirmed">确认源站无记录</el-button>
        <el-button v-if="canWithdraw" type="text" size="small" :title="'撤回尚未发往' + platformName + '的代码'" :disabled="busy" @click="cancel">撤回排队</el-button>
      </div>
    </div>
  </section>
</template>
<script>
import api from '@/common/api';
import CodeforcesPracticeSync from './CodeforcesPracticeSync.vue';
import { codeforcesProblemUrl } from '@/common/externalApi';
import RemoteCredentialSettings from '@/components/oj/learning/RemoteCredentialSettings.vue';
import { responseData, errorMessage, requestId } from '@/common/objective';
import { readPreference, savePreference } from '@/common/appearance';

const terminal = ['COMPLETED', 'FAILED', 'CANCELLED'];
const sourceReceived = task => !!task && (task.remote_submit_id != null || ['POLLING', 'COMPLETED'].includes(task.state));
// This local hint detects an accidentally changed draft. The server always checks the full SHA-256 payload.
const draftHint = code => { let a = 2166136261, b = 5381; for (let i = 0; i < code.length; i++) { a = Math.imul(a ^ code.charCodeAt(i), 16777619); b = Math.imul(b, 33) ^ code.charCodeAt(i); } return code.length + ':' + (a >>> 0) + ':' + (b >>> 0); };
export default {
  name: 'PersonalRemoteSubmit',
  components: { CodeforcesPracticeSync, RemoteCredentialSettings },
  props: { scope: { type: Object, required: true }, code: { type: String, default: '' }, language: { type: String, default: '' }, sourceProblem: { type: String, default: '' }, disabled: Boolean },
  data: () => ({ mode: 'personal', policy: { allowSync: true, allowPlugin: true, allowCookie: true, allowPublic: false }, showSiteSubmit: false, submissionSupported: null, accounts: [], accountId: null, languages: {}, languageId: '', offerId: '', error: '', busy: false, loadingAccounts: false, loadingLanguages: false, pending: null, submitId: null, sourceNoticeId: null, task: null, verdict: null, resultHidden: false, epoch: 0, languageEpoch: 0, accountEpoch: 0, statusEpoch: 0, timer: null, disposed: false }),
  computed: {
    actor() { return this.$store.getters.isAuthenticated ? this.$store.getters.userInfo.uid || '' : ''; },
    context() { return JSON.stringify([this.actor, this.scope.pid, this.scope.cid || 0, this.scope.tid || 0, this.scope.gid || 0, this.scope.virtualRunId || 0]); },
    storageKey() { return 'personal-remote:' + this.context; },
    isNowCoder() { return this.sourceProblem.startsWith('NC-'); },
    codeforcesPracticeUrl() {
      return codeforcesProblemUrl(this.sourceProblem);
    },
    codeforcesSyncScope() {
      const { pid, cid, tid, gid, virtualRunId } = this.scope;
      return cid || tid || gid || virtualRunId
        ? { displayId: pid, contestId: cid || null, trainingId: tid || null, groupId: gid || null, virtualRunId: virtualRunId || null }
        : null;
    },
    sourceSubmitUrl() {
      if (this.scope.cid || this.scope.tid || this.scope.gid) return '';
      const match = /^NC-([1-9][0-9]{0,11})(?:-([A-Za-z][A-Za-z0-9]{0,15}))?$/.exec(this.sourceProblem);
      if (!match) return '';
      return 'https://ac.nowcoder.com/acm/' + (match[2] ? 'contest/' + match[1] + '/' + match[2] : 'problem/' + match[1]);
    },
    platformName() { return this.isNowCoder ? '牛客' : this.sourceProblem.startsWith('AC-') ? 'AtCoder' : 'Codeforces'; },
    selected() { return this.accounts.find(account => account.id === this.accountId); },
    showProgress() {
      return !!(this.actor && (this.pending || this.task) && (this.codeforcesPracticeUrl || this.mode === 'personal' && (!this.sourceSubmitUrl || this.showSiteSubmit)));
    },
    activeTask() { return this.task && !terminal.includes(this.task.state); },
    beforeSourceSend() { return !!this.task && this.task.submit_attempts != null && Number(this.task.submit_attempts) === 0; },
    canWithdraw() { return !!this.submitId && this.beforeSourceSend && ['QUEUED', 'PREPARING'].includes(this.task.state); },
    canCloseUnconfirmed() { return !!this.submitId && !!this.task && this.task.canCloseUnconfirmed === true; },
    canSubmit() { return !!(!this.codeforcesPracticeUrl && this.submissionSupported === true && this.actor && !this.disabled && !this.busy && !this.loadingLanguages && this.selected && this.selected.authorized && this.offerId && this.languageId && this.code.trim() && !this.activeTask && (!this.pending || this.submitId || this.pending.accountId === this.accountId && this.pending.languageId === this.languageId && this.pending.draft === draftHint(this.code))); },
    progressLabel() {
      if (!this.task) return this.busy ? '正在将代码交给 OJ' : '等待确认 OJ 是否收到代码';
      if (this.task.state === 'COMPLETED') {
        if (this.resultHidden) return '判题完成，结果按比赛规则开放';
        const result = { 0: 'Accepted', '-1': 'Wrong Answer', '-2': 'Compile Error', 1: 'Time Limit Exceeded', 2: 'Memory Limit Exceeded', 3: 'Runtime Error', 4: 'System Error' }[this.verdict];
        return result ? '判题完成 · ' + result : '判题完成';
      }
      if (this.task.state === 'FAILED' && this.task.error_code === 'OWNER_CLOSED') return '已关闭未确认的提交';
      if (this.task.state === 'FAILED') return this.beforeSourceSend ? '发送前停止 · 未发往' + this.platformName : '提交处理失败';
      return {
        QUEUED: 'OJ 已接收代码 · 等待发送',
        PREPARING: '发送前检查账号和语言',
        SUBMITTING: '正在向' + this.platformName + '发送代码',
        RECONCILING: '正在确认' + this.platformName + '是否收到代码',
        POLLING: this.platformName + '已受理 · 等待判题',
        NEEDS_REVIEW: '需要核对源站提交结果',
        CANCELLED: '已撤回排队',
      }[this.task.state] || '正在核对状态';
    },
    taskError() {
      const code = this.task.error_code;
      if (code === 'SUBMIT_AUTH_REFUSED' || code === 'SUBMIT_CSRF_MISSING') {
        return this.beforeSourceSend
          ? '本次牛客代交授权未通过。请重新登录牛客，在本站更新会话授权后再提交。'
          : '牛客暂时无法核对本次判题。请更新会话授权后，核对这次提交的结果。';
      }
      if (code === 'AUTH_REQUIRED') {
        const next = this.beforeSourceSend ? '重新登录并保存授权后，请读取源站语言再提交。' : '重新登录并保存授权后，请核对这次提交的结果。';
        return this.platformName + '登录核对未通过。登录可能已过期，也可能缺少代交所需的 Cookie 字段。' + next;
      }
      if (code === 'CREDENTIAL_CHANGED') {
        return this.beforeSourceSend ? '登录授权已更新，请重新读取源站语言后提交。' : '登录授权已更新，请核对这次提交的结果。';
      }
      if (code === 'SOURCE_DUPLICATE') return 'Codeforces 提示这份代码已经提交过，请核对原站已有记录。';
      if (code === 'SOURCE_CONFIRMATION_REQUIRED') return 'Codeforces 要求确认源代码，请在源站查看提交提示。';
      if (code === 'BROWSER_VERIFICATION_REQUIRED') return 'Codeforces 要求在源站浏览器完成本次提交的验证，请在源站提交。';
      if (code === 'SOURCE_REJECTED') return 'Codeforces 返回了提交错误，请先核对这次提交是否出现在原站。';
      if (code === 'OWNER_CLOSED') return '这条记录已保留，可以发起新的提交。';
      return { ACCOUNT_REVOKED: '账号关联已变化，请重新关联并验证同一个源站账号。', SOURCE_BLOCKED: '源站要求验证，请在源站完成验证并重新授权。', LANGUAGE_CHANGED: '源站语言已变化，请重新读取语言后再提交。', AMBIGUOUS_RESULT: '找到多个可能的源站提交，暂未计入本站成绩。', SOURCE_CHANGED: '题目来源或提交版本已变化，本次结果不会覆盖新的记录。', READ_UNAVAILABLE: '暂时无法读取源站结果，系统会退避重试；停止后可手动核对。', POST_UNCERTAIN: '源站是否受理尚未确认；系统只查询已有结果，不会重复投递代码。缺少可靠任务标识时，需要进一步核查。', MANUAL_REVIEW: '源站格式发生变化，需要核查后才能继续。' }[code] || '本次提交已停止，请核对账号授权或源站状态。';
    },
  },
  watch: { context: { immediate: true, handler() { this.reset(); } } },
  beforeDestroy() { this.disposed = true; this.epoch++; clearTimeout(this.timer); },
  methods: {
    current(epoch, context) { return !this.disposed && epoch === this.epoch && context === this.context; },
    modeChanged() { this.$emit('active', !!this.codeforcesPracticeUrl || this.mode === 'personal'); },
    login() { this.$store.dispatch('changeModalStatus', { visible: true }); },
    async copyCode() {
      try { await this.$copyText(this.code); this.$message.success('已复制代码'); }
      catch (_) { this.$message.error('复制失败，请从编辑器手动复制'); }
    },
    toggleSiteSubmit() {
      this.showSiteSubmit = !this.showSiteSubmit;
      if (this.showSiteSubmit && this.submissionSupported === null && !this.loadingAccounts) this.refreshAccounts();
    },
    reset() {
      this.mode = 'personal';
      this.showSiteSubmit = false;
      this.sourceNoticeId = null;
      this.epoch++; this.languageEpoch++; this.accountEpoch++; this.statusEpoch++; clearTimeout(this.timer);
      this.submissionSupported = null; this.accounts = []; this.accountId = null; this.languages = {}; this.languageId = ''; this.offerId = ''; this.error = ''; this.busy = false; this.loadingAccounts = false; this.loadingLanguages = false; this.task = null; this.submitId = null; this.pending = null; this.verdict = null; this.resultHidden = false;
      this.modeChanged();
      this.loadPolicy();
      if (!this.actor) return;
      const saved = readPreference(this.storageKey, null);
      if (saved && saved.requestId) {
        this.pending = saved;
        this.submitId = saved.submitId || null;
        this.showSiteSubmit = !this.codeforcesPracticeUrl;
        this.check();
      }
      if (!this.codeforcesPracticeUrl && (!this.sourceSubmitUrl || this.showSiteSubmit)) this.refreshAccounts();
    },
    async loadPolicy() {
      const epoch = this.epoch, context = this.context;
      try {
        const params = {};
        if (this.scope.cid) params.cid = this.scope.cid;
        else if (this.scope.tid) params.tid = this.scope.tid;
        const data = responseData(await api.remoteSubmitPolicy(params));
        if (!this.current(epoch, context)) return;
        this.policy = {
          allowSync: data.allowSync !== false,
          allowPlugin: data.allowPlugin !== false,
          allowCookie: data.allowCookie !== false,
          allowPublic: data.allowPublic === true,
        };
        if (!this.policy.allowPublic && this.mode === 'public') {
          this.mode = 'personal';
          this.modeChanged();
        }
      } catch (_) {}
    },
    accountChanged() { this.languageEpoch++; this.loadingLanguages = false; this.offerId = ''; this.languages = {}; this.languageId = ''; this.error = ''; },
    async refreshAccounts() {
      const epoch = this.epoch, context = this.context, request = ++this.accountEpoch; this.loadingAccounts = true;
      try { const data = responseData(await api.personalRemoteAccounts(this.scope)); if (!this.current(epoch, context) || request !== this.accountEpoch) return;
        this.submissionSupported = data.submissionSupported !== false; this.accounts = data.accounts; if (!this.accounts.some(item => item.id === this.accountId)) { this.accountId = this.pending && this.accounts.some(item => item.id === this.pending.accountId) ? this.pending.accountId : this.accounts.length ? this.accounts[0].id : null; this.accountChanged(); }
        else this.accountChanged();
      } catch (error) { if (this.current(epoch, context) && request === this.accountEpoch) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context) && request === this.accountEpoch) this.loadingAccounts = false; }
    },
    async loadLanguages() {
      if (this.busy || this.loadingLanguages || !this.selected || !this.selected.authorized) return;
      const epoch = this.epoch, context = this.context, request = ++this.languageEpoch, accountId = this.accountId;
      this.loadingLanguages = true; this.error = ''; this.offerId = ''; this.languages = {}; this.languageId = '';
      try { const data = responseData(await api.personalRemoteOptions({ ...this.scope, accountId })); if (!this.current(epoch, context) || request !== this.languageEpoch || accountId !== this.accountId) return;
        this.submissionSupported = data.submissionSupported !== false; this.offerId = data.offerId; this.languages = data.languages;
        this.languageId = this.pending && data.languages[this.pending.languageId] ? this.pending.languageId : Object.keys(data.languages)[0] || '';
      } catch (error) { if (this.current(epoch, context) && request === this.languageEpoch) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context) && request === this.languageEpoch) this.loadingLanguages = false; }
    },
    remember() { savePreference(this.storageKey, this.pending ? { ...this.pending, submitId: this.submitId } : null); },
    async submit() {
      if (!this.canSubmit) return;
      const epoch = this.epoch, context = this.context;
      if (!this.pending || this.submitId) { this.pending = { requestId: requestId(), accountId: this.accountId, languageId: this.languageId, draft: draftHint(this.code) }; this.submitId = null; this.task = null; }
      this.statusEpoch++; clearTimeout(this.timer); this.remember(); this.busy = true; this.error = '';
      const input = { ...this.scope, accountId: this.pending.accountId, languageId: this.pending.languageId, requestId: this.pending.requestId, offerId: this.offerId, code: this.code };
      try {
        const data = responseData(await api.personalRemoteSubmit(input));
        if (!this.current(epoch, context)) return;
        this.apply(data, true);
        this.check();
      }
      catch (error) { if (this.current(epoch, context)) {
        this.error = errorMessage(error);
        const status = error && (error.data && error.data.status || error.response && error.response.data && error.response.data.status || error.response && error.response.status);
        if ([400, 403].includes(status) && !this.submitId) { this.pending = null; this.remember(); }
        else this.schedule();
      } }
      finally { if (this.current(epoch, context)) this.busy = false; }
    },
    apply(data, fromSubmit = false) {
      const previous = this.task;
      this.submitId = data.submitId;
      this.task = data.task;
      this.verdict = data.verdict;
      this.resultHidden = !!data.resultHidden;
      this.remember();

      const received = sourceReceived(this.task);
      const finished = terminal.includes(this.task.state);
      if (received && this.sourceNoticeId !== this.submitId) {
        this.sourceNoticeId = this.submitId;
        if (fromSubmit || previous) this.$message.success(this.platformName + '已受理代码');
      } else if (fromSubmit && !received && !finished) {
        this.$message.success('OJ 已接收代码');
      }
      if (finished && (!previous || !terminal.includes(previous.state))) this.$emit('finished', data);
    },
    schedule() { clearTimeout(this.timer); if (this.pending && (!this.task || !terminal.includes(this.task.state) && this.task.state !== 'NEEDS_REVIEW')) this.timer = setTimeout(() => this.check(), 3000); },
    async check() {
      if (!this.pending) return;
      const epoch = this.epoch, context = this.context, request = this.pending.requestId, id = this.submitId, statusEpoch = ++this.statusEpoch;
      clearTimeout(this.timer);
      try { const data = responseData(await (id ? api.personalRemoteStatus(id) : api.personalRemoteRequest(request))); if (!this.current(epoch, context) || statusEpoch !== this.statusEpoch || !this.pending || this.pending.requestId !== request) return; this.apply(data); }
      catch (error) { if (this.current(epoch, context) && statusEpoch === this.statusEpoch) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context) && statusEpoch === this.statusEpoch && this.pending && this.pending.requestId === request) this.schedule(); }
    },
    async reconcile() { await this.action(api.personalRemoteReconcile); },
    async cancel() { if (this.canWithdraw) await this.action(api.personalRemoteCancel); },
    async closeUnconfirmed() {
      if (this.busy || !this.canCloseUnconfirmed) return;
      const epoch = this.epoch, context = this.context, id = this.submitId;
      try {
        await this.$confirm('请先在 Codeforces 核对本次提交。确认没有对应记录后，可关闭本次核对并释放账号队列。',
          '关闭未确认的提交', { type: 'warning', confirmButtonText: '确认关闭', cancelButtonText: '继续保留' });
      } catch (_) { return; }
      if (this.current(epoch, context) && this.submitId === id && this.canCloseUnconfirmed) {
        await this.action(api.personalRemoteCloseUnconfirmed);
      }
    },
    async action(request) {
      if (this.busy || !this.submitId) return;
      const epoch = this.epoch, context = this.context; this.statusEpoch++; clearTimeout(this.timer); this.busy = true; this.error = '';
      try { const data = responseData(await request(this.submitId)); if (this.current(epoch, context)) { this.apply(data); this.check(); } }
      catch (error) {
        if (this.current(epoch, context)) {
          this.error = errorMessage(error);
          if (request === api.personalRemoteCancel || request === api.personalRemoteCloseUnconfirmed) this.check();
        }
      }
      finally { if (this.current(epoch, context)) this.busy = false; }
    },
  },
};
</script>
<style scoped>
.personal-remote-submit { border-bottom: 1px solid var(--line, #dce5eb); scroll-margin-top: 90px; padding: 4px 0 18px; margin-bottom: 18px; color: var(--text, #294653); }
.remote-heading,.remote-actions,.remote-tools,.remote-progress-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.remote-heading,.remote-actions { justify-content: space-between; }
.remote-heading strong { font-size: 15px; }
.remote-fields { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr); gap: 14px; margin: 16px 0 12px; }
.remote-fields label { display: grid; gap: 6px; font-size: 13px; color: var(--muted, #68828f); }
.remote-fields .el-select { width: 100%; min-width: 0; }
.personal-remote-submit /deep/ .el-input.is-disabled .el-input__inner { background: var(--soft); color: var(--muted); border-color: var(--line); }
.remote-tools a:not(.el-button) { font-size: 13px; color: var(--accent, #2086a2); }
.remote-browser { margin-top: 12px; }
.remote-browser > .cf-record-sync { margin-top: 0; }
.remote-browser .el-button { margin: 0; }
.remote-note,.remote-progress p { margin: 10px 0 0; font-size: 12px; line-height: 1.7; color: var(--muted, #68828f); }
.remote-error { margin-top: 12px; }
.remote-progress { margin-top: 14px; padding: 12px 14px; border-left: 3px solid var(--accent, #2086a2); background: var(--soft, #f1f7fa); border-radius: 0 6px 6px 0; }
.remote-id { margin-left: 12px; color: var(--muted, #68828f); font-size: 12px; }
.remote-empty { display: flex; justify-content: space-between; align-items: center; padding-top: 14px; font-size: 13px; }
@media(max-width: 680px) { .remote-fields { grid-template-columns: 1fr; gap: 10px; } .remote-actions { align-items: stretch; } .remote-actions > .el-button { width: 100%; } .remote-heading { gap: 12px; } }
</style>
