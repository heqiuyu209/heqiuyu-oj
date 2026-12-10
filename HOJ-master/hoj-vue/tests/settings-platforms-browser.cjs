// Actual local Vue/Chrome; every API response is synthetic and external requests are blocked.
const assert = require('assert').strict;
const fs = require('fs'), os = require('os'), path = require('path');
const { spawn } = require('child_process');
const base = process.env.UI_REVIEW_URL || 'http://127.0.0.1:8080';
const output = process.env.UI_REVIEW_OUTPUT || path.join(os.tmpdir(), 'hoj-settings-platforms-review');
const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'hoj-settings-platforms-'));
fs.mkdirSync(output, { recursive: true });
const report = { fixtureOnly: true, checks: [], requests: [], errors: [], validated: false };
let actor = 'alice', accounts = [], ws, cdp;
let rejectedPath, rejection;
let remoteSubmission, nextRemoteId = 500;
let mirroredPractice = false, mirroredPaper = false;
const legacyCfProof = 'HOJ-0123456789abcdef0123456789abcdef';
const shortCfProof = 'HOJ-abcdef0123456789abcdef01';
const user = () => ({ uid: actor, username: actor, roleList: ['default_user'], gender: 'secrecy', avatar: '', solvedList: [], scoreList: [] });
const snapshot = () => ({ accounts: actor === 'alice' ? accounts : [], summary: { localSolved: 0, externalSolved: 0, uniqueSolved: 0, duplicatesRemoved: 0, complete: true } });
function fixture(request) {
  const url = new URL(request.url), p = url.pathname, method = request.method;
  const data = request.postData ? JSON.parse(request.postData) : null;
  report.requests.push({ path: p, method, data });
  if (p === '/api/get-website-config') return { name: 'HOJ', shortName: 'HOJ', openPublicDiscussion: true, openGroupDiscussion: true, openContestComment: true, register: true };
  if (p === '/api/get-user-auth-info') return { roles: ['default_user'] };
  if (p === '/api/msg/unread') return { comment: 0, reply: 0, like: 0, sys: 0, mine: 0 };
  if (p === '/api/get-common-announcement') return { total: 0, records: [] };
  if (p === '/api/get-last-week-submission-statistics') return { dateStrList: [], acCountList: [], totalCountList: [] };
  if (['/api/home-carousel', '/api/get-recent-contest', '/api/get-recent-other-contest', '/api/get-recent-seven-ac-rank', '/api/get-recent-updated-problem'].includes(p)) return [];
  if (p === '/api/learning/accounts') {
    if (url.searchParams.has('cfProblem')) assert.equal(url.searchParams.get('cfProblem'), 'CF-4A');
    if (method === 'POST') accounts.push({ id: 1, platform: data.platform, handle: data.handle, displayName: data.handle,
      profileUrl: 'https://atcoder.jp/users/' + data.handle, verified: false, attempted: null,
      rating: null, maxRating: null, representativeRating: null, ratedSolved: 0, historyComplete: false,
      syncState: 'IDLE', coverage: [], ratingHistory: [], stale: true });
    return snapshot();
  }
  if (p === '/api/learning/accounts/1/proof') {
    accounts[0].proofCode = accounts[0].platform === 'CODEFORCES' ? shortCfProof : 'HOJ-SYNTHETIC-CHECK';
    accounts[0].proofExpiresAt = Date.now() + 600000;
    return snapshot();
  }
  if (p === '/api/learning/accounts/1/verify') { accounts[0].verified = true; accounts[0].proofCode = null; return snapshot(); }
  if (p === '/api/learning/codeforces-sync') {
    if (url.searchParams.has('cfProblem')) assert.equal(url.searchParams.get('cfProblem'), 'CF-4A');
    return snapshot();
  }
  const sync = /^\/api\/learning\/accounts\/(\d+)\/codeforces-sync$/.exec(p);
  if (sync) {
    assert.equal(method, 'POST');
    assert.deepEqual(data, data.runId ? { problem: 'CF-4A', runId: 987, itemKey: 'PROGRAMMING:1414' } : { problem: 'CF-4A' });
    const account = accounts.find(item => item.id === Number(sync[1]));
    assert(account && account.platform === 'CODEFORCES' && account.verified);
    if (!rejectedPath || !p.endsWith(rejectedPath)) account.syncState = 'QUEUED';
    return snapshot();
  }
  if (p === '/api/learning/accounts/1/submission-credentials') {
    if (method === 'PUT') assert.deepEqual(data, { cookieHeader: 't=fixture-session; csrfToken=fixture-camel', version: 0, authorized: true });
    return { configured: method === 'PUT', credentialType: 'BROWSER_SESSION', submissionSupported: true, version: method === 'PUT' ? 1 : 0 };
  }
  if (p === '/api/get-problem-detail') {
    const problemId = url.searchParams.get('problemId');
    return { problem: { id: problemId && problemId.startsWith('CF-') ? 1414 : 1413, problemId, title: '远程提交测试', isRemote: true, type: 0, timeLimit: 1000,
      memoryLimit: 256, stackLimit: 128, description: '仅供浏览器回归', input: '', output: '', examples: '', auth: 1 },
      languages: [{ id: 1, name: 'C++ 17' }], codeTemplate: {}, tags: [], problemCount: { total: 0, ac: 0 } };
  }
  if (p === '/api/languages') return [{ id: 1, name: 'C++ 17', contentType: 'text/x-c++src' }];
  if (p === '/api/get-user-problem-status') return { 1413: { status: -10 }, 1414: { status: -10 } };
  if (p === '/api/get-submission-list') return mirroredPractice
    ? { total: 1, records: [{ submitId: 512, status: 0, judger: 'CodeforcesSync', submitTime: Date.now() }] }
    : { total: 0, records: [] };
  if (p === '/api/papers/runs/987') return {
    id: 987, title: 'CF 同步测评', state: 'IN_PROGRESS', programMode: 'LIVE', scoreRule: 'BEST',
    answerPolicy: 'AFTER_FINISH', explanationPolicy: 'AFTER_FINISH', gradingComplete: true,
    maxScore: 20, answeredCount: mirroredPaper ? 1 : 0,
    items: [{ key: 'PROGRAMMING:1414', kind: 'PROGRAMMING', referenceId: 1414, maxScore: 20, title: 'Watermelon',
      questionType: 'PROGRAMMING', languages: [], codeforcesProblem: 'CF-4A', code: '', answerVisible: true,
      score: mirroredPaper ? 20 : 0, submissionCount: mirroredPaper ? 1 : 0,
      submissions: mirroredPaper ? [{ id: 513, codeforcesSubmissionId: '123', status: 0, score: 20 }] : [] }],
  };
  const codeforces = data && data.pid === 'CF-4A';
  if (p === '/api/personal-remote/accounts') return { submissionSupported: true, accounts: [{ id: 1,
    platform: codeforces ? 'CODEFORCES' : 'NOWCODER', handle: codeforces ? 'fixture_cf' : '12345', ownershipVerified: true, authorized: true }] };
  if (p === '/api/personal-remote/options') return { submissionSupported: true, offerId: 'fixture-offer', languages: codeforces ? { 54: 'C++' } : { 2: 'C++' } };
  if (p === '/api/personal-remote/submissions' && method === 'POST') {
    assert.equal(data.code, 'int main() {}');
    assert.equal(data.languageId, codeforces ? '54' : '2');
    assert.equal(data.accountId, 1);
    remoteSubmission = { submitId: ++nextRemoteId, task: { state: 'QUEUED', submit_attempts: 0 } };
    if (codeforces) remoteSubmission.task = { state: 'NEEDS_REVIEW', error_code: 'BROWSER_VERIFICATION_REQUIRED', submit_attempts: 1, canCloseUnconfirmed: false };
    return remoteSubmission;
  }
  if (remoteSubmission && p === '/api/personal-remote/submissions/' + remoteSubmission.submitId + '/reconcile') {
    assert.equal(method, 'POST');
    assert.equal(remoteSubmission.task.state, 'NEEDS_REVIEW');
    remoteSubmission.task.state = 'RECONCILING';
    return remoteSubmission;
  }
  if (remoteSubmission && p === '/api/personal-remote/submissions/' + remoteSubmission.submitId + '/close-unconfirmed') {
    assert.equal(method, 'POST');
    assert.equal(remoteSubmission.task.state, 'RECONCILING');
    assert.equal(remoteSubmission.task.canCloseUnconfirmed, true);
    remoteSubmission.task = { state: 'FAILED', error_code: 'OWNER_CLOSED', submit_attempts: 1, canCloseUnconfirmed: false };
    return remoteSubmission;
  }
  if (remoteSubmission && p === '/api/personal-remote/submissions/' + remoteSubmission.submitId + '/cancel') {
    assert.equal(remoteSubmission.task.state, 'QUEUED');
    remoteSubmission.task.state = 'CANCELLED';
    return remoteSubmission;
  }
  if (remoteSubmission && p === '/api/personal-remote/submissions/' + remoteSubmission.submitId) return remoteSubmission;
  if (p.includes('/external')) throw Error('Settings requested a public profile instead of its own account list');
  return {};
}
const browser = spawn(process.env.CHROME_PATH || 'C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--headless=new', '--disable-gpu', '--no-first-run', '--disable-extensions', '--disable-background-networking',
  '--remote-debugging-port=0', '--user-data-dir=' + profile, 'about:blank',
], { windowsHide: true, stdio: ['ignore', 'ignore', 'pipe'] });
let stderr = '';
browser.stderr.on('data', data => { stderr = (stderr + data).slice(-2000); });
browser.on('error', error => report.errors.push(error.message));
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const watchdog = setTimeout(() => { browser.kill(); process.exitCode = 1; }, 120000);
async function until(check, description, timeout = 15000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) { if (await check()) return; await sleep(100); }
  throw Error('Timed out: ' + description);
}
const component = name => `(function find(v){if(v.$options.name===${JSON.stringify(name)}||v.$options.__file?.endsWith('/'+${JSON.stringify(name)}+'.vue'))return v;for(const c of v.$children){const r=find(c);if(r)return r}})(document.getElementById('app').__vue__)`;
let ev;
(async () => {
  const portFile = path.join(profile, 'DevToolsActivePort');
  await until(() => { if (browser.exitCode !== null) throw Error(stderr); return fs.existsSync(portFile); }, 'Chrome startup');
  const port = fs.readFileSync(portFile, 'utf8').split('\n')[0];
  const pages = await (await fetch('http://127.0.0.1:' + port + '/json/list')).json();
  ws = new WebSocket(pages.find(p => p.type === 'page').webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = reject; });
  let id = 0;
  const pending = new Map();
  cdp = (method, params = {}) => new Promise((resolve, reject) => {
    const seq = ++id, timer = setTimeout(() => { pending.delete(seq); reject(Error('CDP timeout: ' + method)); }, 15000);
    pending.set(seq, { resolve, reject, timer }); ws.send(JSON.stringify({ id: seq, method, params }));
  });
  ws.onmessage = async event => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      const call = pending.get(message.id); pending.delete(message.id); clearTimeout(call.timer);
      message.error ? call.reject(Error(message.error.message)) : call.resolve(message.result);
    } else if (message.method === 'Runtime.exceptionThrown') report.errors.push(message.params.exceptionDetails.exception?.description || message.params.exceptionDetails.text);
    else if (message.method === 'Fetch.requestPaused') {
      const r = message.params, url = new URL(r.request.url);
      try {
        if (url.origin !== new URL(base).origin) return await cdp('Fetch.failRequest', { requestId: r.requestId, errorReason: 'BlockedByClient' });
        if (!url.pathname.startsWith('/api/')) return await cdp('Fetch.continueRequest', { requestId: r.requestId });
        const data = fixture(r.request);
        const result = rejectedPath && url.pathname.endsWith(rejectedPath) && ['POST', 'PUT'].includes(r.request.method)
          ? { status: 503, msg: rejection } : { status: 200, data };
        await cdp('Fetch.fulfillRequest', { requestId: r.requestId, responseCode: 200,
          responseHeaders: [{ name: 'Content-Type', value: 'application/json' }],
          body: Buffer.from(JSON.stringify(result)).toString('base64') });
      } catch (error) { report.errors.push(error.message); await cdp('Fetch.failRequest', { requestId: r.requestId, errorReason: 'Failed' }).catch(() => {}); }
    }
  };
  ev = async expression => { const r = await cdp('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }); if (r.exceptionDetails) throw Error(JSON.stringify(r.exceptionDetails)); return r.result.value; };
  await cdp('Runtime.enable'); await cdp('Page.enable'); await cdp('Fetch.enable', { patterns: [{ urlPattern: 'http*' }] });
  await cdp('Page.addScriptToEvaluateOnNewDocument', { source: `localStorage.setItem('Web_Language','"zh-CN"');` });
  await cdp('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1080, deviceScaleFactor: 1, mobile: false });
  await cdp('Page.navigate', { url: base + '/home' });
  await until(() => ev(`!!document.getElementById('app')?.__vue__?.$store`), 'Vue app');
  await ev(`(()=>{const s=document.getElementById('app').__vue__.$store;s.commit('changeUserInfo',{userInfo:${JSON.stringify(user())}});s.commit('changeUserToken','settings-fixture-token');return document.getElementById('app').__vue__.$router.push('/setting').then(()=>true)})()`);
  await until(() => ev(`!!document.querySelector('.el-collapse-item__header')`), 'settings route');
  assert.equal(report.requests.filter(r => r.path === '/api/learning/accounts').length, 0, 'Closed panel should not fetch or poll accounts');
  await ev(`[...document.querySelectorAll('.el-collapse-item__header')].find(e=>e.textContent.includes('跨平台账号关联')).click()`);
  await sleep(600);
  report.platformOptions = await ev(`[...document.querySelectorAll('.external-link select option')].map(e=>e.textContent)`);
  assert.deepEqual(report.platformOptions, ['Codeforces', 'AtCoder', '牛客'], 'Settings must expose the server-backed three-platform flow');
  assert(await ev(`${component('ExternalAccounts')}.owner`));
  assert.equal(await ev(`${component('ExternalAccounts')}.uid`), 'alice');
  report.checks.push('Settings mounts the owner component only when expanded, with all three real platforms.');
  await ev(`(()=>{const s=document.querySelector('.external-link select');s.value='ATCODER';s.dispatchEvent(new Event('change',{bubbles:true}));const i=document.querySelector('.external-link input');i.value='fixture_at';i.dispatchEvent(new Event('input',{bubbles:true}))})()`);
  await ev(`document.querySelector('.external-link button').click()`);
  await until(() => ev(`document.querySelector('.external-source')?.textContent.includes('fixture_at')`), 'linked account');
  assert(report.requests.some(r => r.path === '/api/learning/accounts' && r.method === 'POST' && r.data.platform === 'ATCODER' && r.data.handle === 'fixture_at'));
  await ev(`[...document.querySelectorAll('.source-actions button')].find(e=>e.textContent.includes('验证账号归属')).click()`);
  await until(() => ev(`!!document.querySelector('.source-proof')`), 'proof code');
  assert(await ev(`document.querySelector('.source-proof').textContent.includes('Affiliation')`));
  const checkProof = () => ev(`[...document.querySelectorAll('.source-proof button')].find(e=>e.textContent.trim()==='检查校验码').click()`);
  await checkProof();
  await until(() => ev(`!!document.querySelector('.remote-credential-settings button')`), 'verified credential entry');
  await ev(`document.querySelector('.remote-credential-settings button').click()`);
  await until(() => ev(`!!document.querySelector('.credential-status')`), 'session configuration');
  assert(report.requests.some(r => r.path.endsWith('/submission-credentials') && r.method === 'GET'));
  await ev(`${component('RemoteCredentialSettings')}.visible=false`);
  report.checks.push('AtCoder link/proof/verification and session-settings requests reach the canonical API with fixtures.');
  accounts = [{ ...accounts[0], platform: 'CODEFORCES', profileUrl: 'https://codeforces.com/profile/fixture_cf',
    handle: 'fixture_cf', displayName: 'fixture_cf', verified: false, proofCode: legacyCfProof, proofExpiresAt: Date.now() + 600000 }];
  await ev(`${component('ExternalAccounts')}.load(false).then(()=>true)`);
  assert(await ev(`document.querySelector('.external-source').textContent.includes('超过 CF 的 30 字符上限')`));
  assert(!await ev(`!!document.querySelector('.source-proof code')`));
  await ev(`[...document.querySelectorAll('.source-actions button')].find(e=>e.textContent.includes('更换校验码')).click()`);
  await until(() => ev(`document.querySelector('.source-proof code')?.textContent.trim()===${JSON.stringify(shortCfProof)}`), 'short CF code');
  assert.equal(await ev(`document.querySelector('.source-proof a').href`), 'https://codeforces.com/settings/social');
  assert(await ev(`document.querySelector('.source-proof').textContent.includes('English name')`));
  await checkProof();
  await until(() => ev(`document.querySelector('.source-verification')?.textContent.includes('归属已验证')`), 'CF proof verification');
  report.checks.push('Existing oversized Codeforces code prompts replacement and the new code links to Social settings and verification.');
  for (const width of [1440, 390]) {
    await cdp('Emulation.setDeviceMetricsOverride', { width, height: 1080, deviceScaleFactor: 1, mobile: false });
    await sleep(300);
    assert(await ev('document.documentElement.scrollWidth<=innerWidth'), 'Horizontal overflow at ' + width);
    const shot = await cdp('Page.captureScreenshot', { format: 'png' });
    fs.writeFileSync(path.join(output, 'settings-' + width + '.png'), Buffer.from(shot.data, 'base64'));
  }
  actor = 'bob';
  await ev(`(()=>{const s=document.getElementById('app').__vue__.$store;s.commit('changeUserInfo',{userInfo:${JSON.stringify(user())}});s.commit('changeUserToken','settings-bob-token')})()`);
  await until(() => ev(`${component('ExternalAccounts')}?.uid==='bob'&&${component('ExternalAccounts')}.snapshot?.accounts.length===0`), 'new owner context');
  assert(!await ev(`document.querySelector('.external-accounts').textContent.includes('fixture_cf')`));
  await ev(`document.getElementById('app').__vue__.$store.commit('clearUserInfoAndToken')`);
  await until(() => ev(`!${component('ExternalAccounts')}`), 'logout unmount');
  report.checks.push('Owner changes clear the old account view; logout destroys the private panel.');
  const goto = problem => ev(`document.getElementById('app').__vue__.$router.push('/problem/${problem}').then(()=>true)`);
  const sourceLink = () => ev(`document.querySelector('.remote-browser a')?.href`);
  await goto('NC-20323-D2');
  await until(async () => !!await sourceLink(), 'guest NowCoder contest problem link');
  assert.equal(await sourceLink(), 'https://ac.nowcoder.com/acm/contest/20323/D2');
  assert(!await ev(`!!document.querySelector('.remote-browser [aria-expanded]')`));
  await ev(`(()=>{const s=document.getElementById('app').__vue__.$store;s.commit('changeUserInfo',{userInfo:${JSON.stringify(user())}});s.commit('changeUserToken','settings-fixture-token');return true})()`);
  await goto('NC-12345');
  await until(async () => await sourceLink() === 'https://ac.nowcoder.com/acm/problem/12345', 'authenticated NowCoder practice problem link');
  assert.equal(report.requests.filter(r => r.path.startsWith('/api/personal-remote/') || r.path.endsWith('/submission-credentials') && r.method !== 'GET').length, 0);
  assert(!await ev(`!!document.querySelector('.remote-fields')`));
  assert(await ev(`document.querySelector('.remote-browser .el-button--primary').textContent.includes('在本站代交')`));
  await ev(`(()=>{${component('ProblemDetails')}.code='int main() {}';${component('PersonalRemoteSubmit')}.$copyText=value=>{window.copiedNowCoderCode=value;return Promise.resolve()}})()`);
  await until(() => ev(`[...document.querySelectorAll('.remote-browser button')].some(e=>!e.disabled && e.textContent.includes('复制代码'))`), 'copy enabled');
  await ev(`[...document.querySelectorAll('.remote-browser button')].find(e=>e.textContent.includes('复制代码')).click()`);
  assert.equal(await ev('window.copiedNowCoderCode'), 'int main() {}');
  await ev(`document.querySelector('.remote-browser [aria-expanded]').click()`);
  await until(() => ev(`!!document.querySelector('.remote-fields')`), 'optional in-site submission');
  assert.equal(report.requests.filter(r => r.path === '/api/personal-remote/accounts').length, 1);
  assert(!report.requests.some(r => r.path === '/api/personal-remote/options' || r.path === '/api/personal-remote/submissions'));
  report.checks.push('Guest and authenticated NowCoder practice open the exact source and preserve code copy without requesting credentials. Proxy submission remains opt-in.');
  assert(await ev(`document.querySelector('.personal-remote-submit').textContent.includes('在下方编辑器写好代码')`));
  await ev(`document.querySelector('.remote-tools .remote-credential-settings button').click()`);
  const credential = component('RemoteCredentialSettings');
  await until(() => ev(`${credential}.settings?.version===0`), 'credential dialog');
  assert.deepEqual(await ev(`[...document.querySelectorAll('.remote-credential-dialog .credential-examples code')].map(el=>el.textContent)`), [
    't=YOUR_T',
    't=YOUR_T; csrf_token=YOUR_CSRF',
    't=YOUR_T; csrf_token=YOUR_CSRF; NOWCODERUID=YOUR_UID; NOWCODERCLINETID=YOUR_CLIENT; acw_tc=YOUR_ACW',
  ]);
  for (const [cookie, hint] of [
    ['csrf_token=fixture-csrf', '缺少登录字段 t'],
    ['t=fixture-session', '提交时由牛客核对授权'],
    ['t=fixture-session; csrfToken=fixture-csrf', '当前输入有 t 和 csrfToken。保留字段原名'],
    ['t=fixture-session；csrf_token=fixture-csrf', '使用英文等号和分号'],
    ['t=fixture-session; csrf_token=fixture-csrf', '已看到 t 和 csrf_token'],
  ]) {
    await ev(`${credential}.cookieHeader=${JSON.stringify(cookie)}`);
    await until(() => ev(`document.querySelector('.credential-input-hint')?.textContent.includes(${JSON.stringify(hint)})`), hint);
    assert(!await ev(`document.querySelector('.credential-input-hint').textContent.includes('fixture-session')`));
  }
  const noGlobalError = message => ev(`![...document.querySelectorAll(".el-message__content, .el-notification__content")].some(e=>e.textContent.includes(${JSON.stringify(message)}))`);
  rejectedPath = '/submission-credentials';
  rejection = '会话核对模拟失败';
  await ev(`(()=>{const v=${credential};v.cookieHeader='t=fixture-session; csrfToken=fixture-camel';v.authorized=true;return v.save()})()`);
  await until(() => ev(`document.querySelector(".remote-credential-dialog .el-alert")?.textContent.includes(${JSON.stringify(rejection)})`), 'inline authorization error');
  assert(await noGlobalError(rejection));
  rejectedPath = null;
  await ev(`(()=>{const v=${credential};v.cookieHeader='t=fixture-session; csrfToken=fixture-camel';v.authorized=true;return v.save()})()`);
  await until(() => ev(`document.querySelector('.credential-status')?.textContent.includes('已保存牛客登录授权')`), 'authorization saved');
  assert(await ev(`[...document.querySelectorAll('.el-message__content')].some(el=>el.textContent.includes('已核对牛客账号并保存登录授权'))`));
  assert.equal(await ev(`document.querySelector('.remote-credential-dialog input[type=password]').value`), '');
  assert(await ev(`document.querySelector('.remote-credential-dialog').textContent.includes('站内代交仍需通过牛客的提交校验')`));
  await ev(`${credential}.visible=false`);
  report.checks.push('The NowCoder authorization form lists all three formats, detects missing and differently named fields, and confirms saving without retaining the entered cookie.');

  const controls = label => ev(`[...document.querySelectorAll('.personal-remote-submit button')].find(e=>e.textContent.trim()===${JSON.stringify(label)})?.click()`);
  const progress = label => until(() => ev(`document.querySelector('.remote-progress')?.textContent.includes(${JSON.stringify(label)})`), label);
  const mayWithdraw = () => ev(`[...document.querySelectorAll('.remote-progress button')].some(e=>e.textContent.trim()==='撤回排队')`);
  const widget = component('PersonalRemoteSubmit');
  await until(() => ev(`!!${widget}.selected?.authorized && !${widget}.loadingAccounts`), 'authorized account selected');
  await ev(`(()=>{window.remoteNotices=[];${widget}.$message={success:message=>window.remoteNotices.push(message)}})()`);
  rejectedPath = '/personal-remote/options';
  rejection = '语言读取模拟失败';
  await controls('读取源站语言');
  await until(() => ev(`document.querySelector(".remote-error")?.textContent.includes(${JSON.stringify(rejection)})`), 'inline language error');
  assert(await noGlobalError(rejection));
  rejectedPath = null;
  report.checks.push('Authorization and language errors are each rendered once in their own panel, with a successful retry.');
  await controls('读取源站语言');
  await until(() => ev(`${widget}.canSubmit`), 'draft can be submitted');

  const queue = async () => {
    await controls('提交代码到 牛客');
    await progress('OJ 已接收代码 · 等待发送');
    assert(await mayWithdraw());
    assert.equal(await ev('window.remoteNotices[window.remoteNotices.length - 1]'), 'OJ 已接收代码');
  };
  await queue();
  await controls('撤回排队');
  await progress('已撤回排队');
  assert(!await mayWithdraw());

  await queue();
  remoteSubmission.task = { state: 'FAILED', error_code: 'AUTH_REQUIRED', submit_attempts: 0 };
  await controls('核对状态');
  await progress('未发往牛客');
  assert(await ev(`document.querySelector('.remote-progress').textContent.includes('登录可能已过期，也可能缺少代交所需的 Cookie 字段')`));
  assert(!await mayWithdraw());
  assert(!(await ev('window.remoteNotices')).includes('牛客已受理代码'));

  await queue();
  remoteSubmission.task = { state: 'FAILED', error_code: 'SUBMIT_AUTH_REFUSED', submit_attempts: 0 };
  await controls('核对状态');
  await progress('本次牛客代交授权未通过');
  await progress('在本站更新会话授权后再提交');
  assert(!await mayWithdraw());
  report.checks.push('A source denial stops before sending code and presents the OJ session authorization path.');

  await queue();
  remoteSubmission.task = { state: 'SUBMITTING', submit_attempts: 1 };
  await controls('核对状态');
  await progress('正在向牛客发送代码');
  assert(!await mayWithdraw());
  remoteSubmission.task = { state: 'POLLING', submit_attempts: 1, remote_submit_id: 10050 };
  await controls('核对状态');
  await progress('牛客已受理 · 等待判题');
  assert(!await mayWithdraw());
  await controls('核对状态');
  remoteSubmission.task.state = 'COMPLETED';
  remoteSubmission.verdict = 0;
  await controls('核对状态');
  await progress('判题完成 · Accepted');
  assert.equal((await ev('window.remoteNotices')).filter(m => m === '牛客已受理代码').length, 1);
  assert.equal(report.requests.filter(r => r.path.endsWith('/cancel')).length, 1);
  report.checks.push('Queued, sent, source-accepted and judged states have distinct feedback. Only unsent tasks can be withdrawn, and an authorization failure never shows source acceptance.');

  actor = 'alice';
  const practiceAccount = { id: 2, platform: 'CODEFORCES', handle: 'fixture_practice', verified: true, syncState: 'IDLE',
    latestSubmission: { id: '121', verdict: 'WRONG_ANSWER', url: 'https://codeforces.com/contest/4/submission/121' } };
  accounts = [
    { id: 1, platform: 'CODEFORCES', handle: 'fixture_cf', verified: true, syncState: 'IDLE' }, practiceAccount,
    { id: 3, platform: 'CODEFORCES', handle: 'fixture_unverified', verified: false, syncState: 'IDLE' },
    { id: 4, platform: 'NOWCODER', handle: '12345', verified: true, syncState: 'IDLE' },
  ];
  await ev(`document.getElementById('app').__vue__.$store.commit('changeUserInfo',{userInfo:${JSON.stringify(user())}})`);
  const cfStart = report.requests.length;
  await cdp('Page.navigate', { url: base + '/problem/CF-4A' });
  await until(() => ev(`location.pathname==='/problem/CF-4A' && !!document.querySelector('.cf-record-sync button')`), 'Codeforces practice actions');
  assert.equal(await ev(`document.querySelector('.remote-browser .remote-tools a').href`), 'https://codeforces.com/problemset/problem/4/A');
  assert.equal(await ev(`document.querySelector('.remote-browser .remote-tools a').target`), '_blank');
  assert(await ev(`document.querySelector('.remote-browser .remote-tools a').relList.contains('noopener')`));
  assert(!await ev(`!!document.querySelector('.remote-fields, .remote-heading .el-radio-group, #js-right-bottom .el-icon-edit-outline')`));
  assert(await ev(`document.querySelector('.cf-record-sync').textContent.includes('暂无已同步的本题提交')`));
  await ev(`(()=>{${component('ProblemDetails')}.code='int main() {}';${widget}.$copyText=code=>{window.copiedCfCode=code;return Promise.resolve()}})()`);
  await controls('复制代码');
  assert.equal(await ev('window.copiedCfCode'), 'int main() {}');
  await ev(`document.querySelector('.cf-record-sync .el-select input').click()`);
  const option = name => `[...document.querySelectorAll('.el-select-dropdown__item')].find(e=>e.offsetWidth&&e.textContent.trim()===${JSON.stringify(name)})`;
  await until(() => ev(`!!${option('fixture_practice')}`), 'second verified Codeforces account');
  assert(!await ev(`!!${option('fixture_unverified')}`));
  await ev(`${option('fixture_practice')}.click()`);
  await until(() => ev(`document.querySelector('.cf-last-submission')?.textContent.includes('WA')`), 'latest cached verdict for selected account');
  assert.equal(await ev(`document.querySelector('.cf-last-submission a').textContent.trim()`), '#121');
  rejectedPath = '/learning/accounts/2/codeforces-sync';
  rejection = '同步请求模拟失败，请稍后重试';
  await controls('同步 CF 记录');
  await until(() => ev(`document.querySelector('.cf-record-sync [role="alert"]')?.textContent.includes(${JSON.stringify(rejection)})`), 'inline CF sync error');
  assert(await noGlobalError(rejection));
  rejectedPath = null;
  await controls('同步 CF 记录');
  await until(() => ev(`document.querySelector('.cf-record-sync [role="status"]')?.textContent.includes('等待同步')`), 'public sync queued');
  assert.equal(report.requests.filter(r => r.path === '/api/learning/accounts/2/codeforces-sync' && r.method === 'POST').length, 2);
  await ev(`document.querySelector('#tab-mySubmission').click()`);
  practiceAccount.lastSuccessAt = Date.now();
  practiceAccount.syncState = 'IDLE';
  practiceAccount.latestSubmission = { id: '122', verdict: 'OK', url: 'https://codeforces.com/contest/4/submission/122' };
  practiceAccount.projectionAt = practiceAccount.lastSuccessAt;
  mirroredPractice = true;
  await until(() => ev(`document.querySelector('.cf-record-sync [role="status"]')?.textContent.includes('最近同步')`), 'projected sync completion shown');
  assert(await ev(`document.querySelector('.cf-last-submission').textContent.includes('通过（AC）')`));
  assert.equal(await ev(`document.querySelector('.cf-last-submission a').href`), 'https://codeforces.com/contest/4/submission/122');
  await until(() => ev(`document.querySelector('#pane-mySubmission')?.textContent.includes('Accepted')`), 'practice submission list refreshes after projection');
  assert(!report.requests.slice(cfStart).some(r => r.path.startsWith('/api/personal-remote/') || r.path.endsWith('/submission-credentials')));
  for (const width of [1440, 390]) {
    await cdp('Emulation.setDeviceMetricsOverride', { width, height: 1080, deviceScaleFactor: 1, mobile: false });
    await ev(`document.querySelector('.personal-remote-submit').scrollIntoView({block:'center'})`);
    await sleep(260);
    assert(await ev(`(()=>{const row=document.querySelector('.cf-sync-controls'), box=row.getBoundingClientRect();return row.scrollWidth<=row.clientWidth && box.right<=innerWidth && box.left>=0})()`), 'CF sync controls fit at width ' + width);
    const shot = await cdp('Page.captureScreenshot', { format: 'png' });
    fs.writeFileSync(path.join(output, 'codeforces-practice-' + width + '.png'), Buffer.from(shot.data, 'base64'));
  }
  await cdp('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1080, deviceScaleFactor: 1, mobile: false });
  report.checks.push('Codeforces practice copies the editor draft and opens the exact source. Sync retries, progresses, and displays the new submission ID and verdict for the selected account and problem. The controls fit desktop and mobile.');

  await cdp('Page.navigate', { url: base + '/papers/run/987' });
  await until(() => ev(`!!document.querySelector('.cf-paper-actions button')`), 'paper Codeforces controls');
  assert(!await ev(`!!document.querySelector('.cf-paper-actions .cf-last-submission')`));
  assert.equal(await ev(`document.querySelector('.cf-paper-actions > a').href`), 'https://codeforces.com/problemset/problem/4/A');
  await ev(`[...document.querySelectorAll('.cf-paper-actions button')].find(e=>e.textContent.trim()==='同步 CF 记录').click()`);
  await until(() => report.requests.some(r => r.data && r.data.runId === 987), 'paper sync request');
  const paperSync = report.requests.find(r => r.data && r.data.runId === 987);
  assert(paperSync && paperSync.path.endsWith('/codeforces-sync'));
  const paperAccount = accounts.find(account => paperSync.path.endsWith('/' + account.id + '/codeforces-sync'));
  paperAccount.syncState = 'IDLE';
  paperAccount.projectionAt = Date.now();
  mirroredPaper = true;
  await until(() => ev(`document.querySelector('.program-results')?.textContent.includes('CF #123')`), 'paper score refreshes for scoped receipt');
  assert(await ev(`document.querySelector('.program-results').textContent.includes('20 / 20')`));
  report.checks.push('A CF source receipt refreshes the open paper score, and the scoped control hides arbitrary CF history.');

  await cdp('Page.navigate', { url: base + '/problem/CF-4A' });
  await until(() => ev(`!!document.querySelector('.cf-record-sync button')`), 'return to Codeforces practice');

  remoteSubmission = { submitId: ++nextRemoteId, task: { state: 'NEEDS_REVIEW', error_code: 'BROWSER_VERIFICATION_REQUIRED', submit_attempts: 1, canCloseUnconfirmed: false } };
  await ev(`localStorage.setItem('cdutetc:' + ${widget}.storageKey, ${JSON.stringify(JSON.stringify({ requestId: 'fixture_cf_prior_attempt', submitId: remoteSubmission.submitId }))})`);
  await cdp('Page.navigate', { url: base + '/problem/CF-4A' });
  await progress('需要核对源站提交结果');
  await progress('Codeforces 要求在源站浏览器完成本次提交的验证');
  const hasClose = () => ev(`[...document.querySelectorAll('.remote-progress button')].some(e=>e.textContent.trim()==='确认源站无记录')`);
  assert(!await hasClose());
  remoteSubmission.task.canCloseUnconfirmed = true;
  await controls('核对状态');
  await until(hasClose, 'owner closure available');
  await controls('核对源站结果');
  await progress('正在确认Codeforces是否收到代码');
  assert(await hasClose());
  const closes = () => report.requests.filter(r => r.path.endsWith('/close-unconfirmed')).length;
  const submits = report.requests.filter(r => r.path === '/api/personal-remote/submissions' && r.method === 'POST').length;
  const choose = label => ev(`[...document.querySelectorAll('.el-message-box__btns button')].find(e=>e.textContent.trim()===${JSON.stringify(label)}).click()`);
  const closureDialog = () => ev(`[...document.querySelectorAll('.el-message-box__wrapper')].some(e=>e.offsetWidth&&e.textContent.includes('关闭未确认的提交'))`);
  await controls('确认源站无记录');
  await until(closureDialog, 'close confirmation');
  await choose('继续保留');
  await until(async () => !await closureDialog(), 'close confirmation dismissed');
  assert.equal(closes(), 0);
  await controls('确认源站无记录');
  await until(closureDialog, 'reopened close confirmation');
  await choose('确认关闭');
  await progress('已关闭未确认的提交');
  assert(!await ev(`${widget}.canSubmit`));
  assert(!await ev(`!!document.querySelector('.remote-fields')`));
  assert.equal(closes(), 1);
  assert.equal(report.requests.filter(r => r.path === '/api/personal-remote/submissions' && r.method === 'POST').length, submits);
  report.checks.push('Previously saved Codeforces attempts remain viewable and closable during an eligible lookup. Closing one does not make the paused submission controls available.');
  await ev(`document.getElementById('app').__vue__.$store.commit('clearUserInfoAndToken')`);
  await until(() => ev(`!document.querySelector('.cf-record-sync') && document.querySelector('.remote-browser .remote-note')?.textContent.includes('登录 HOJ')`), 'CF account panel cleared on logout');
  assert.equal(await ev(`document.querySelector('.remote-browser .remote-tools a').href`), 'https://codeforces.com/problemset/problem/4/A');
  assert.equal(report.errors.length, 0, report.errors.join('\n'));
  report.validated = true;
})().catch(error => { report.failure = error.stack; process.exitCode = 1; }).finally(async () => {
  clearTimeout(watchdog); if (ws) ws.close();
  const closed = new Promise(resolve => browser.once('close', resolve)); browser.kill();
  await Promise.race([closed, sleep(3000)]);
  if (browser.exitCode !== null && path.dirname(path.resolve(profile)) === path.resolve(os.tmpdir()) && path.basename(profile).startsWith('hoj-settings-platforms-')) fs.rmSync(profile, { recursive: true, force: true });
  fs.writeFileSync(path.join(output, 'settings-platforms.json'), JSON.stringify(report, null, 2));
  console.log(JSON.stringify({ validated: report.validated, checks: report.checks, failure: report.failure, errors: report.errors }));
});
