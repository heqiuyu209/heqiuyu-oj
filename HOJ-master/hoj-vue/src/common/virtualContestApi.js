import axios from 'axios';

const programmingEntry = (kind, id) => '/api/vp/' + encodeURIComponent(kind) + '/' + encodeURIComponent(id);
const programmingRun = id => '/api/vp/runs/' + encodeURIComponent(id);

export default {
  virtualContestRun: cid => axios.get('/api/contests/' + encodeURIComponent(cid) + '/virtual-run'),
  startVirtualContest: (cid, data) => axios.post('/api/contests/' + encodeURIComponent(cid) + '/virtual-run', data),
  programmingVirtualCurrent: (kind, id) => axios.get(programmingEntry(kind, id), { hojInlineError: true }),
  startProgrammingVirtual: (kind, id, data) => axios.post(programmingEntry(kind, id), data, { hojInlineError: true }),
  programmingVirtualRun: id => axios.get(programmingRun(id), { hojInlineError: true }),
  syncProgrammingVirtual: id => axios.post(programmingRun(id) + '/sync', undefined, { hojInlineError: true }),
};
