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
  knowledgeLectureDraft: (id, version, data) =>
    axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/lecture-draft', data, { timeout: 240000 }),
  knowledgeLectureCodeTemplates: (id, version, data) =>
    axios.post(admin + '/documents/' + encodeURIComponent(id) + '/versions/' + version + '/code-templates', data, { timeout: 180000 }),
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
  knowledgeProofreadVideo: data => axios.post(admin + '/video-proofread', data, { timeout: 300000 }),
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
