import axios from 'axios';
import store from '@/store';
const inline = { hojInlineError: true };

function httpError(status, msg, raw) {
  return {
    response: {
      status: status || 500,
      data: raw && typeof raw === 'object' ? raw : { status: status || 500, msg: msg || '' },
    },
  };
}

async function postSseStream(url, payload, handlers) {
  const opts = handlers || {};
  const headers = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream, application/json',
    'Url-Type': 'general',
  };
  const token = localStorage.getItem('token');
  if (token) headers.Authorization = token;
  const epoch = store.getters.authEpoch;
  const response = await window.fetch(url, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal: opts.signal,
  });
  if (epoch !== store.getters.authEpoch) {
    throw new axios.Cancel('Previous login session');
  }
  const refreshedToken = response.headers.get('authorization');
  if (response.headers.get('refresh-token') && refreshedToken) {
    store.commit('refreshUserToken', refreshedToken);
  }
  const contentType = String(response.headers.get('content-type') || '').toLowerCase();
  if (!response.ok) {
    let body = null;
    try { body = await response.json(); } catch (_) { body = null; }
    throw httpError((body && body.status) || response.status, body && body.msg, body);
  }
  if (contentType.indexOf('text/event-stream') < 0 || !response.body || !response.body.getReader) {
    const body = await response.json();
    if (body && body.status !== undefined && body.status !== 200) {
      throw httpError(body.status, body.msg, body);
    }
    return { data: body };
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  let doneResult = null;
  const processBlock = block => {
    const lines = block.split(/\r?\n/);
    let eventName = 'message';
    const dataLines = [];
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (!line || line.charAt(0) === ':') continue;
      if (line.indexOf('event:') === 0) eventName = line.slice(6).trim();
      else if (line.indexOf('data:') === 0) dataLines.push(line.slice(5).replace(/^ /, ''));
    }
    if (!dataLines.length) return;
    const raw = dataLines.join('\n');
    let parsed;
    try { parsed = JSON.parse(raw); } catch (_) { parsed = raw; }
    if (eventName === 'status' && parsed && parsed.text && typeof opts.onStatus === 'function') {
      opts.onStatus(parsed.text);
    } else if (eventName === 'delta' && parsed && typeof parsed.content === 'string' && typeof opts.onDelta === 'function') {
      opts.onDelta(parsed.content);
    } else if (eventName === 'error') {
      const status = (parsed && parsed.status) || 500;
      const msg = (parsed && parsed.message) || (parsed && parsed.msg) || '请求失败';
      throw httpError(status, msg, { status, msg });
    } else if (eventName === 'done') {
      if (parsed && parsed.status !== undefined && parsed.status !== 200) {
        throw httpError(parsed.status, parsed.msg, parsed);
      }
      doneResult = { data: parsed };
    }
  };
  while (true) {
    const step = await reader.read();
    if (step.done) break;
    buffer += decoder.decode(step.value, { stream: true });
    let match;
    while ((match = /\r?\n\r?\n/.exec(buffer)) !== null) {
      const block = buffer.slice(0, match.index);
      buffer = buffer.slice(match.index + match[0].length);
      processBlock(block);
    }
  }
  buffer += decoder.decode();
  if (buffer.trim()) processBlock(buffer);
  if (!doneResult) throw httpError(502, '流式回答未正常结束');
  return doneResult;
}

