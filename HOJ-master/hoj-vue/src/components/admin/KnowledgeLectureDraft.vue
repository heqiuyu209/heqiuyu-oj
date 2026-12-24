<template>
  <el-dialog title="生成讲义草稿" width="min(720px, calc(100vw - 28px))" top="6vh"
    :visible="true" :show-close="!generating" :close-on-click-modal="false"
    :close-on-press-escape="!generating" @close="$emit('close')">
    <div class="lecture-draft">
      <p class="lecture-source-title">{{ sourceTitle }} · v{{ version }}</p>
      <el-form label-position="top" @submit.native.prevent="generate">
        <el-form-item label="讲义标题">
          <el-input v-model.trim="title" maxlength="200" :disabled="generating" aria-label="讲义标题"
            placeholder="例如：异或运算与 Nim 游戏" @input="resetRequest" />
        </el-form-item>
        <el-form-item v-if="sourceFormat === 'video'" label="整理模式">
          <el-radio-group v-model="wholeVideo" size="small" :disabled="generating" @change="onModeChange">
            <el-radio-button :label="true">整片整理（OI-Wiki 讲义 + 多语言代码 + 时间轴）</el-radio-button>
            <el-radio-button :label="false">按片段选取</el-radio-button>
          </el-radio-group>
          <p v-if="wholeVideo" class="knowledge-muted lecture-video-hint">两阶段生成：先提炼教学脉络、原理推导、复杂度对比、易错点与时间轴，再按竞赛规范补齐可运行多语言模板。<span v-if="videoSourceUrl">将自动附带原视频跳转：{{ videoSourceUrl }}</span></p>
        </el-form-item>
        <el-form-item label="标准代码模板（OI-Wiki 切换标签）">
          <el-checkbox-group v-model="codeLanguages" :disabled="generating" @change="resetRequest">
            <el-checkbox label="cpp">C++</el-checkbox>
            <el-checkbox label="python">Python</el-checkbox>
            <el-checkbox label="java">Java</el-checkbox>
          </el-checkbox-group>
          <small class="knowledge-muted">勾选后会在第 2 阶段单独补齐所选语言代码并自动校验防截断。</small>
        </el-form-item>
        <template v-if="!(sourceFormat === 'video' && wholeVideo)">
        <el-form-item v-if="topics.length" label="章节与知识点" class="lecture-topics">
          <el-select :value="topic" filterable clearable :disabled="generating || loadingExcerpt"
            aria-label="选择章节与知识点" placeholder="搜索目录标题" @change="changeTopic">
            <el-option v-for="(entry, i) in topics" :key="i" :value="i + 1"
              :label="entry.title + ' · 第 ' + entry.page + ' 页'">
              <span :style="{ paddingLeft: (entry.level-1)*10 + 'px' }">{{ entry.title }}</span><small class="lecture-topic-page">{{ entry.page }} 页</small>
            </el-option>
          </el-select>
        </el-form-item>
        <p v-else-if="source" class="knowledge-muted">可用物理页预览。本版缺少目录时，可用存档原件重新提取文字层。</p>
        <div class="lecture-excerpt-toolbar">
          <label for="lecture-section-number">资料片段</label>
          <el-input-number id="lecture-section-number" :value="section" size="small" :min="1" :max="total"
            :disabled="generating || loadingExcerpt || !excerpt" @change="loadExcerpt" />
          <span v-if="excerpt">{{ section }} / {{ total }} · {{ excerpt.label }}</span>
          <el-button size="small" :disabled="generating || loadingExcerpt || !excerpt || selected.length === 3 || included"
            @click="selectExcerpt">{{ included ? '已选' : '选中此段' }}</el-button>
          <el-button v-if="excerptError" type="text" size="small" @click="loadExcerpt(section)">重试读取</el-button>
        </div>
        <p v-if="loadingExcerpt" class="knowledge-muted" role="status"><i class="el-icon-loading" /> 正在读取片段</p>
        <p v-if="excerptError" class="knowledge-error" role="alert">{{ excerptError }}</p>
        <p v-if="excerpt && excerpt.needsOriginal" class="knowledge-muted">本页有图形内容。公式和上下标请对照同页 PDF 原件。</p>
        <pre v-if="excerpt" class="lecture-excerpt">{{ excerpt.excerpt }}</pre>
        <KnowledgePdfPreview v-if="source" :resource="{ id, version, maintenance: true }" :identity="identity"
          :allowed="true" :page="originalPage" :pages="source.pages" @page-change="originalPage=$event" />
        <div v-if="selected.length" class="lecture-picked" aria-label="已选资料片段">
          <details v-for="part in selected" :key="part.section">
            <summary>片段 {{ part.section }} · {{ part.label }}</summary>
            <pre class="lecture-excerpt">{{ part.excerpt }}</pre>
            <el-button type="text" size="small" :disabled="generating" @click="removeExcerpt(part.section)">移除此段</el-button>
          </details>
        </div>
        <small class="knowledge-muted">最多选 3 段。模型会依据所选片段生成一份待校订的讲义。</small>
        </template>
        <div class="lecture-consent">
          <p v-if="loadingModel" class="knowledge-muted" role="status">正在核对本人模型配置</p>
          <p v-else-if="model && model.contestBlocked" class="knowledge-muted">参赛期间暂停使用模型，比赛结束后可生成草稿。</p>
          <p v-else-if="model && model.configured" class="knowledge-muted">{{ model.model }} · {{ model.baseUrl }}</p>
          <p v-else-if="model" class="knowledge-muted">请先在前台「AI 助教 → 模型设置」保存本人的模型配置。</p>
          <p v-if="modelError" class="knowledge-error" role="alert">{{ modelError }}</p>
          <el-button v-if="modelError || model && !model.configured" type="text" size="small" :disabled="loadingModel || generating"
            @click="loadModel">重新读取模型设置</el-button>
          <el-checkbox v-model="consent" :disabled="generating || !modelReady || !hasSelection">
            同意把讲义标题和{{ isWholeVideo ? '整份视频字幕' : '所选片段' }}发送至本人配置的模型
          </el-checkbox>
        </div>
        <p v-if="error" class="knowledge-error" role="alert">{{ error }}</p>
        <div class="lecture-draft-actions">
          <small v-if="generating" class="knowledge-muted" role="status">{{ stageMessage || '正在生成讲义' }}</small>
          <el-button :disabled="generating" @click="$emit('close')">取消</el-button>
          <el-button native-type="submit" type="primary" :loading="generating" :disabled="!canGenerate">生成并保存草稿</el-button>
        </div>
      </el-form>
    </div>
  </el-dialog>
