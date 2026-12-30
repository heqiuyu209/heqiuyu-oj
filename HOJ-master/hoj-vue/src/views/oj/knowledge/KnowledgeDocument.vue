<template>
  <section :class="['knowledge-page knowledge-reader', { 'pdf-reader': hasPdf, 'knowledge-reader-with-toc': showToc }]" @transitionend.self="onReaderEntered">
    <header class="knowledge-heading"><div><router-link :to="backRoute" class="knowledge-back"><i class="el-icon-arrow-left" /> {{ backLabel }}</router-link><h1>{{ document ? document.title : '资料原文' }}</h1><p v-if="document" class="knowledge-muted">{{ document.reviewedLecture ? '原资料上传者' : '上传者' }} · {{ (document.reviewedLecture ? document.sourceUploaderName : document.uploaderName) || '历史管理员（账号已移除）' }} · 版本 {{ document.version }}</p><p v-if="document && document.reviewedLecture" class="knowledge-muted">AI 辅助编写，管理员已审核</p></div></header>
    <el-alert v-if="contestBlocked" title="你正在参赛，比赛结束后恢复知识库阅读。" type="info" :closable="false" show-icon />
    <el-alert v-else-if="accessError" :title="accessError" type="error" :closable="false"><el-button type="text" @click="loadKnowledgeAccess">重新核对</el-button></el-alert>
    <div v-else-if="!accessReady || loading" class="knowledge-empty" role="status"><i class="el-icon-loading" />正在读取当前原文</div>
    <div v-if="error && knowledgeAllowed" class="knowledge-surface knowledge-empty" role="alert"><i class="el-icon-document-delete" /><h3>这份资料暂不可用</h3><p>{{ error }}</p><el-button @click="loadDocument">重试</el-button><router-link :to="backRoute"><el-button type="primary">{{ backLabel }}</el-button></router-link></div>
    <div v-if="document && knowledgeAllowed" :class="['knowledge-reader-body', { 'has-toc': showToc }]">
      <article class="knowledge-surface">
        <div v-if="hasPdf" class="knowledge-pdf-source"><div><strong><i class="el-icon-document" /> {{ document.source.name }}</strong><p class="knowledge-muted">共 {{ document.source.pages }} 页</p></div><el-button icon="el-icon-download" :loading="downloading" :disabled="downloading" @click="downloadOriginal">下载 PDF 原件</el-button></div>
        <p v-if="downloadError" class="knowledge-error" role="alert">{{ downloadError }}</p>
        <KnowledgeVideo v-if="document.format === 'video'" :key="knowledgeIdentity+':'+document.id+':'+document.version" :resource="{id:document.id,version:document.version}" :content="document.content" :source="document.source || {}" :allowed="knowledgeAllowed" :start-seconds="videoStart" />
        <template v-else-if="hasPdf">
          <KnowledgePdfPreview :key="knowledgeIdentity+':'+document.id+':'+document.version" :resource="{ id: document.id, version: document.version }"
            :identity="knowledgeIdentity" :allowed="knowledgeAllowed" :pages="document.source.pages" :page="pdfPage" open-by-default @page-change="selectPdfPage" />
          <details class="pdf-text" @toggle="togglePdfText">
            <summary>查看提取文字</summary>
            <p class="knowledge-muted">{{ pdfExtractionLabel }}</p>
            <KnowledgeText v-if="pdfTextOpen" ref="body" :content="document.content" format="pdf" />
          </details>
        </template>
        <template v-else>
          <div v-if="safeSourceVideoUrl" class="knowledge-pdf-source knowledge-video-origin-card"><div><strong><i class="el-icon-video-play" /> 配套原视频</strong><p class="knowledge-muted">{{ safeSourceVideoUrl }}</p></div><a :href="safeSourceVideoUrl" target="_blank" rel="noopener noreferrer" class="el-button el-button--primary el-button--small">打开原视频</a></div>
          <KnowledgeText ref="body" :content="document.content" :format="document.format" :source-range="citationRange" :allow-links="!document.reviewedLecture" :video-jump-base-url="safeSourceVideoUrl" :allow-save-trd="knowledgeAllowed" :trd-context="{ title: document.title, documentId: document.id }" @toc="onTocUpdate" />
        </template>
      </article>
      <aside v-if="showToc" class="knowledge-surface knowledge-toc" aria-label="讲义目录">
        <h4>目录</h4>
        <nav>
          <button v-for="item in toc" :key="item.id" type="button"
            :class="['knowledge-toc-item', 'toc-level-' + item.level, { 'is-active': activeTocId === item.id }]"
            @click="scrollToHeading(item.id)">{{ item.text }}</button>
        </nav>
      </aside>
    </div>
  </section>
