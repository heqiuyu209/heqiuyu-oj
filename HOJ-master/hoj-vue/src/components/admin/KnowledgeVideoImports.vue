<template>
  <section class="knowledge-surface video-imports" :aria-label="$t('m.KV_Title')">
    <header class="video-import-heading"><div><h3>{{ $t('m.KV_Title') }}</h3><p class="knowledge-muted">{{ $t('m.KV_Subtitle') }}</p></div><el-button v-if="!embedded" type="text" :disabled="saving" @click="close">{{ $t('m.KV_Collapse') }}</el-button></header>
    <el-alert v-if="configured === false" :title="$t('m.KV_Not_Configured')" type="info" :closable="false" />
    <p v-if="error" class="knowledge-error" role="alert">{{ error }}</p>
    <div class="video-import-layout">
      <aside>
        <form class="video-upload" @submit.prevent="submitImport">
          <h4>{{ targetId ? $t('m.KV_Add_For_Doc') : $t('m.KV_Add_Title') }}</h4>
          <el-radio-group v-model="sourceMode" size="mini" class="video-mode-switch" :disabled="saving">
            <el-radio-button label="file">{{ $t('m.KV_Mode_File') }}</el-radio-button>
            <el-radio-button label="url">{{ $t('m.KV_Mode_Url') }}</el-radio-button>
          </el-radio-group>
          <el-input v-if="sourceMode === 'url'" v-model="videoUrl" :aria-label="$t('m.KV_Mode_Url')" :placeholder="$t('m.KV_Url_PH')" maxlength="2048" :disabled="saving" class="video-url-input" />
          <el-input v-model="uploadTitle" :aria-label="$t('m.KA_Doc_Title_Label')" :placeholder="sourceMode === 'url' ? $t('m.KV_Title_Url_PH') : $t('m.KV_Title_File_PH')" maxlength="200" :disabled="saving" />
          <div class="knowledge-toolbar"><el-select v-model="visibility" :aria-label="$t('m.KA_Visibility_Label')" :disabled="saving || !!targetId"><el-option :label="$t('m.KA_Vis_Admin')" value="ADMIN" /><el-option :label="$t('m.KA_Vis_Public')" value="PUBLIC" /></el-select><el-select v-model="language" :disabled="saving"><el-option :label="$t('m.KV_Lang_Auto')" value="auto" /><el-option :label="$t('m.KV_Lang_Zh')" value="zh" /><el-option :label="$t('m.KV_Lang_En')" value="en" /></el-select></div>
          <input v-if="sourceMode === 'file'" ref="file" type="file" accept=".mp4,.webm" :disabled="saving" @change="chooseFile" />
          <p class="knowledge-muted">{{ sourceMode === 'url' ? $t('m.KV_Hint_Url') : $t('m.KV_Hint_File') }}</p>
          <small class="knowledge-muted">{{ $t('m.KV_Master_Hint') }}</small>
          <el-progress v-if="uploading && sourceMode === 'file'" :percentage="uploadProgress" :stroke-width="7" />
          <el-button native-type="submit" type="primary" :icon="sourceMode === 'url' ? 'el-icon-link' : 'el-icon-upload2'" :loading="uploading" :disabled="submitDisabled">{{ submitLabel }}</el-button>
        </form>
        <div class="video-task-heading"><h4>{{ $t('m.KV_Task_List_Title') }}</h4><el-button type="text" icon="el-icon-refresh" :disabled="refreshing" @click="refresh">{{ $t('m.KV_Refresh') }}</el-button></div>
        <p v-if="!tasks.length" class="knowledge-muted">{{ $t('m.KV_No_Tasks') }}</p>
        <button v-for="task in tasks" :key="task.id" type="button" :class="['video-task', {selected: selected && selected.id === task.id}]" :disabled="saving" @click="select(task.id)"><strong>{{ task.title }}</strong><span>{{ stateLabel(task) }}</span><small v-if="task.durationMs">{{ clock(task.processedMs || 0) }} / {{ clock(task.durationMs) }}</small></button>
        <small class="knowledge-muted">{{ $t('m.KV_Quota_Hint') }}</small>
      </aside>
      <div class="video-review">
        <div v-if="!selected" class="knowledge-empty"><i class="el-icon-video-camera" /><h3>{{ $t('m.KV_Select_Task_Title') }}</h3><p>{{ $t('m.KV_Select_Task_Hint') }}</p></div>
        <template v-else>
          <h4>{{ selected.title }}</h4><p class="knowledge-muted" role="status">{{ selected.sourceName }} · {{ stateLabel(selected) }}</p>
          <p v-if="['QUEUED','RUNNING'].includes(selected.state) && selected.stage === 'DOWNLOAD'" class="knowledge-muted"><i v-if="selected.state === 'RUNNING'" class="el-icon-loading" /> {{ $t('m.KV_Download_Hint') }}</p>
          <el-progress v-if="['QUEUED','RUNNING'].includes(selected.state) && selected.durationMs" :percentage="Math.floor((selected.processedMs || 0) / selected.durationMs * 100)" />
          <p v-if="selected.state === 'FAILED'" class="knowledge-error">{{ failureLabel(selected.lastError) }}</p>
          <div v-if="selected.state === 'READY'" class="video-review-form">
            <label>{{ $t('m.KV_Save_Title_Label') }}<el-input v-model="draftTitle" maxlength="200" :disabled="saving" /></label>
            <el-checkbox v-if="selected.targetDocumentId" v-model="asNew" :disabled="saving">{{ $t('m.KV_Save_As_New') }}</el-checkbox>
            <div class="knowledge-actions video-review-save"><el-button type="primary" :loading="saving && !uploading" :disabled="saving || proofreading || !draftTitle.trim()" @click="save">{{ $t('m.KV_Save_Btn') }}</el-button><el-button size="small" icon="el-icon-magic-stick" :loading="cleaning" :disabled="saving || cleaning || proofreading" @click="cleanCaptions">{{ $t('m.KV_Clean_Btn') }}</el-button><el-button size="small" type="primary" plain icon="el-icon-cpu" :loading="proofreading" :disabled="saving || cleaning || proofreading || !captions" @click="proofreadCaptions">{{ $t('m.KV_Proofread_Btn') }}</el-button><small class="knowledge-muted">{{ reviewed ? $t('m.KV_Save_Reviewed_Hint') : $t('m.KV_Save_Raw_Hint') }}{{ $t('m.KV_Save_Publish_Hint') }}</small></div>
            <KnowledgeVideo :key="selected.id" :resource="{ id: selected.id, draft: true }" :content="captions" :source="{ name: selected.sourceName, extractionMode: 'ASR' }" :editable="!saving" :allowed="canMaintain" @input="captions=$event;reviewed=true;error=''" />
          </div>
          <div class="knowledge-actions video-task-actions">
            <template v-if="selected.state === 'FAILED'"><el-button :disabled="saving" @click="retry(false)">{{ $t('m.KV_Retry_Checkpoint') }}</el-button><el-button :disabled="saving" @click="retry(true)">{{ $t('m.KV_Retry_Restart') }}</el-button></template>
            <el-button v-if="selected.state === 'SAVED'" type="primary" @click="$emit('open', {id:selected.documentId,version:selected.version})">{{ $t('m.KV_View_Saved') }}</el-button>
            <el-button v-else type="text" :disabled="saving" @click="cancel">{{ $t('m.KV_Cancel_Task') }}</el-button>
          </div>
        </template>
      </div>
    </div>
  </section>
