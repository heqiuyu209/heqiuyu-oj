import axios from 'axios';
const inline = { hojInlineError: true };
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
  aiChat: (chat, config) => axios.post('/api/ai/chat', chat, { timeout: 70000, ...config }),
  aiRecommendations: params => axios.get('/api/ai/recommendations', { params }),
  aiExplainRecommendations: data => axios.post('/api/ai/recommendations/explain', data, { timeout: 70000 }),
  aiCompareAnalyze: data => axios.post('/api/ai/compare/analyze', data, { ...inline, timeout: 70000 }),
};
