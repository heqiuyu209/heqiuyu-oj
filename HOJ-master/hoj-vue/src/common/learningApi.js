import axios from 'axios';
export default {
  learningTopics: () => axios.get('/api/learning/topics'),
  learningProblemHistory: params => axios.get('/api/learning/problem-history', { params }),
  learningProfile: uid => axios.get('/api/learning/users/' + encodeURIComponent(uid) + '/profile'),
  learningEvidenceProfile: uid => axios.get('/api/learning/users/' + encodeURIComponent(uid) + '/evidence'),
  trainingPlans: params => axios.get('/api/learning/training-plans', { params }),
  saveTrainingPlan: data => axios.post('/api/learning/training-plans', data),
  trainingPlan: id => axios.get('/api/learning/training-plans/' + encodeURIComponent(id)),
  updateTrainingPlan: (id, data) => axios.put('/api/learning/training-plans/' + encodeURIComponent(id), data),

  // 续学接续（study_resume）。读卡片无副作用；切换/清除/记动作都要带 resumeEpoch 做 CAS。
  studyResume: data => axios.post('/api/learning/resume', data || {}),
  studyResumeState: () => axios.get('/api/learning/resume/state'),
  studyResumeSwitchTarget: data => axios.put('/api/learning/resume/target', data),
  studyResumeClearTarget: resumeEpoch => axios.delete('/api/learning/resume/target', { params: { resumeEpoch } }),
  studyResumeRecordAction: data => axios.put('/api/learning/resume/action', data),

  // 语义记忆（learning_claim 正式表）：证据、分组、合并提案。
  memoryUpgradeSubmission: submitId => axios.post('/api/learning/memory/submission/' + encodeURIComponent(submitId) + '/upgrade'),
  memoryClaims: params => axios.get('/api/learning/memory/claims', { params }),
  memoryCreateClaim: data => axios.post('/api/learning/memory/claims', data, { hojInlineError: true }),
  memoryClaim: claimId => axios.get('/api/learning/memory/claims/' + encodeURIComponent(claimId)),
  memoryAttachEvidence: (claimId, data) => axios.post('/api/learning/memory/claims/' + encodeURIComponent(claimId) + '/evidence', data),
  memoryResolveClaim: claimId => axios.post('/api/learning/memory/claims/' + encodeURIComponent(claimId) + '/resolve'),
  memoryGroups: () => axios.get('/api/learning/memory/groups'),
  memoryCreateGroup: data => axios.post('/api/learning/memory/groups', data),
  memoryRemoveGroupMember: (groupId, claimId) => axios.post('/api/learning/memory/groups/' + encodeURIComponent(groupId) + '/claims/' + encodeURIComponent(claimId) + '/remove'),
  memoryMergeProposals: params => axios.get('/api/learning/memory/merge-proposals', { params }),
  memoryProposeMerge: data => axios.post('/api/learning/memory/merge-proposals', data),
  memoryReviewMerge: (proposalId, data) => axios.post('/api/learning/memory/merge-proposals/' + encodeURIComponent(proposalId) + '/review', data),
  searchCompareUsers: keyword => axios.get('/api/learning/compare/users', { params: { keyword } }),
  learningCompare: users => axios.get('/api/learning/compare', { params: { users: users.join(',') } }),
  contestUpsolveReview: cid => axios.get('/api/learning/upsolve-review/contest/' + encodeURIComponent(cid), { hojInlineError: true }),
  vpUpsolveReview: runId => axios.get('/api/learning/upsolve-review/vp/' + encodeURIComponent(runId), { hojInlineError: true }),
  addUpsolveTodos: data => axios.post('/api/learning/upsolve-review/todos', data, { hojInlineError: true }),
};