</template>
<script>
import axios from 'axios';
import api from '@/common/api';
import { pollKnowledgeAsyncJob } from '@/common/knowledgeApi';
import authoringGuard, { confirmAuthoringDiscard } from '@/common/authoringGuard';
import { requestId, responseData, errorMessage } from '@/common/objective';
import { videoTranscript, videoClock } from '@/common/knowledgeVideo';
import KnowledgeVideo from '@/components/oj/learning/KnowledgeVideo';
export default {
  name: 'KnowledgeVideoImports', mixins: [authoringGuard], components: { KnowledgeVideo },
  props: {
    embedded: { type: Boolean, default: false },
    initialTaskId: { type: String, default: null },
    targetId: { type: String, default: null },
    expectedRevision: { type: Number, default: null },
    title: { type: String, default: '' },
    scope: { type: String, default: 'ADMIN' },
  },
  data() { return { sourceMode: 'file', videoUrl: '', uploadTitle: this.title, visibility: this.scope, language: 'auto', file: null, fileIdentity: '', nonce: requestId(), tasks: [], configured: null, selected: null, captions: '', draftTitle: '', reviewed: false, asNew: false, saveNonce: '', saving: false, cleaning: false, proofreading: false, uploading: false, uploadProgress: 0, refreshing: false, error: '', generation: 0, listRequest: 0, detailRequest: 0 }; },
  computed: {
    identity() { const getters = this.$store.getters; return [getters.userInfo.uid, getters.authEpoch, (getters.userInfo.roleList || []).slice().sort().join(',')].join(':'); },
    canMaintain() { return (this.$store.getters.userInfo.roleList || []).some(role => ['root','admin'].includes(role)); },
    submitDisabled() {
      if (this.saving || this.configured === false) return true;
      if (this.sourceMode === 'url') return !this.videoUrl.trim();
      return !this.file || !this.uploadTitle.trim();
    },
    submitLabel() {
      if (this.sourceMode === 'url') return this.uploading ? this.$t('m.KV_Btn_Fetching') : this.$t('m.KV_Btn_Fetch_Start');
      return this.uploading ? this.$t('m.KV_Btn_Uploading') : this.$t('m.KV_Btn_Upload_Start');
    },
    authoringState() { return this.file || this.videoUrl.trim() || this.selected && this.selected.state === 'READY' ? { sourceMode: this.sourceMode, videoUrl: this.videoUrl, fileIdentity: this.fileIdentity, uploadTitle: this.uploadTitle, visibility: this.visibility, language: this.language, captions: this.captions, title: this.draftTitle, asNew: this.asNew } : null; },
    authoringDiscardMessage() { return '未上传的视频和未保存的字幕修改将丢失，服务端转写任务会保留。是否放弃本次编辑？'; },
  },
  watch: {
    scope(value) { if (this.targetId) this.visibility = value; },
    initialTaskId(value) { if (value && this.canMaintain && (!this.selected || this.selected.id !== value)) this.select(value); },
    videoUrl() { this.nonce = requestId(); },
    identity() { this.generation++; this.listRequest++; this.detailRequest++; if (this.uploadCancellation) this.uploadCancellation.cancel(); this.file = null; this.fileIdentity = ''; this.videoUrl = ''; this.selected = null; this.captions = ''; this.tasks = []; this.error = ''; this.saving = false; this.cleaning = false; this.proofreading = false; this.uploading = false; this.refreshing = false; this.markAuthoringClean(); if (this.canMaintain) this.refresh(); },
  },
  mounted() { this.markAuthoringClean(); this.refresh(); if (this.initialTaskId && this.canMaintain) this.select(this.initialTaskId); this.timer = setInterval(() => { if (!document.hidden && !this.saving) this.refresh(); }, 5000); },
  beforeDestroy() { this.generation++; clearInterval(this.timer); if (this.uploadCancellation) this.uploadCancellation.cancel(); },
  methods: {
    hasUnsavedAuthoring() { return !!this.file || authoringGuard.methods.hasUnsavedAuthoring.call(this); },
    clock: videoClock,
    current(identity, generation) { return this.canMaintain && identity === this.identity && generation === this.generation && !this._isBeingDestroyed; },
    stateLabel(task) {
      if (task.state === 'QUEUED') {
        if (task.stage === 'DOWNLOAD') return this.$t('m.KV_State_Queued_Download');
        return task.stage === 'PROBE' ? this.$t('m.KV_State_Queued_Probe') : this.$t('m.KV_State_Queued_Transcribe');
      }
      if (task.state === 'RUNNING') {
        if (task.stage === 'DOWNLOAD') return this.$t('m.KV_State_Running_Download');
        return task.stage === 'PROBE' ? this.$t('m.KV_State_Running_Probe') : this.$t('m.KV_State_Running_Transcribe');
      }
      if (task.state === 'READY') return this.$t('m.KV_State_Ready');
      if (task.state === 'FAILED') return this.$t('m.KV_State_Failed');
      if (task.state === 'SAVED') return this.$t('m.KV_State_Saved');
      return task.state;
    },
    failureLabel(code) { return { VIDEO_NON_PUBLIC_URL: '目标地址解析为内网或代理 Fake-IP，已被安全策略拦截；请将视频域名加入代理直连绕过列表或改用本地上传。', VIDEO_PLATFORM_BLOCKED: '视频平台拒绝服务端直抓（风控或版权/登录限制），请改用本地上传或 MP4/WebM 直链。', VIDEO_DOWNLOAD_FAILED: '视频链接抓取失败，请检查链接可访问性或改用本地上传后重试。', ACCESS_REVOKED: '原处理账号已失去管理权限，可由当前管理员重试。', VIDEO_MODEL_CHANGED: '转写模型已变化，请重新转写整个视频。', VIDEO_NO_SPEECH: '没有识别到语音，请检查音轨或重新上传。', VIDEO_TRANSCRIPT_LIMIT: '字幕超过限制，请拆分视频。', VIDEO_DURATION_LIMIT: '视频超过 2 小时，请拆分。', VIDEO_UNSUPPORTED_CODEC: '请转换为 H.264 / AAC MP4 或常见 WebM 后重新上传。', VIDEO_NO_AUDIO: '视频没有可用音轨，请重新上传包含讲解的视频。', VIDEO_SOURCE_CHANGED: '视频原件已改变，请重新上传。', VIDEO_ASSET_MISSING: '视频原件缺失，请重新上传。', VIDEO_RESOURCE_LIMIT: '处理超过资源限制，可拆分或降低分辨率后重试。' }[code] || '本地视频处理暂不可用，可稍后从检查点重试。'; },
    chooseFile(event) { const file = event.target.files[0]; if (!file) return; if (!/\.(mp4|webm)$/i.test(file.name) || file.size < 12 || file.size > 1073741824) { this.error = '请选择 1 GiB 以内的 MP4 / WebM 视频。'; event.target.value = ''; return; } this.file = file; this.fileIdentity = requestId(); this.nonce = requestId(); this.error = ''; if (!this.uploadTitle.trim()) this.uploadTitle = Array.from(file.name.replace(/\.(mp4|webm)$/i, '')).slice(0, 200).join(''); },
    async refresh() {
      if (!this.canMaintain || this.refreshing) return;
      const identity = this.identity, generation = this.generation, request = ++this.listRequest; this.refreshing = true;
      try { const data = responseData(await api.knowledgeVideoImports()); if (!this.current(identity, generation) || request !== this.listRequest) return; this.tasks = data.items; this.configured = data.configured; if (this.selected && ['QUEUED','RUNNING','FAILED'].includes(this.selected.state) && !this.hasUnsavedAuthoring()) await this.loadDetail(this.selected.id); }
      catch (error) { if (this.current(identity, generation)) this.error = errorMessage(error); }
      finally { if (this.current(identity, generation) && request === this.listRequest) this.refreshing = false; }
    },
    async loadDetail(id) {
      const identity = this.identity, generation = this.generation, request = ++this.detailRequest;
      const data = responseData(await api.knowledgeVideoImport(id));
      if (!this.current(identity, generation) || request !== this.detailRequest) return;
      this.selected = data; this.captions = data.content || ''; this.draftTitle = data.title; this.reviewed = false; this.asNew = false; this.saveNonce = requestId(); this.markAuthoringClean();
    },
    async select(id) { const identity = this.identity, generation = this.generation; if (!await confirmAuthoringDiscard(this) || !this.current(identity, generation)) return; try { this.error = ''; await this.loadDetail(id); } catch (error) { if (this.current(identity, generation)) this.error = errorMessage(error); } },
    submitImport() {
      if (this.sourceMode === 'url') {
        this.importUrl();
      } else {
        this.upload();
      }
    },
    async importUrl() {
      const url = this.videoUrl.trim();
      if (this.saving || !url) return;
      const identity = this.identity, generation = this.generation;
      this.saving = true; this.uploading = true; this.error = ''; this.uploadCancellation = axios.CancelToken.source();
      try {
        const data = responseData(await api.knowledgeImportVideoUrl({
          url,
          title: this.uploadTitle.trim(),
          visibility: this.visibility,
          language: this.language,
          requestId: this.nonce,
          targetDocumentId: this.targetId || undefined,
          expectedRevision: this.targetId ? this.expectedRevision : undefined,
        }, { cancelToken: this.uploadCancellation.token }));
        if (!this.current(identity, generation)) return;
        this.videoUrl = ''; this.nonce = requestId(); this.markAuthoringClean();
        await this.loadDetail(data.id);
        this.$message.success(this.$t('m.KV_Fetch_Success'));
      } catch (error) {
        if (this.current(identity, generation) && !axios.isCancel(error)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, generation)) { this.saving = false; this.uploading = false; this.refresh(); }
      }
    },
    async upload() {
      if (this.saving || !this.file || !this.uploadTitle.trim()) return;
      const identity = this.identity, generation = this.generation; this.saving = true; this.uploading = true; this.uploadProgress = 0; this.error = ''; this.uploadCancellation = axios.CancelToken.source();
      try {
        const data = responseData(await api.knowledgeUploadVideo(this.file, { title: this.uploadTitle, visibility: this.visibility, language: this.language, fileName: this.file.name, requestId: this.nonce, targetDocumentId: this.targetId || undefined, expectedRevision: this.targetId ? this.expectedRevision : undefined }, { cancelToken: this.uploadCancellation.token, onUploadProgress: event => { if (this.current(identity, generation) && event.total) this.uploadProgress = Math.min(100, Math.floor(event.loaded / event.total * 100)); } }));
        if (!this.current(identity, generation)) return; this.file = null; this.fileIdentity = ''; this.$refs.file.value = ''; this.markAuthoringClean(); await this.loadDetail(data.id); this.$message.success(this.$t('m.KV_Upload_Success'));
      } catch (error) { if (this.current(identity, generation) && !axios.isCancel(error)) this.error = errorMessage(error); }
      finally { if (this.current(identity, generation)) { this.saving = false; this.uploading = false; this.refresh(); } }
    },
    async cleanCaptions() {
      if (this.saving || this.cleaning || !this.captions) return;
      const identity = this.identity, generation = this.generation;
      this.cleaning = true; this.error = '';
      try {
        const data = responseData(await api.knowledgeCleanText({ format: 'video', content: this.captions }));
        if (!this.current(identity, generation)) return;
        if (data.changed) {
          this.captions = data.content;
          this.reviewed = true;
          this.$message.success(this.$t('m.KV_Clean_Done'));
        } else {
          this.$message.info(this.$t('m.KV_Clean_No_Change'));
        }
      } catch (error) {
        if (this.current(identity, generation)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, generation)) this.cleaning = false;
      }
    },
    async proofreadCaptions() {
      if (this.saving || this.cleaning || this.proofreading || !this.captions) return;
      const identity = this.identity, generation = this.generation;
      this.proofreading = true; this.error = '';
      try {
        const model = responseData(await api.aiSettings());
        if (!this.current(identity, generation)) return;
        if (model && model.contestBlocked) {
          this.$message.warning(this.$t('m.KV_Proofread_Contest_Blocked'));
          return;
        }
        if (!model || !model.configured || !model.fingerprint) {
          this.$message.info(this.$t('m.KV_Proofread_No_Model'));
          return;
        }
        try {
          await this.$confirm(
            this.$t('m.KV_Proofread_Confirm', { model: model.model }),
            this.$t('m.KV_Proofread_Btn'),
            { confirmButtonText: this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel'), type: 'info' }
          );
        } catch (_) {
          return;
        }
        if (!this.current(identity, generation)) return;
        const submitted = responseData(await api.knowledgeProofreadVideo({
          requestId: requestId(),
          content: this.captions,
          title: this.draftTitle || this.selected && this.selected.title || '',
          modelFingerprint: model.fingerprint,
          allowModelExcerpts: true,
        }));
        if (!this.current(identity, generation)) return;
        const data = submitted && submitted.jobId
          ? await pollKnowledgeAsyncJob(submitted.jobId, {
            isCancelled: () => !this.current(identity, generation),
            onProgress: job => {
              if (this.current(identity, generation) && job && job.stageMessage) {
                this.error = '';
              }
            },
          })
          : submitted;
        if (!data || !this.current(identity, generation)) return;
        this.captions = data.content;
        this.reviewed = true;
        if (data.failedBatches > 0) {
          this.$message.warning(this.$t('m.KV_Proofread_Partial', { changed: data.changedCount, total: data.totalSegments, failed: data.failedBatches }));
        } else {
          this.$message.success(this.$t('m.KV_Proofread_Done', { changed: data.changedCount, total: data.totalSegments }));
        }
      } catch (error) {
        if (this.current(identity, generation)) this.error = errorMessage(error);
      } finally {
        if (this.current(identity, generation)) this.proofreading = false;
      }
    },
    async save() {
      if (this.saving || !this.selected || this.selected.state !== 'READY') return;
      const identity = this.identity, generation = this.generation, task = this.selected;
      try { videoTranscript(this.captions); } catch (error) { this.error = error.message; return; }
      this.saving = true; this.error = '';
      try { const result = responseData(await api.knowledgeVideoCommand(task.id, 'save', { title: this.draftTitle, visibility: task.visibility, requestId: this.saveNonce, expectedRevision: task.expectedRevision, importRevision: task.revision, reviewedVideo: this.reviewed, content: this.reviewed ? this.captions : undefined, asNew: this.asNew })); if (!this.current(identity, generation)) return; await this.loadDetail(task.id); this.$emit('saved', result); this.$message.success(this.$t('m.KV_Save_Success')); }
      catch (error) { if (this.current(identity, generation)) this.error = errorMessage(error); }
      finally { if (this.current(identity, generation)) { this.saving = false; this.refresh(); } }
    },
    async mutate(action, extra, message) {
      if (this.saving || !this.selected) return;
      const identity = this.identity, generation = this.generation, task = this.selected;
      try { await this.$confirm(message, '视频任务', { confirmButtonText: this.$t('m.KA_Confirm_Continue'), cancelButtonText: this.$t('m.KA_Cancel') }); if (!this.current(identity, generation)) return; this.saving = true; this.error = ''; const result = responseData(await api.knowledgeVideoCommand(task.id, action, { expectedRevision: task.revision, ...extra })); if (!this.current(identity, generation)) return; if (action === 'cancel') { this.selected = null; this.captions = ''; this.markAuthoringClean(); } else { this.selected = result; this.markAuthoringClean(); } }
      catch (error) { if (this.current(identity, generation) && error !== 'cancel' && error !== 'close') this.error = errorMessage(error); }
      finally { if (this.current(identity, generation)) { this.saving = false; this.refresh(); } }
    },
    retry(restart) { this.mutate('retry', { restart }, restart ? '重新识别全部语音？原视频保留，将清除当前转写检查点。' : '从已完成的检查点继续转写？'); },
    cancel() { this.mutate('cancel', {}, '取消转写并清理未保存的视频原件？已有资料版本保持不变。'); },
    async close() { const identity = this.identity, generation = this.generation; if (await confirmAuthoringDiscard(this) && this.current(identity, generation)) this.$emit('close'); },
  },
};
</script>
<style scoped>
.video-imports { margin-bottom: 24px; }.video-import-heading, .video-task-heading { display: flex; justify-content: space-between; align-items: baseline; gap: 16px; }
.video-import-heading h3 { margin: 0; font-size: 22px; }.video-import-heading p { margin: 8px 0 20px; }
.video-import-layout { display: grid; grid-template-columns: 290px minmax(0, 1fr); gap: 28px; }.video-import-layout aside { border-right: 1px solid var(--line); padding-right: 24px; min-width: 0; }
.video-upload h4, .video-task-heading h4, .video-review > h4 { font-size: 16px; margin: 0 0 16px; }.video-mode-switch { margin-bottom: 12px; display: block; }.video-url-input { margin-bottom: 10px; }.video-upload .knowledge-toolbar { margin: 12px 0; }.video-upload input { width: 100%; color: var(--muted); }.video-upload .el-button { margin: 12px 0; }
.video-task-heading { margin-top: 28px; }.video-task { display: block; width: 100%; text-align: left; padding: 14px 12px; background: transparent; border: 0; border-bottom: 1px solid var(--line); color: var(--text); cursor: pointer; }
.video-task strong, .video-task span, .video-task small { display: block; overflow-wrap: anywhere; }.video-task span, .video-task small { color: var(--muted); margin-top: 7px; font-size: 12px; }.video-task.selected { background: var(--soft); box-shadow: inset 3px 0 var(--accent); }
.video-task:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }.video-review { min-width: 0; }.video-review-form > label { display: block; font-size: 13px; margin: 22px 0; }.video-review-form > label .el-input { margin-top: 8px; }.video-review-form > .el-checkbox { margin-bottom: 18px; }.video-task-actions { margin-top: 24px; }
.video-review-save { position: sticky; top: 72px; z-index: 2; padding: 14px 0; margin-bottom: 18px; border-bottom: 1px solid var(--line); background: var(--surface); }
@media (max-width: 900px) { .video-import-layout { grid-template-columns: 1fr; }.video-import-layout aside { padding-right: 0; padding-bottom: 20px; border-right: 0; border-bottom: 1px solid var(--line); } }
</style>
