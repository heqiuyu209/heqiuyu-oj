<template>
  <div v-if="format === 'markdown'" class="knowledge-prose" v-html="rendered" @click="onProseClick" />
  <div v-else-if="format === 'pdf'" class="knowledge-pdf-pages">
    <section v-for="(page, index) in pages" :key="index" :data-pdf-page="index + 1" class="knowledge-pdf-page" tabindex="-1" :aria-label="'第 ' + (index + 1) + ' 页'">
      <p class="knowledge-page-number">第 {{ index + 1 }} 页</p>
      <pre v-if="page.trim()" class="knowledge-prose knowledge-plain">{{ page }}</pre>
      <p v-else class="knowledge-muted">此页没有可提取文字。</p>
    </section>
  </div>
  <pre v-else-if="sourceRange" class="knowledge-prose knowledge-plain">{{ content.slice(0, sourceRange.start) }}<mark data-knowledge-citation-target tabindex="-1">{{ content.slice(sourceRange.start, sourceRange.end) }}</mark>{{ content.slice(sourceRange.end) }}</pre>
  <pre v-else class="knowledge-prose knowledge-plain">{{ content }}</pre>
</template>
<script>
import api from '@/common/api';
import { renderKnowledgeDocument } from '@/common/knowledgeMarkdown';
const CODE_LANG_STORAGE_KEY = 'hoj_knowledge_code_lang';

function readPreferredLang() {
  try {
    const val = window.localStorage.getItem(CODE_LANG_STORAGE_KEY);
    return ['c', 'cpp', 'python', 'java'].includes(val) ? val : '';
  } catch (_) {
    return '';
  }
}

function savePreferredLang(lang) {
  try {
    window.localStorage.setItem(CODE_LANG_STORAGE_KEY, lang);
  } catch (_) {
    return;
  }
}

function copyTextFallback(text) {
  const textarea = document.createElement('textarea');
  textarea.value = text;
  textarea.setAttribute('readonly', 'readonly');
  textarea.style.position = 'fixed';
  textarea.style.left = '-9999px';
  document.body.appendChild(textarea);
  textarea.select();
  try {
    document.execCommand('copy');
  } finally {
    document.body.removeChild(textarea);
  }
}