export default {
  learningReview: (kind, id) => axios.get('/api/learning/reviews/' + kind + '/' + id, inline),
  explainLearningReview: (kind, id, data) => axios.post('/api/learning/reviews/' + kind + '/' + id + '/explain', data, { ...inline, timeout: 70000 }),
  aiLearningRun: id => axios.get('/api/ai/agent/runs/' + encodeURIComponent(id), inline),
  accountTasks: params => axios.get('/api/learning/account-tasks', { ...inline, params }),
  addAccountTask: data => axios.post('/api/learning/account-tasks', data, inline),
  updateAccountTask: (id, data) => axios.patch('/api/learning/account-tasks/' + id, data, inline),
  deleteAccountTask: (id, revision) => axios.delete('/api/learning/account-tasks/' + id, { ...inline, params: { revision } }),
  editAccountTask: (id, data) => axios.put('/api/learning/account-tasks/' + id, data, inline),
  importAccountTasks: items => axios.post('/api/learning/account-tasks/import', items, inline),
  forgetAiHistory: token => axios.delete('/api/ai/chat/history/' + encodeURIComponent(token), { hojInlineError: true }),
  aiProblemContext: (reference, config) => axios.post('/api/ai/problem-context', reference, config),
  aiSettings: config => axios.get('/api/ai/settings', config),
  saveAiSettings: (settings, config) => axios.put('/api/ai/settings', settings, config),
  removeAiSettings: config => axios.delete('/api/ai/settings', config),
  aiListModels: (settings, config) => axios.post('/api/ai/models', settings, { timeout: 20000, ...config }),
  aiChat: (chat, config) => axios.post('/api/ai/chat', chat, { timeout: 70000, ...config }),
  aiChatStream: (chat, handlers) => postSseStream('/api/ai/chat/stream', chat, handlers),
  adminDataScreenAiStream: (payload, handlers) => postSseStream('/api/admin/data-screen/ai-analyze/stream', payload, handlers),
  aiRecommendations: params => axios.get('/api/ai/recommendations', { params }),
  aiExplainRecommendations: data => axios.post('/api/ai/recommendations/explain', data, { timeout: 70000 }),
  aiCompareAnalyze: data => axios.post('/api/ai/compare/analyze', data, { ...inline, timeout: 70000 }),
  aiProblemCbmCheck: (data, config) => axios.post('/api/ai/problem-cbm-check', data, { ...inline, timeout: 22000, ...config }),
  aiProactiveFeedback: data => axios.post('/api/ai/proactive-feedback', data, { ...inline, timeout: 8000 }),
  adminGetSharedAiModel: () => axios.get('/api/admin/ai/shared-model', inline),
  adminGetAiObservabilitySummary: days => axios.get('/api/admin/ai/observability/summary', { params: { days }, ...inline }),
  adminGetAiPolicyRules: () => axios.get('/api/admin/ai/policy/rules', inline),
  adminUpdateAiPolicyRule: (ruleKey, data) => axios.put('/api/admin/ai/policy/rules/' + encodeURIComponent(ruleKey), data, inline),
  adminGetAiPolicyAudit: days => axios.get('/api/admin/ai/policy/audit', { params: { days }, ...inline }),
  adminSaveSharedAiModel: data => axios.put('/api/admin/ai/shared-model', data, inline),
  adminTestSharedAiModel: () => axios.post('/api/admin/ai/shared-model/test', undefined, { ...inline, timeout: 25000 }),
  adminListSharedAiModels: data => axios.post('/api/admin/ai/shared-model/models', data, { ...inline, timeout: 20000 }),
  adminDeleteSharedAiModel: () => axios.delete('/api/admin/ai/shared-model', inline),
  adminAiAuthorSimilar: data => axios.post('/api/admin/ai/author/similar', data, inline),
  adminAiAuthorDraft: data => axios.post('/api/admin/ai/author/draft', data, { ...inline, timeout: 90000 }),
  adminAiAuthorRepair: data => axios.post('/api/admin/ai/author/repair', data, { ...inline, timeout: 90000 }),
  adminAiAuthorStress: data => axios.post('/api/admin/ai/author/stress', data, { ...inline, timeout: 65000 }),
  adminAiAuthorGenerateCases: data => axios.post('/api/admin/ai/author/generate-cases', data, { ...inline, timeout: 65000 }),
  contestProctorSession: data => axios.post('/api/contest/proctor/session', data, inline),
  contestProctorEvents: data => axios.post('/api/contest/proctor/events', data, inline),
  contestProctorSnapshot: data => axios.post('/api/contest/proctor/snapshot', data, inline),
  contestProctorAdminSummary: cid => axios.get('/api/contest/proctor/admin/summary', { params: { cid }, ...inline }),
  contestProctorAdminDetail: (cid, uid) => axios.get('/api/contest/proctor/admin/detail', { params: { cid, uid }, ...inline }),
  contestProctorAdminReview: data => axios.put('/api/contest/proctor/admin/review', data, inline),
  acceptDiscussionComment: (did, commentId) => axios.put('/api/discussion/accept', null, { params: commentId != null ? { did, commentId } : { did }, ...inline }),
  adminGetLearningPath: () => axios.get('/api/admin/knowledge/learning-path', inline),
  adminSaveLearningPath: data => axios.put('/api/admin/knowledge/learning-path', data, inline),
};