</template>
<script>
import api from '@/common/api';
import { pollKnowledgeAsyncJob } from '@/common/knowledgeApi';
import { requestId, responseData, errorMessage } from '@/common/objective';
import { aiRequestError } from '@/common/aiDiagnostics';
import KnowledgePdfPreview from '@/components/oj/learning/KnowledgePdfPreview';

export default {
  name: 'KnowledgeLectureDraft',
  components: { KnowledgePdfPreview },
  props: {
    id: { type: String, required: true },
    version: { type: Number, required: true },
    sourceTitle: { type: String, required: true },
    sourceFormat: { type: String, default: '' },
    videoSourceUrl: { type: String, default: null },
    source: { type: Object, default: null },
    identity: { type: String, default: '' },
  },
  data: () => ({
    title: '', wholeVideo: false, codeLanguages: [], topic: null, section: 1, total: 1, originalPage: 1, excerpt: null, selected: [],
    consent: false, model: null, nonce: null, stageMessage: '',
    loadingExcerpt: false, loadingModel: false, generating: false,
    excerptError: '', modelError: '', error: '',
  }),
  computed: {
    topics() { return this.source && this.source.layout && this.source.layout.outline || []; },
    isWholeVideo() { return this.sourceFormat === 'video' && this.wholeVideo; },
    hasSelection() { return this.isWholeVideo || this.selected.length > 0; },
    included() { return this.excerpt && this.selected.some(part => part.section === this.excerpt.section); },
    modelReady() { return this.model && this.model.configured && !this.model.contestBlocked && !!this.model.fingerprint; },
    canGenerate() { return !!this.title && this.hasSelection && this.modelReady && this.consent && !this.generating; },
  },
  mounted() {
    this.wholeVideo = this.sourceFormat === 'video';
    this.codeLanguages = this.wholeVideo ? ['cpp', 'python', 'java'] : [];
    if (this.wholeVideo && !this.title) {
      this.title = Array.from((this.sourceTitle || '').trim()).slice(0, 190).join('') + ' 教学讲义';
    }
    this.topic = this.topics.length ? 1 : null;
    if (!this.isWholeVideo) {
      this.loadExcerpt(1);
    }
    this.loadModel();
  },
  methods: {
    resetRequest() { this.consent = false; this.nonce = null; this.error = ''; },
    onModeChange() {
      this.resetRequest();
      if (!this.isWholeVideo && !this.excerpt && !this.loadingExcerpt) {
        this.loadExcerpt(1);
      }
    },
    changeTopic(topic) {
      this.topic = Number.isInteger(topic) ? topic : null;
      this.loadExcerpt(1);
    },
    async loadExcerpt(section) {
      if (!Number.isInteger(section) || this.loadingExcerpt || this.generating) return;
      this.loadingExcerpt = true; this.excerptError = ''; this.section = section; this.excerpt = null;
      try {
        const part = responseData(await api.knowledgeLectureExcerpt(this.id, this.version, section, this.topic));
        if (this._isDestroyed) return;
        this.excerpt = part; this.total = part.total;
        if (part.page > 0) this.originalPage = part.page;
      } catch (error) {
        if (!this._isDestroyed) this.excerptError = errorMessage(error);
      } finally {
        this.loadingExcerpt = false;
      }
    },
    selectExcerpt() {
      if (!this.excerpt || this.included || this.selected.length >= 3 || this.generating) return;
      this.selected = [...this.selected, this.excerpt].sort((a, b) => a.section - b.section);
      this.resetRequest();
    },
    removeExcerpt(section) {
      this.selected = this.selected.filter(part => part.section !== section);
      this.resetRequest();
    },
    async loadModel() {
      this.resetRequest();
      this.loadingModel = true; this.modelError = ''; this.model = null;
      try {
        const model = responseData(await api.aiSettings());
        if (!this._isDestroyed) this.model = model;
      } catch (error) {
        if (!this._isDestroyed) this.modelError = aiRequestError(error, '读取模型设置');
      } finally {
        this.loadingModel = false;
      }
    },
    async generate() {
      if (!this.canGenerate) return;
      this.generating = true; this.error = ''; this.stageMessage = '正在提交生成任务...';
      if (!this.nonce) this.nonce = requestId();
      try {
        const submitted = responseData(await api.knowledgeLectureDraft(this.id, this.version, {
          requestId: this.nonce,
          title: this.title,
          wholeVideo: this.isWholeVideo,
          codeLanguages: this.codeLanguages,
          sections: this.isWholeVideo ? [] : this.selected.map(part => part.section),
          allowModelExcerpts: true,
          modelFingerprint: this.model.fingerprint,
        }));
        if (this._isDestroyed) return;
        const draft = submitted && submitted.jobId
          ? await pollKnowledgeAsyncJob(submitted.jobId, {
            isCancelled: () => this._isDestroyed,
            onProgress: job => {
              if (!this._isDestroyed && job) {
                const suffix = job.progressTotal > 0 ? ' (' + job.progressDone + '/' + job.progressTotal + ')' : '';
                this.stageMessage = (job.stageMessage || '正在生成讲义') + suffix;
              }
            },
          })
          : submitted;
        if (draft && !this._isDestroyed) this.$emit('saved', draft);
      } catch (error) {
        if (this._isDestroyed) return;
        const body = error.data || error.response && error.response.data;
        if (body && body.status === 409) {
          await this.loadModel();
        }
        this.error = aiRequestError(error, '生成讲义');
      } finally {
        this.generating = false;
        this.stageMessage = '';
      }
    },
  },
};
</script>
<style scoped>
.lecture-draft { display: grid; gap: 10px; color: var(--text); }
.lecture-topics .el-select { width: 100%; }
.lecture-topic-page { margin-left: 8px; color: var(--muted); }
.lecture-source-title { margin: 0; color: var(--muted); overflow-wrap: anywhere; }
.lecture-excerpt-toolbar, .lecture-draft-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; }
.lecture-excerpt-toolbar span { color: var(--muted); }
.lecture-excerpt { box-sizing: border-box; max-height: 186px; margin: 10px 0; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; font-family: inherit; line-height: 1.7; padding: 12px; border-radius: 8px; background: var(--soft); }
.lecture-picked details { margin: 6px 0; }
.lecture-picked summary { cursor: pointer; color: var(--accent); }
.lecture-consent { margin: 16px 0; border-top: 1px solid var(--line); padding-top: 10px; overflow-wrap: anywhere; }
.lecture-consent .el-checkbox { white-space: normal; }
.lecture-video-hint { margin: 8px 0 0; line-height: 1.65; overflow-wrap: anywhere; }
.lecture-draft-actions { justify-content: flex-end; }
.lecture-draft-actions .el-button { margin: 0; }
</style>