export default {
  name: 'KnowledgeText',
  props: {
    content: { type: String, default: '' },
    format: { type: String, default: 'text' },
    allowLinks: Boolean,
    videoJumpBaseUrl: { type: String, default: null },
    sourceRange: { type: Object, default: null },
    allowSaveTrd: Boolean,
    trdContext: { type: Object, default: null },
  },
  computed: {
    pages() { return this.content.split('\n\f\n'); },
    renderedDoc() {
      if (this.format !== 'markdown') return { html: '', toc: [] };
      return renderKnowledgeDocument(this.content, {
        allowLinks: this.allowLinks,
        trackSourceLines: !!this.sourceRange,
        videoJumpBaseUrl: this.videoJumpBaseUrl,
        allowSaveTrd: this.allowSaveTrd,
      });
    },
    rendered() {
      return this.renderedDoc.html;
    },
  },
  watch: {
    renderedDoc: {
      immediate: true,
      handler(doc) {
        this.$emit('toc', doc.toc || []);
        this.$nextTick(() => this.applyPreferredCodeLang());
      },
    },
  },
  mounted() {
    this.applyPreferredCodeLang();
  },
  methods: {
    applyPreferredCodeLang(preferred) {
      if (this.format !== 'markdown' || !this.$el || !this.$el.querySelectorAll) return;
      const lang = preferred || readPreferredLang();
      if (!lang) return;
      const groups = this.$el.querySelectorAll('.knowledge-code-tabs');
      for (const group of groups) {
        this.activateTabInGroup(group, lang);
      }
    },
    activateTabInGroup(group, lang) {
      const targetTab = group.querySelector('[data-tab-lang="' + lang + '"]');
      if (!targetTab) return;
      for (const tab of group.querySelectorAll('[data-tab-lang]')) {
        const active = tab.getAttribute('data-tab-lang') === lang;
        tab.classList.toggle('is-active', active);
        tab.setAttribute('aria-selected', active ? 'true' : 'false');
      }
      for (const panel of group.querySelectorAll('[data-panel-lang]')) {
        const active = panel.getAttribute('data-panel-lang') === lang;
        panel.classList.toggle('is-active', active);
        if (active) panel.removeAttribute('hidden');
        else panel.setAttribute('hidden', '');
      }
    },
    async onProseClick(event) {
      const tabBtn = event.target.closest && event.target.closest('[data-tab-lang]');
      if (tabBtn) {
        const lang = tabBtn.getAttribute('data-tab-lang');
        if (['c', 'cpp', 'python', 'java'].includes(lang)) {
          savePreferredLang(lang);
          this.applyPreferredCodeLang(lang);
        }
        return;
      }
      const saveTrdBtn = event.target.closest && event.target.closest('[data-save-trd]');
      if (saveTrdBtn) {
        const wrapper = saveTrdBtn.closest('.knowledge-code-tabs, .knowledge-code-block');
        if (!wrapper) return;
        const activeCode = wrapper.querySelector('.knowledge-code-panel.is-active code, pre code');
        if (!activeCode) return;
        const text = activeCode.textContent || '';
        const className = activeCode.className || '';
        const langMatch = className.match(/language-([a-z0-9]+)/i);
        const language = langMatch ? langMatch[1].toLowerCase() : 'cpp';
        const ctx = this.trdContext || {};
        saveTrdBtn.disabled = true;
        try {
          await api.createTrdSnippet({
            title: (ctx.title ? ctx.title + ' 代码模板' : '讲义代码模板').slice(0, 160),
            domainCode: ctx.domainCode || 'basics',
            language,
            visibility: 'PRIVATE',
            code: text,
            sourceDocId: ctx.documentId ? String(ctx.documentId) : '',
            notesMd: ctx.title ? '收藏自站内讲义：《' + ctx.title + '》' : '',
          });
          saveTrdBtn.textContent = '已收藏';
          saveTrdBtn.classList.add('is-copied');
          if (this.$message) this.$message.success('已收藏到个人 TRD 模板库');
        } catch (err) {
          saveTrdBtn.disabled = false;
          if (this.$message) this.$message.error((err && err.message) || '收藏失败，请登录后重试');
        }
        return;
      }
      const copyBtn = event.target.closest && event.target.closest('[data-copy-code]');
      if (copyBtn) {
        const wrapper = copyBtn.closest('.knowledge-code-tabs, .knowledge-code-block');
        if (!wrapper) return;
        const activeCode = wrapper.querySelector('.knowledge-code-panel.is-active code, pre code');
        if (!activeCode) return;
        const text = activeCode.textContent || '';
        try {
          if (navigator.clipboard && navigator.clipboard.writeText) {
            await navigator.clipboard.writeText(text);
          } else {
            copyTextFallback(text);
          }
          const prev = copyBtn.textContent;
          copyBtn.textContent = '已复制';
          copyBtn.classList.add('is-copied');
          setTimeout(() => {
            if (!this._isDestroyed) {
              copyBtn.textContent = prev || '复制代码';
              copyBtn.classList.remove('is-copied');
            }
          }, 1500);
        } catch (_) {
          copyTextFallback(text);
        }
      }
    },
  },
};
</script>
<style scoped>
.knowledge-prose { color: var(--text); font: inherit; line-height: 1.95; overflow-wrap: anywhere; }
.knowledge-plain { white-space: pre-wrap; margin: 0; }
.knowledge-plain mark { color: inherit; background: var(--soft); }
.knowledge-prose /deep/ [data-knowledge-citation-target] { scroll-margin-top: 120px; background: var(--soft); box-shadow: -4px 0 0 var(--accent); }
.knowledge-prose /deep/ [data-knowledge-citation-target]:focus { outline: 2px solid var(--accent); outline-offset: 4px; }
.knowledge-pdf-page { padding: 22px 0 30px; border-bottom: 1px solid var(--line); scroll-margin-top: 120px; }
.knowledge-pdf-page:last-child { border-bottom: 0; }
.knowledge-pdf-page:focus { outline: 2px solid var(--accent); outline-offset: 8px; }
.knowledge-page-number { color: var(--accent); font-size: 13px; margin: 0 0 18px; }
.knowledge-prose /deep/ h1, .knowledge-prose /deep/ h2, .knowledge-prose /deep/ h3 { color: var(--text); line-height: 1.5; margin: 1.4em 0 .7em; scroll-margin-top: 100px; }
.knowledge-prose /deep/ h1 { font-size: 25px; }
.knowledge-prose /deep/ h2 { font-size: 21px; }
.knowledge-prose /deep/ h3 { font-size: 18px; }
.knowledge-prose /deep/ pre { padding: 16px; background: var(--soft); border: 1px solid var(--line); border-radius: 8px; overflow: auto; line-height: 1.7; }
.knowledge-prose /deep/ code { font-family: Consolas, monospace; font-size: .93em; }
.knowledge-prose /deep/ .knowledge-code-tabs, .knowledge-prose /deep/ .knowledge-code-block { margin: 16px 0; border: 1px solid var(--line); border-radius: 10px; overflow: hidden; background: var(--soft); }
.knowledge-prose /deep/ .knowledge-code-tabs-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 6px 10px; border-bottom: 1px solid var(--line); background: var(--surface, var(--soft)); }
.knowledge-prose /deep/ .knowledge-code-tablist { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.knowledge-prose /deep/ .knowledge-code-tab { border: 0; background: transparent; color: var(--muted); font: inherit; font-size: 13px; font-weight: 500; padding: 5px 12px; border-radius: 6px; cursor: pointer; transition: color .15s, background-color .15s; }
.knowledge-prose /deep/ .knowledge-code-tab:hover { color: var(--text); background: var(--soft); }
.knowledge-prose /deep/ .knowledge-code-tab.is-active { color: var(--accent); background: var(--soft); box-shadow: inset 0 -2px 0 var(--accent); font-weight: 600; }
.knowledge-prose /deep/ .knowledge-code-lang { font-size: 12px; font-weight: 600; color: var(--muted); padding: 2px 6px; letter-spacing: .04em; }
.knowledge-prose /deep/ .knowledge-code-actions { display: inline-flex; align-items: center; gap: 6px; }
.knowledge-prose /deep/ .knowledge-code-copy { border: 1px solid var(--line); background: transparent; color: var(--muted); font: inherit; font-size: 12px; padding: 3px 10px; border-radius: 6px; cursor: pointer; white-space: nowrap; }
.knowledge-prose /deep/ .knowledge-code-copy:hover, .knowledge-prose /deep/ .knowledge-code-copy.is-copied { color: var(--accent); border-color: var(--accent); }
.knowledge-prose /deep/ .knowledge-code-panel { margin: 0; border: 0; border-radius: 0; padding: 14px 16px; background: var(--soft); overflow: auto; line-height: 1.65; }
.knowledge-prose /deep/ .language-text { white-space: pre-wrap; overflow-wrap: anywhere; }
.knowledge-prose /deep/ blockquote { margin: 16px 0; padding: 5px 18px; border-left: 3px solid var(--accent); color: var(--muted); }
.knowledge-prose /deep/ table { border-collapse: collapse; display: block; max-width: 100%; overflow: auto; }
.knowledge-prose /deep/ th, .knowledge-prose /deep/ td { border: 1px solid var(--line); padding: 8px 14px; }
.knowledge-prose /deep/ .knowledge-math-inline { display: inline-block; max-width: 100%; overflow-x: auto; overflow-y: hidden; vertical-align: middle; padding: 2px 3px; }
.knowledge-prose /deep/ .knowledge-math-display { display: block; max-width: 100%; overflow-x: auto; padding: 10px 2px; margin: .7em 0; }
.knowledge-prose /deep/ .knowledge-math-display .katex-display { margin: 0; }
.knowledge-prose /deep/ .knowledge-math-display:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
.knowledge-prose /deep/ .knowledge-math-fallback { white-space: pre-wrap; overflow-wrap: anywhere; color: var(--muted); }
.knowledge-prose /deep/ .knowledge-video-ts { display: inline-block; padding: 0 6px; margin: 0 2px; border-radius: 5px; background: var(--soft); color: var(--accent); font-family: Consolas, monospace; font-size: .9em; text-decoration: none; }
.knowledge-prose /deep/ .knowledge-video-ts:hover { text-decoration: underline; }
.knowledge-prose /deep/ .knowledge-video-ext-link { color: var(--accent); font-weight: 500; }
</style>
