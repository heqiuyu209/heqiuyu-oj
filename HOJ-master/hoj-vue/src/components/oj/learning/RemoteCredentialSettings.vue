<template>
  <span class="remote-credential-settings">
    <el-button size="small" icon="el-icon-key" @click="open" title="在本站主动提交代码时使用">会话授权</el-button>
    <el-dialog :visible.sync="visible" :title="platformName + '登录授权'" width="560px" top="6vh" append-to-body custom-class="remote-credential-dialog" :close-on-click-modal="false" @close="dismiss">
      <p class="credential-account">{{ platformName }} · {{ account.handle }}</p>
      <p class="credential-note">保存浏览器里当前的 {{ platformName }} 登录 Cookie，供你在 OJ 做题页代交代码时使用。</p>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <p v-if="loading" role="status">正在读取保存状态…</p>
      <form v-else-if="settings" @submit.prevent="save">
        <p class="credential-status" role="status"><i :class="settings.credentialType === 'BROWSER_SESSION' ? 'el-icon-circle-check' : 'el-icon-key'" /> {{ settings.reauthorizationRequired ? '请重新保存登录授权' : settings.configured ? '已保存' + platformName + '登录授权' : '尚未保存' + platformName + '登录授权' }}</p>
        <p v-if="account.platform === 'NOWCODER' && settings.configured && !settings.reauthorizationRequired" class="credential-note">已核对账号身份。站内代交仍需通过牛客的提交校验。</p>
        <p v-if="settings.submissionSupported === false" class="credential-note credential-pending">当前未开放此平台的代码提交，可先管理会话授权。</p>
        <ol class="credential-steps">
          <li><span>登录 {{ platformName }}</span><p class="credential-note">确认源站当前登录的是 {{ account.handle }}。</p><a :href="loginUrl" target="_blank" rel="noopener noreferrer" class="credential-login">打开源站登录 <i class="el-icon-top-right" /></a></li>
          <li><label for="remote-submit-session">粘贴 {{ platformSpec.host }} 请求头里的 Cookie 值</label>
            <div class="credential-field-spec">
              <div><strong>必填字段：</strong><code v-for="f in platformSpec.required" :key="'req-' + f" class="spec-chip is-required">{{ f }}</code></div>
              <div><strong>可选字段：</strong><code v-for="f in platformSpec.optional" :key="'opt-' + f" class="spec-chip">{{ f }}</code></div>
              <small>直接复制浏览器 F12 → Network（网络）→ 刷新页面 → 选中 <code>{{ platformSpec.host }}</code> 请求 → Request Headers → <code>Cookie</code> 一栏的整行值粘贴即可。系统仅提取上述白名单字段并加密保存，不会打印到日志。</small>
            </div>
            <el-input id="remote-submit-session" v-model="cookieHeader" type="password" autocomplete="off" maxlength="8192" :disabled="busy" :placeholder="settings.configured ? '粘贴最新的整行 Cookie 值以更新授权' : '示例：' + platformSpec.example" />
            <p v-if="cookieHint" class="credential-note credential-input-hint" :class="{ 'is-ready': cookieHintReady }" role="status">{{ cookieHint }}</p>
            <dl class="credential-examples">
              <dt>{{ platformName }} 最简写法</dt>
              <dd><code>{{ platformSpec.example }}</code></dd>
            </dl>
            <p class="credential-note">按一行填写，用英文 <code>=</code> 和 <code>;</code> 分隔。会话能代表你的登录身份，过期或源站触发验证时需重新登录并更新授权。</p>
          </li>
        </ol>
        <el-checkbox v-model="authorized" :disabled="busy" class="credential-consent">我授权本站核对会话身份，并在我主动提交时使用此账号代提交代码。</el-checkbox>
        <p v-if="settings.sessionCheckedAt" class="credential-note">上次身份核对：{{ new Date(settings.sessionCheckedAt).toLocaleString('zh-CN') }}。提交前仍需检查会话是否有效。</p>
      </form>
      <span slot="footer"><el-button v-if="settings && settings.configured" type="text" :disabled="busy" @click="remove">撤销授权</el-button><el-button @click="visible=false">关闭</el-button><el-button type="primary" :loading="busy" :disabled="loading || !settings || !cookieHeader.length || !authorized" @click="save">核对并保存授权</el-button></span>
    </el-dialog>
  </span>
</template>
<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

