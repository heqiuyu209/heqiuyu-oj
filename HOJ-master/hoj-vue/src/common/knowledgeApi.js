import axios from 'axios';
import { videoAccessPath, serializeVideoAccess } from './knowledgeVideo';
const admin = '/api/admin/knowledge';
export default {
  knowledgeLearningPath: () => axios.get('/api/knowledge/learning-path'),
  recordKnowledgeLesson: (lessonId, read) => axios.post('/api/knowledge/learning-path/progress', { lessonId, read }),
  knowledgeDirectory: params => axios.get('/api/knowledge/documents', { params }),
  knowledgeDocument: (id, version) => axios.get('/api/knowledge/documents/' + encodeURIComponent(id), { params: { version } }),
  knowledgeSearch: data => axios.post('/api/knowledge/search', data, { timeout: 35000 }),
  knowledgeAnswer: (data, config) => axios.post('/api/knowledge/answer', data, { timeout: 100000, ...config }),
  knowledgeAdminList: params => axios.get(admin, { params }),
  knowledgeReviewQueue: () => axios.get(admin + '/review-queue'),
  knowledgeAdminDetail: id => axios.get(admin + '/documents/' + encodeURIComponent(id)),
  knowledgeAdminVersion: (id, version) => axios.get(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version),
  knowledgeCleanText: data => axios.post(admin + '/clean-text', data),
  knowledgeApproveIndex: (id, version, data) => axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/approve-index', data),
  knowledgeLectureExcerpt: (id, version, section, topic) =>
    axios.get(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/lecture-excerpt', { params: { section, topic } }),
  knowledgeIndexProgress: (id, version) =>
    axios.get(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/index-progress', { timeout: 6000 }),
  knowledgeReextractPdf: (id, version, data) =>
    axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/reextract', data, { timeout: 30000 }),
  knowledgeAsyncJob: jobId => axios.get(admin + '/async-jobs/' + encodeURIComponent(jobId), { timeout: 15000 }),
  knowledgeLectureDraft: (id, version, data) =>
    axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/lecture-draft', data, { timeout: 30000 }),
  knowledgeLectureCodeTemplates: (id, version, data) =>
    axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/code-templates', data, { timeout: 30000 }),
  adminAttachLearningMaterial: data =>
    axios.post(admin + '/learning-path/attach-material', data),
  knowledgeUpload: (id, data) => axios.post(admin + '/documents' + (id ? '/' + encodeURIComponent(id) + '/versions' : ''), data),
  knowledgeUploadPdf: (id, file, metadata, onUploadProgress) => axios.post(admin + '/documents/' + (id ? encodeURIComponent(id) + '/pdf-versions' : 'pdf'), file, {
    onUploadProgress, params: { async: true, ...metadata }, headers: { 'Content-Type': 'application/pdf' }, timeout: 300000,
  }),
  knowledgeVideoImports: () => axios.get(admin + '/video-imports'),
  knowledgeVideoImport: id => axios.get(admin + '/video-imports/' + encodeURIComponent(id)),
  knowledgeUploadVideo: (file, metadata, options = {}) => axios.post(admin + '/video-imports', file, {
    ...options, params: metadata, headers: { 'Content-Type': /\.webm$/i.test(file.name) ? 'video/webm' : 'video/mp4' }, timeout: 600000,
  }),
  knowledgeImportVideoUrl: (payload, options = {}) => axios.post(admin + '/video-imports/url', payload, {
    ...options, timeout: 30000,
  }),
  knowledgeProofreadVideo: data => axios.post(admin + '/video-proofread', data, { timeout: 30000 }),
  knowledgeVideoCommand: (id, action, data) => axios.post(admin + '/video-imports/' + encodeURIComponent(id) + '/' + action, data),
  knowledgeVideoAccess: (resource, current = () => true) => {
    const path = videoAccessPath(resource);
    return serializeVideoAccess(path, () => current() ? axios.post(path, null, { params: !resource.maintenance && !resource.draft ? { version: resource.version } : {}, timeout: 15000 }) : null);
  },
  knowledgeVideoClear: resource => {
    const path = videoAccessPath(resource);
    return serializeVideoAccess(path, () => axios.delete(path, { timeout: 10000 }));
  },
  knowledgeOriginal: (id, version, maintenance = false) => axios.get(maintenance
    ? admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/original'
    : '/api/knowledge/documents/' + encodeURIComponent(id) + '/original', { params: maintenance ? {} : { version }, responseType: 'blob', timeout: 30000 }),
  knowledgeChange: (id, action, data) => action === 'visibility'
    ? axios.put(admin + '/documents/' + encodeURIComponent(id) + '/visibility', data)
    : axios.post(admin + '/documents/' + encodeURIComponent(id) + '/' + action, data),
};

export async function pollKnowledgeAsyncJob(jobId, options = {}) {
  const intervalMs = options.intervalMs || 1500;
  const maxWaitMs = options.maxWaitMs || 600000;
  const startedAt = Date.now();
  const isCancelled = typeof options.isCancelled === 'function' ? options.isCancelled : () => false;
  const onProgress = typeof options.onProgress === 'function' ? options.onProgress : null;
  while (!isCancelled()) {
    const response = await axios.get(admin + '/async-jobs/' + encodeURIComponent(jobId), { timeout: 15000 });
    const body = response && response.data ? response.data : null;
    if (!body || body.status !== 200 || !body.data) {
      const err = new Error(body && body.msg ? body.msg : '读取异步任务状态失败');
      err.response = { data: body || { status: 500, msg: err.message } };
      throw err;
    }
    const job = body.data;
    if (onProgress) onProgress(job);
    if (job.state === 'SUCCEEDED') return job.result;
    if (job.state === 'FAILED') {
      const status = job.errorStatus || 500;
      const msg = job.errorMessage || '异步任务执行失败，请稍后重试';
      const err = new Error(msg);
      err.response = { status, data: { status, msg } };
      throw err;
    }
    if (Date.now() - startedAt >= maxWaitMs) {
      const err = new Error('任务处理超时，请稍后刷新查看状态');
      err.response = { status: 504, data: { status: 504, msg: err.message } };
      throw err;
    }
    await new Promise(resolve => setTimeout(resolve, intervalMs));
  }
  return null;
}