</template>
<script>
import api from '@/common/api';
import knowledgeAccess from '@/common/knowledgeAccess';
import { responseData, errorMessage } from '@/common/objective';
import KnowledgeText from '@/components/oj/learning/KnowledgeText';
import KnowledgeVideo from '@/components/oj/learning/KnowledgeVideo';
import KnowledgePdfPreview from '@/components/oj/learning/KnowledgePdfPreview';
import { knowledgePdfBlob, saveKnowledgePdf } from '@/common/knowledgeDownload';
import { safeVideoBaseUrl } from '@/common/knowledgeMarkdown';
import '@/styles/knowledge.css';

function citationOffset(value) {
  if (typeof value === 'string' && /^(0|[1-9]\d{0,5})$/.test(value)) return Number(value);
  return Number.isInteger(value) ? value : null;
}

export default {
  name: 'KnowledgeDocument', mixins: [knowledgeAccess], components: { KnowledgeText, KnowledgeVideo, KnowledgePdfPreview },
  computed: {
    hasPdf() { return !!(this.document && this.document.format === 'pdf' && this.document.source); },
    showToc() { return !!(this.document && this.document.format === 'markdown' && this.toc.length >= 2); },
    safeSourceVideoUrl() { return safeVideoBaseUrl(this.document && this.document.sourceVideoUrl); },
    pdfExtractionLabel() {
      const labels = { OCR: '本地 OCR 识别文字，请以原件核对公式和代码。', OCR_REVIEWED: '本地 OCR · 管理员校订文字', NATIVE_REVIEWED: '原有文字 · 管理员校订' };
      return labels[this.document.source.extractionMode] || '按 PDF 原页码提取的文字';
    },
    originLesson() {
      const lesson = this.$route.query.lesson;
      return typeof lesson === 'string' && /^[a-z][a-z0-9-]{0,48}$/.test(lesson) ? lesson : null;
    },
    backRoute() {
      const query = this.originLesson ? { lesson: this.originLesson } : { view: this.$route.query.view === 'search' ? 'search' : 'library' };
      return { name: 'Knowledge', query };
    },
    backLabel() {
      if (this.originLesson) return '返回学习小节';
      return this.$route.query.view === 'search' ? '返回知识检索' : '返回资料库';
    },
    videoStart() { const raw = this.$route.query.t; const value = typeof raw === 'number' ? raw : typeof raw === 'string' && /^[0-9]{1,4}(\.[0-9]{1,3})?$/.test(raw) ? Number(raw) : 0; return Number.isFinite(value) && value >= 0 && value <= 7200 ? value : 0; },
    citationRange() {
      const source = this.document, query = this.$route.query;
      if (!source || !['markdown', 'text'].includes(source.format) || Number(query.version) !== source.version) return null;
      const start = citationOffset(query.from), end = citationOffset(query.to);
      if (start === null || end === null || start < 0 || end <= start || end > source.content.length) return null;
      if (/[\uDC00-\uDFFF]/.test(source.content.charAt(start)) || /[\uDC00-\uDFFF]/.test(source.content.charAt(end))) return null;
      return { start, end };
    },
  },
  data: () => ({ pdfPage: 1, pdfTextOpen: false, document: null, toc: [], activeTocId: '', error: '', loading: false, documentRequest: 0, downloading: false, downloadError: '', openedAt: 0 }),
  watch: { '$route.fullPath'() { this.flushReadDuration(); this.clearKnowledgeData(); if (this.knowledgeAllowed) this.loadDocument(); } },
  mounted() { window.addEventListener('scroll', this.syncActiveToc, { passive: true }); },
  beforeDestroy() { this.flushReadDuration(); window.removeEventListener('scroll', this.syncActiveToc); },
  methods: {
    flushReadDuration() {
      if (!this.document || !this.openedAt) return;
      const durationSec = Math.floor((Date.now() - this.openedAt) / 1000);
      const doc = this.document;
      this.openedAt = 0;
      if (durationSec < 3 || !doc.id) return;
      api.recordLearningActivity({
        eventType: 'DOC_READ_TIME',
        targetId: doc.id,
        targetTitle: doc.title || doc.id,
        format: doc.format || '',
        durationSec: Math.min(durationSec, 3600),
      }).catch(() => {});
    },
    clearKnowledgeData() { this.openedAt = 0; this.pdfPage = 1; this.pdfTextOpen = false; this.documentRequest++; this.document = null; this.toc = []; this.activeTocId = ''; this.error = ''; this.loading = false; this.downloading = false; this.downloadError = ''; },
    onTocUpdate(items) {
      this.toc = Array.isArray(items) ? items : [];
      this.activeTocId = this.toc.length ? this.toc[0].id : '';
      this.$nextTick(() => this.syncActiveToc());
    },
    scrollToHeading(id) {
      if (!this.$refs.body || !this.$refs.body.$el) return;
      const target = this.$refs.body.$el.querySelector('#' + id);
      if (target) {
        this.activeTocId = id;
        target.scrollIntoView({ behavior: 'smooth', block: 'start' });
      }
    },
    syncActiveToc() {
      if (!this.showToc || !this.$refs.body || !this.$refs.body.$el) return;
      let current = this.toc[0].id;
      for (const item of this.toc) {
        const el = this.$refs.body.$el.querySelector('#' + item.id);
        if (el && el.getBoundingClientRect().top <= 140) current = item.id;
      }
      this.activeTocId = current;
    },
    onKnowledgeReady() { this.loadDocument(); },
    onReaderEntered() {
      const epoch = this.knowledgeEpoch, request = this.documentRequest;
      this.$nextTick(() => this.locateCitation(epoch, request));
    },
    async loadDocument() {
      if (!this.knowledgeAllowed) return;
      const id = this.$route.params.documentID, raw = this.$route.query.version;
      if (!/^[a-f0-9]{32}$/.test(id) || raw != null && (!/^[1-9][0-9]{0,9}$/.test(raw) || Number(raw) > 2147483647)) { this.error = '资料标识或版本无效，请返回知识库重新检索。'; return; }
      const epoch = this.knowledgeEpoch, request = ++this.documentRequest; this.loading = true; this.document = null; this.error = '';
      try {
        const data = responseData(await api.knowledgeDocument(id, raw == null ? undefined : Number(raw)));
        if (!this.knowledgeCurrent(epoch) || request !== this.documentRequest) return;
        const page = citationOffset(this.$route.query.page);
        this.pdfPage = data.format === 'pdf' && data.source && page >= 1 && page <= data.source.pages ? page : 1;
        this.document = data;
        this.openedAt = Date.now();
        this.$nextTick(() => this.locateCitation(epoch, request));
      }
      catch (error) { if (this.knowledgeCurrent(epoch) && request === this.documentRequest) this.error = errorMessage(error); }
      finally { if (epoch === this.knowledgeEpoch && request === this.documentRequest) this.loading = false; }
    },
    locateCitation(epoch, request) {
      if (!this.knowledgeCurrent(epoch) || request !== this.documentRequest || !this.document || this.hasPdf || !this.$refs.body) return;
      const root = this.$refs.body.$el;
      const target = this.citationRange && (this.document.format === 'text'
        ? root.querySelector('[data-knowledge-citation-target]')
        : this.markdownCitationBlock(root, this.citationRange));
      if (target) {
        target.setAttribute('data-knowledge-citation-target', '');
        if (!target.hasAttribute('tabindex')) target.setAttribute('tabindex', '-1');
        target.focus({ preventScroll: true });
        target.scrollIntoView({ block: 'start' });
        return;
      }
      const wanted = this.$route.query.heading;
      if (typeof wanted !== 'string' || wanted.length > 2000) return;
      let path = [];
      for (const heading of root.querySelectorAll('h1,h2,h3,h4,h5,h6')) {
        const level = Number(heading.tagName.slice(1)); path = path.filter(item => item.level < level); path.push({ level, text: heading.getAttribute('data-knowledge-heading') || heading.textContent });
        if (path.map(item => item.text).join(' / ') === wanted) { heading.style.scrollMarginTop = '120px'; heading.scrollIntoView({ block: 'start' }); break; }
      }
    },
    markdownCitationBlock(root, range) {
      const text = this.document.content;
      const first = text.slice(range.start, range.end).search(/\S/);
      if (first < 0) return null;
      const line = text.slice(0, range.start + first).split(/\r\n?|\n/).length - 1;
      let target = null, smallest = Infinity;
      for (const element of root.querySelectorAll('[data-knowledge-lines]')) {
        const [start, end] = element.dataset.knowledgeLines.split(':').map(Number);
        if (start <= line && line < end && end - start <= smallest) {
          target = element.closest('pre') || element;
          smallest = end - start;
        }
      }
      return target;
    },
    selectPdfPage(page) {
      if (!this.document || !this.document.source || !Number.isInteger(page) || page < 1 || page > this.document.source.pages) return;
      this.pdfPage = page;
    },
    togglePdfText(event) {
      this.pdfTextOpen = event.target.open;
      if (!this.pdfTextOpen || this.pdfPage === 1 && this.$route.query.page == null) return;
      this.$nextTick(() => {
        const target = this.$refs.body && this.$refs.body.$el.querySelector('[data-pdf-page="' + this.pdfPage + '"]');
        if (target) { target.focus({ preventScroll: true }); target.scrollIntoView({ block: 'nearest' }); }
      });
    },
    async downloadOriginal() {
      if (!this.knowledgeAllowed || !this.document || this.downloading) return;
      const epoch = this.knowledgeEpoch, request = this.documentRequest, source = this.document;
      this.downloading = true; this.downloadError = '';
      try {
        const blob = await knowledgePdfBlob(await api.knowledgeOriginal(source.id, source.version));
        if (this.knowledgeCurrent(epoch) && request === this.documentRequest && this.document === source) saveKnowledgePdf(blob, source.source.name);
      } catch (error) { if (this.knowledgeCurrent(epoch) && request === this.documentRequest) this.downloadError = errorMessage(error); }
      finally { if (this.knowledgeCurrent(epoch) && request === this.documentRequest) this.downloading = false; }
    },
  },
};
</script>
<style scoped>
.knowledge-reader { max-width: 980px; }
.knowledge-reader.knowledge-reader-with-toc { max-width: 1260px; }
.knowledge-reader.pdf-reader { max-width: 1160px; }
.knowledge-reader-body.has-toc { display: grid; grid-template-columns: minmax(0, 1fr) 240px; gap: 24px; align-items: start; }
.knowledge-toc { position: sticky; top: 96px; padding: 18px 16px; max-height: calc(100vh - 120px); overflow: auto; }
.knowledge-toc h4 { margin: 0 0 12px; font-size: 13px; color: var(--muted); font-weight: 600; }
.knowledge-toc nav { display: flex; flex-direction: column; gap: 4px; }
.knowledge-toc-item { border: 0; background: transparent; text-align: left; color: var(--muted); font: inherit; font-size: 13px; line-height: 1.5; padding: 5px 10px; border-left: 2px solid transparent; border-radius: 0 6px 6px 0; cursor: pointer; overflow-wrap: anywhere; }
.knowledge-toc-item.toc-level-2 { padding-left: 18px; }
.knowledge-toc-item.toc-level-3 { padding-left: 28px; font-size: 12px; }
.knowledge-toc-item:hover { color: var(--text); background: var(--soft); }
.knowledge-toc-item.is-active { color: var(--accent); border-left-color: var(--accent); background: var(--soft); font-weight: 500; }
.pdf-text summary { color: var(--accent); cursor: pointer; padding: 8px 0; }
.knowledge-back { display: inline-block; font-size: 14px; margin-bottom: 20px; }
.knowledge-reader article { padding: 32px 42px; }
.knowledge-pdf-source { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 16px; padding-bottom: 18px; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.knowledge-reader .knowledge-empty .el-button { margin: 12px 5px 0; }
@media (max-width: 1080px) { .knowledge-reader-body.has-toc { grid-template-columns: minmax(0, 1fr); } .knowledge-toc { position: static; max-height: none; order: -1; } }
@media (max-width: 760px) { .knowledge-reader article { padding: 20px; } }
</style>