const PLATFORM_COOKIE_SPECS = {
  CODEFORCES: {
    host: 'codeforces.com',
    required: ['JSESSIONID'],
    optional: ['39ce7', 'cf_clearance', '__cf_bm'],
    example: 'JSESSIONID=你的值; 39ce7=你的值',
  },
  ATCODER: {
    host: 'atcoder.jp',
    required: ['REVEL_SESSION'],
    optional: ['cf_clearance', '__cf_bm'],
    example: 'REVEL_SESSION=你的值',
  },
  NOWCODER: {
    host: 'ac.nowcoder.com',
    required: ['t'],
    optional: ['csrf_token', 'NOWCODERUID', 'NOWCODERCLINETID', 'acw_tc'],
    example: 't=你的值; csrf_token=你的值',
  },
  QOJ: {
    host: 'qoj.ac',
    required: ['UOJSESSID'],
    optional: ['cf_clearance', '__cf_bm'],
    example: 'UOJSESSID=你的值',
  },
};

export default {
  name: 'RemoteCredentialSettings',
  props: { account: { type: Object, required: true } },
  data: () => ({ visible: false, settings: null, cookieHeader: '', authorized: false, error: '', loading: false, busy: false, epoch: 0, disposed: false }),
  computed: {
    actor() { return this.$store.getters.isAuthenticated ? this.$store.getters.userInfo.uid || '' : ''; },
    ownershipVerified() { return this.account.ownershipVerified === undefined ? !!this.account.verified : !!this.account.ownershipVerified; },
    context() { return [this.actor, this.account.id, this.account.platform, this.account.handle, this.ownershipVerified].join(':'); },
    platformName() { return ({ CODEFORCES: 'Codeforces', ATCODER: 'AtCoder', NOWCODER: '牛客', QOJ: 'QOJ' })[this.account.platform] || this.account.platform; },
    loginUrl() { return this.account.platform === 'QOJ' ? 'https://qoj.ac/login' : this.account.platform === 'NOWCODER' ? 'https://ac.nowcoder.com/login' : this.account.platform === 'ATCODER' ? 'https://atcoder.jp/login?lang=en' : 'https://codeforces.com/enter?locale=en'; },
    platformSpec() { return PLATFORM_COOKIE_SPECS[this.account.platform] || PLATFORM_COOKIE_SPECS.CODEFORCES; },
    cookieCheck() {
      if (!this.cookieHeader) return { text: '', ready: false };
      if (/[^\x20-\x7e]/.test(this.cookieHeader)) return { text: '请填一行 Cookie，使用英文等号和分号，不要包含换行或中文标点。', ready: false };
      const spec = this.platformSpec;
      const fields = new Set();
      const pairs = this.cookieHeader.trim().replace(/^Cookie: */i, '').split(';');
      for (const pair of pairs) {
        if (!pair.trim()) continue;
        const equals = pair.indexOf('=');
        const name = pair.slice(0, equals).trim();
        if (equals < 1 || !/^[A-Za-z0-9_!#$%&'*+.^\x60|~-]{1,64}$/.test(name)) return { text: '请按 名称=值 填写，每项之间用英文分号隔开。', ready: false };
        const value = pair.slice(equals + 1).trim();
        if (value && value !== '""') fields.add(name);
      }
      const missing = spec.required.filter(k => !fields.has(k));
      if (missing.length) return { text: '当前输入缺少必填登录字段：' + missing.join(', ') + '。请从请求头重新复制整行 Cookie。', ready: false };
      const foundOpt = spec.optional.filter(k => fields.has(k));
      const detail = foundOpt.length ? '（含可选字段：' + foundOpt.join(', ') + '）' : '（未检测到可选字段，可先尝试核对）';
      return { text: '已检测到必填字段 ' + spec.required.join(', ') + detail + '，点击「核对并保存授权」即可验证。', ready: true };
    },
    cookieHint() { return this.cookieCheck.text; },
    cookieHintReady() { return this.cookieCheck.ready; },
  },
  watch: { context() { this.visible = false; this.dismiss(); } },
  beforeDestroy() { this.disposed = true; this.dismiss(); },
  methods: {
    dismiss() { this.epoch++; this.cookieHeader = ''; this.authorized = false; this.settings = null; this.error = ''; this.loading = false; this.busy = false; },
    current(epoch, context) { return !this.disposed && this.visible && epoch === this.epoch && context === this.context; },
    async open() {
      if (this.disposed || !this.actor || !this.ownershipVerified) return;
      this.dismiss(); this.visible = true; this.loading = true;
      const epoch = ++this.epoch, context = this.context;
      try { const result = responseData(await api.remoteCredentials(this.account.id)); if (this.current(epoch, context)) this.settings = result; }
      catch (error) { if (this.current(epoch, context)) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context)) this.loading = false; }
    },
    async save() {
      if (this.disposed || !this.visible || this.busy || !this.settings || !this.cookieHeader.length || !this.authorized) return;
      const epoch = ++this.epoch, context = this.context, cookieHeader = this.cookieHeader, version = this.settings.version;
      this.cookieHeader = ''; this.authorized = false; this.busy = true; this.error = '';
      try {
        const result = responseData(await api.saveRemoteCredentials(this.account.id, cookieHeader, version, true));
        if (!this.current(epoch, context)) return;
        this.settings = result;
        this.$message.success('已核对' + this.platformName + '账号并保存登录授权');
        this.$emit('changed');
      }
      catch (error) { if (this.current(epoch, context)) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context)) this.busy = false; }
    },
    async remove() {
      if (this.disposed || !this.visible || this.busy || !this.settings) return;
      const epoch = this.epoch, context = this.context, id = this.account.id, version = this.settings.version;
      try { await this.$confirm('撤销 ' + this.platformName + ' · ' + this.account.handle + ' 的会话授权？之后需要重新授权才能代提交。', '撤销授权', { type: 'warning' }); } catch (_) { return; }
      if (!this.current(epoch, context) || this.busy) return;
      this.busy = true; this.error = ''; this.cookieHeader = ''; this.authorized = false;
      try { const result = responseData(await api.deleteRemoteCredentials(id, version)); if (this.current(epoch, context)) { this.settings = result; this.$emit('changed'); } }
      catch (error) { if (this.current(epoch, context)) this.error = errorMessage(error); }
      finally { if (this.current(epoch, context)) this.busy = false; }
    },
  },
};
</script>
<style>
.remote-credential-settings { display: inline-flex; align-items: center; }
.remote-credential-dialog { max-width: calc(100vw - 24px); max-height: 88vh; display: flex; flex-direction: column; text-align: left; color: var(--text); }
.remote-credential-dialog .el-dialog__body { overflow-y: auto; padding-top: 12px; }
.remote-credential-dialog .credential-account { color: var(--accent); font-weight: 600; margin-top: 0; }
.remote-credential-dialog .credential-note { color: var(--muted); font-size: 12px; line-height: 1.8; margin: 8px 0; }
.remote-credential-dialog .credential-status { color: var(--text); font-size: 14px; }
.remote-credential-dialog .credential-input-hint { color: #c76b2a; }
.remote-credential-dialog .credential-input-hint.is-ready { color: #2b8a5b; }
.remote-credential-dialog .credential-field-spec { margin: 8px 0 10px; padding: 10px 12px; border-radius: 8px; background: var(--soft); border: 1px solid var(--line); display: flex; flex-direction: column; gap: 6px; font-size: 12px; line-height: 1.6; }
.remote-credential-dialog .credential-field-spec > div { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.remote-credential-dialog .credential-field-spec small { color: var(--muted); }
.remote-credential-dialog .spec-chip { padding: 1px 7px; border-radius: 4px; background: var(--surface); border: 1px solid var(--line); color: var(--text); font-size: 12px; }
.remote-credential-dialog .spec-chip.is-required { border-color: var(--accent); color: var(--accent); font-weight: 600; }
.remote-credential-dialog .credential-examples { margin: 8px 0; padding: 10px 12px; border-radius: 6px; background: var(--soft); font-size: 12px; }
.remote-credential-dialog .credential-examples dt { font-weight: 600; }
.remote-credential-dialog .credential-examples dd { margin: 3px 0 8px; overflow-wrap: anywhere; line-height: 1.6; }
.remote-credential-dialog .credential-examples dd:last-child { margin-bottom: 0; }
.remote-credential-dialog .credential-steps { padding-left: 24px; margin: 24px 0; }
.remote-credential-dialog .credential-steps li { padding-left: 4px; margin-bottom: 22px; font-size: 14px; }
.remote-credential-dialog .credential-steps label { display: block; font-size: 14px; }
.remote-credential-dialog .credential-login { display: inline-block; color: var(--accent); padding: 8px 0; }
.remote-credential-dialog .credential-help { font-size: 12px; line-height: 1.8; color: var(--muted); margin-top: 12px; }
.remote-credential-dialog .credential-help summary { cursor: pointer; color: var(--accent); }
.remote-credential-dialog .credential-consent { display: flex; align-items: flex-start; }
.remote-credential-dialog .credential-consent .el-checkbox__label { white-space: normal; line-height: 1.7; font-size: 12px; }
.remote-credential-dialog .credential-consent .el-checkbox__input { margin-top: 3px; }
.remote-credential-dialog .el-dialog__footer>span { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 8px; }
.remote-credential-dialog .el-dialog__footer .el-button { margin: 0; }
</style>
