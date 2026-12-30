import axios from 'axios';
const base = platform => '/api/admin/remote-sources/' + (['atcoder', 'nowcoder', 'qoj'].includes(platform) ? platform : 'codeforces');
const statementsBase = '/api/admin/remote-sources/statements';
const contestsBase = '/api/admin/remote-contests';
export default {
  remoteCatalogue: (params, platform = 'codeforces') => axios.get(base(platform), { params }),
  remoteNowCoderLookup: sourceId => axios.post(base('nowcoder') + '/lookup', { sourceId }),
  remoteCatalogueSync: (platform = 'codeforces') => axios.post(base(platform) + '/sync'),
  remoteImport: problemKey => axios.post(statementsBase + '/imports', { problemKey }),
  remoteStatement: problemKey => axios.get(statementsBase, { params: { problemKey } }),
  remoteStatementRefresh: (problemKey, autoRefresh) => axios.post(statementsBase + '/refresh', { problemKey, autoRefresh }),
  previewCodeforcesHtml: data => axios.post(base('codeforces') + '/statements/html-preview', data),
  qojRegister: data => axios.post(base('qoj') + '/register', data),
  qojPreviewHtml: data => axios.post(base('qoj') + '/preview-html', data),
  qojImportTraining: data => axios.post(base('qoj') + '/import-training', data),
  remoteStatementSave: (language, data) => axios.post(statementsBase + '/' + language, data),
  remoteTranslate: data => axios.post('/api/admin/remote-sources/translation', data, { timeout: 70000 }),
  publicRemoteStatement: pid => axios.get('/api/problems/' + encodeURIComponent(pid) + '/statements'),
  searchRemoteContests: (source, keyword = '') => axios.get(contestsBase + '/search', { params: { source, keyword } }),
  previewRemoteContest: data => axios.post(contestsBase + '/preview', data),
  importRemoteContest: data => axios.post(contestsBase + '/import', data, { timeout: 120000 }),
  importContestGhostBoard: (cid, contestKey) => axios.post(contestsBase + '/ghost-board/' + encodeURIComponent(cid) + '/import', { contestKey }, { timeout: 120000 }),
  clearContestGhostBoard: cid => axios.delete(contestsBase + '/ghost-board/' + encodeURIComponent(cid)),
};
