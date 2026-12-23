<template>
  <section class="review-timeline" aria-label="复盘时间线">
    <el-card v-if="!contestBlocked && visibleSuggestions.length" shadow="never" class="proactive-card">
      <div class="proactive-head">
        <strong><i class="el-icon-bell" aria-hidden="true" /> 待复盘提醒</strong>
        <small>基于近 7 天已结束的 VP 与卡住题目自动整理，不会消耗 AI 配额。</small>
      </div>
      <div class="proactive-list">
        <div v-for="sug in visibleSuggestions" :key="sug.kind + ':' + sug.ref" class="proactive-item">
          <div class="proactive-info">
            <span class="proactive-title">{{ sug.title }}</span>
            <small>{{ sug.reason }}</small>
          </div>
          <div class="proactive-actions">
            <el-button type="primary" plain size="mini" @click="openFromSuggestion(sug)">一键生成复盘草稿</el-button>
            <el-button type="text" size="mini" @click="dismissSuggestion(sug)">暂不提醒</el-button>
          </div>
        </div>
      </div>
    </el-card>

    <div class="timeline-toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索标题或正文"
        prefix-icon="el-icon-search"
        size="small"
        clearable
        class="toolbar-search"
        @clear="page = 1; loadNotes()"
        @keyup.enter.native="page = 1; loadNotes()"
      />
      <el-radio-group v-model="linkType" size="small" @change="page = 1; loadNotes()">
        <el-radio-button label="">全部</el-radio-button>
        <el-radio-button label="problem">题目</el-radio-button>
        <el-radio-button label="doc">讲义</el-radio-button>
        <el-radio-button label="vp">VP</el-radio-button>
        <el-radio-button label="topic">知识点</el-radio-button>
      </el-radio-group>
      <el-button type="primary" size="small" icon="el-icon-plus" class="toolbar-create" @click="openNewNote">新建复盘笔记</el-button>
    </div>

    <div v-if="allTags.length || activeTag" class="timeline-tags-bar">
      <button
        type="button"
        class="filter-tag"
        :class="{ active: !activeTag }"
        @click="selectTag('')"
      >全部标签</button>
      <button
        v-for="tag in allTags"
        :key="tag"
        type="button"
        class="filter-tag"
        :class="{ active: activeTag === tag }"
        @click="selectTag(tag)"
      >#{{ tag }}</button>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" class="timeline-alert">
      <el-button type="text" @click="loadNotes">重试</el-button>
    </el-alert>

    <div v-loading="loading" class="timeline-list-wrap">
      <div v-if="!loading && !items.length && !error" class="timeline-empty">
        <i class="el-icon-notebook-2" aria-hidden="true" />
        <p>还没有匹配的复盘笔记。做完题目、打完 VP 后，可使用 <code>@problem:</code> / <code>@doc:</code> / <code>@vp:</code> / <code>@topic:</code> 与 <code>#标签</code> 建立双向引用。</p>
      </div>

      <article v-for="note in items" :key="note.id" class="timeline-item" :class="{ 'is-pinned': note.pinned }">
        <header class="timeline-item-head">
          <div class="timeline-item-title-row">
            <i v-if="note.pinned" class="el-icon-paperclip pinned-icon" title="已置顶" />
            <h3>{{ note.title }}</h3>
            <el-tag size="mini" type="info">{{ sourceLabel(note.sourceKind) }}</el-tag>
          </div>
          <div class="timeline-item-ops">
            <span class="timeline-time">{{ formatTime(note.gmtModified || note.gmtCreate) }}</span>
            <el-button type="text" size="mini" @click="togglePin(note)">{{ note.pinned ? '取消置顶' : '置顶' }}</el-button>
            <el-button type="text" size="mini" @click="openEditNote(note)">编辑</el-button>
            <el-button type="text" size="mini" class="danger-text" @click="removeNote(note)">删除</el-button>
          </div>
        </header>

        <div class="timeline-item-body">
          <KnowledgeText :content="note.contentMd" format="markdown" />
        </div>

        <footer v-if="(note.tags && note.tags.length) || (note.links && note.links.length)" class="timeline-item-foot">
          <div v-if="note.tags && note.tags.length" class="note-tags">
            <button
              v-for="tag in note.tags"
              :key="tag"
              type="button"
              class="inline-tag"
              @click="selectTag(tag)"
            >#{{ tag }}</button>
          </div>
          <div v-if="note.links && note.links.length" class="note-links">
            <router-link
              v-for="link in note.links"
              :key="link.type + ':' + link.ref"
              :to="linkRoute(link)"
              class="inline-link-chip"
            >
              <i :class="linkIcon(link.type)" aria-hidden="true" />
              {{ linkPrefix(link.type) }}{{ link.label || link.ref }}
            </router-link>
          </div>
        </footer>
      </article>
    </div>

    <div v-if="total > limit" class="timeline-pagination">
      <el-pagination
        layout="prev, pager, next"
        :total="total"
        :page-size="limit"
        :current-page="page"
        @current-change="onPageChange"
      />
    </div>

    <el-dialog
      :title="editor.id ? '编辑复盘笔记' : '新建复盘笔记'"
      :visible.sync="editorVisible"
      width="720px"
      append-to-body
    >
      <div class="editor-form">
        <el-input v-model="editor.title" placeholder="复盘标题，例如：CF 2000B 贪心结论漏判" maxlength="160" show-word-limit />
        <div class="editor-quick-bar">
          <div class="quick-inserts">
            <button type="button" @click="insertSnippet('#复盘 ')">+ #标签</button>
            <button type="button" @click="insertSnippet('@problem:P1000 ')">+ @problem:</button>
            <button type="button" @click="insertSnippet('@doc:')">+ @doc:</button>
            <button type="button" @click="insertSnippet('@vp:')">+ @vp:</button>
            <button type="button" @click="insertSnippet('@topic:graph.shortest-path ')">+ @topic:</button>
          </div>
          <el-radio-group v-model="editorMode" size="mini">
            <el-radio-button label="edit">编辑</el-radio-button>
            <el-radio-button label="preview">预览</el-radio-button>
          </el-radio-group>
        </div>
        <el-input
          v-if="editorMode === 'edit'"
          v-model="editor.contentMd"
          type="textarea"
          :rows="12"
          placeholder="支持 Markdown、KaTeX 公式、#标签 与 @problem:P1000 / @doc:ID / @vp:RUN_ID / @topic:code 双向引用"
        />
        <div v-else class="editor-preview">
          <KnowledgeText :content="editor.contentMd" format="markdown" />
        </div>
        <div class="editor-meta-row">
          <el-checkbox v-model="editor.pinned">置顶此条复盘</el-checkbox>
          <span v-if="editorError" class="editor-error">{{ editorError }}</span>
        </div>
      </div>
      <div slot="footer">
        <el-button size="small" @click="editorVisible = false">取消</el-button>
        <el-button type="primary" size="small" :loading="saving" @click="saveNote">保存笔记</el-button>
      </div>
    </el-dialog>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';
import KnowledgeText from '@/components/oj/learning/KnowledgeText';

const DISMISS_STORAGE_KEY = 'hoj_review_dismissed_v1';
const DISMISS_TTL_MS = 7 * 24 * 3600 * 1000;

function readDismissed() {
  try {
    const raw = JSON.parse(window.localStorage.getItem(DISMISS_STORAGE_KEY) || '{}');
    const now = Date.now();
    const cleaned = {};
    Object.keys(raw || {}).forEach(k => {
      if (typeof raw[k] === 'number' && raw[k] > now) cleaned[k] = raw[k];
    });
    return cleaned;
  } catch (_) {
    return {};
  }
}

function saveDismissed(map) {
  try {
    window.localStorage.setItem(DISMISS_STORAGE_KEY, JSON.stringify(map));
  } catch (_) {
    return;
  }
}

export default {
  name: 'ReviewNoteTimeline',
  components: { KnowledgeText },
  data() {
    return {
      loading: false,
      error: '',
      items: [],
      total: 0,
      allTags: [],
      page: 1,
      limit: 20,
      keyword: '',
      activeTag: '',
      linkType: '',
      contestBlocked: false,
      suggestions: [],
      dismissedKeys: readDismissed(),
      editorVisible: false,
      editorMode: 'edit',
      saving: false,
      editorError: '',
      editor: {
        id: null,
        title: '',
        contentMd: '',
        sourceKind: 'MANUAL',
        sourceRef: '',
        pinned: false,
        tags: [],
        links: [],
      },
    };
  },
  computed: {
    visibleSuggestions() {
      return this.suggestions.filter(s => !this.dismissedKeys[s.kind + ':' + s.ref]);
    },
  },
  mounted() {
    this.loadNotes();
    this.loadProactive();
  },
  methods: {
    async loadNotes() {
      this.loading = true;
      this.error = '';
      try {
        const data = responseData(await api.reviewNotes({
          keyword: this.keyword.trim() || undefined,
          tag: this.activeTag || undefined,
          linkType: this.linkType || undefined,
          page: this.page,
          limit: this.limit,
        }));
        this.items = data.items || [];
        this.total = data.total || 0;
        this.allTags = data.allTags || [];
      } catch (e) {
        this.error = errorMessage(e);
      } finally {
        this.loading = false;
      }
    },
    async loadProactive() {
      try {
        const data = responseData(await api.reviewNoteProactive());
        this.contestBlocked = !!data.contestBlocked;
        this.suggestions = data.suggestions || [];
      } catch (_) {
        this.suggestions = [];
      }
    },
    selectTag(tag) {
      this.activeTag = this.activeTag === tag ? '' : tag;
      this.page = 1;
      this.loadNotes();
    },
    onPageChange(p) {
      this.page = p;
      this.loadNotes();
    },
    openNewNote() {
      this.editorError = '';
      this.editorMode = 'edit';
      this.editor = { id: null, title: '', contentMd: '', sourceKind: 'MANUAL', sourceRef: '', pinned: false, tags: [], links: [] };
      this.editorVisible = true;
    },
    openFromSuggestion(sug) {
      this.editorError = '';
      this.editorMode = 'edit';
      this.editor = {
        id: null,
        title: sug.draftTitle || '',
        contentMd: sug.draftContent || '',
        sourceKind: sug.kind || 'MANUAL',
        sourceRef: sug.ref || '',
        pinned: false,
        tags: (sug.tags || []).slice(),
        links: (sug.links || []).slice(),
      };
      this.editorVisible = true;
    },
    openEditNote(note) {
      this.editorError = '';
      this.editorMode = 'edit';
      this.editor = {
        id: note.id,
        title: note.title,
        contentMd: note.contentMd,
        sourceKind: note.sourceKind || 'MANUAL',
        sourceRef: note.sourceRef || '',
        pinned: !!note.pinned,
        tags: (note.tags || []).slice(),
        links: (note.links || []).slice(),
      };
      this.editorVisible = true;
    },
    insertSnippet(text) {
      this.editor.contentMd = (this.editor.contentMd || '') + text;
    },
    dismissSuggestion(sug) {
      this.$set(this.dismissedKeys, sug.kind + ':' + sug.ref, Date.now() + DISMISS_TTL_MS);
      saveDismissed(this.dismissedKeys);
    },
    async saveNote() {
      if (!this.editor.title.trim() || !this.editor.contentMd.trim()) {
        this.editorError = '请填写标题和正文';
        return;
      }
      this.saving = true;
      this.editorError = '';
      try {
        const payload = {
          title: this.editor.title.trim(),
          contentMd: this.editor.contentMd,
          sourceKind: this.editor.sourceKind,
          sourceRef: this.editor.sourceRef,
          pinned: this.editor.pinned,
          tags: this.editor.tags,
          links: this.editor.links,
        };
        if (this.editor.id) {
          await api.updateReviewNote(this.editor.id, payload);
          this.$message.success('复盘笔记已更新');
        } else {
          await api.createReviewNote(payload);
          this.$message.success('复盘笔记已保存');
        }
        this.editorVisible = false;
        this.page = 1;
        await this.loadNotes();
        await this.loadProactive();
      } catch (e) {
        this.editorError = errorMessage(e);
      } finally {
        this.saving = false;
      }
    },
    async togglePin(note) {
      try {
        await api.updateReviewNote(note.id, { pinned: !note.pinned });
        await this.loadNotes();
      } catch (e) {
        this.$message.error(errorMessage(e));
      }
    },
    async removeNote(note) {
      try {
        await this.$confirm('确认删除这条复盘笔记吗？', '删除确认', { type: 'warning' });
        await api.deleteReviewNote(note.id);
        this.$message.success('已删除');
        await this.loadNotes();
        await this.loadProactive();
      } catch (_) {
        return;
      }
    },
    sourceLabel(kind) {
      return { MANUAL: '手动笔记', PROBLEM: '做题沉淀', VP: 'VP 复盘', CONTEST: '赛后复盘', MCP: '外部 Agent' }[kind] || kind;
    },
    linkPrefix(type) {
      return { problem: '题目 ', doc: '讲义 ', vp: 'VP #', topic: '知识点 ' }[type] || '';
    },
    linkIcon(type) {
      return {
        problem: 'el-icon-edit-outline',
        doc: 'el-icon-reading',
        vp: 'el-icon-timer',
        topic: 'el-icon-share',
      }[type] || 'el-icon-link';
    },
    linkRoute(link) {
      if (link.type === 'problem') return { name: 'ProblemDetails', params: { problemID: link.ref } };
      if (link.type === 'doc') return { name: 'KnowledgeDocument', params: { documentID: link.ref } };
      if (link.type === 'vp') return { name: 'ProgrammingVirtualRun', params: { runID: link.ref } };
      return { name: 'Knowledge', query: { view: 'tree', topic: link.ref } };
    },
    formatTime(val) {
      if (!val) return '';
      return String(val).replace('T', ' ').slice(0, 16);
    },
  },
};
</script>

<style scoped>
.proactive-card {
  margin-bottom: 16px;
  border-color: rgba(33, 126, 157, 0.25);
  background: rgba(33, 126, 157, 0.04);
}
.proactive-head strong {
  color: var(--text, #1f2937);
  font-size: 14px;
}
.proactive-head small {
  margin-left: 10px;
  color: var(--muted, #6b7280);
  font-size: 12px;
}
.proactive-list {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.proactive-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 8px 12px;
  background: var(--panel, #fff);
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 8px;
}
.proactive-title {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--text, #1f2937);
}
.proactive-info small {
  color: var(--muted, #6b7280);
  font-size: 12px;
}
.timeline-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.toolbar-search {
  width: 240px;
}
.toolbar-create {
  margin-left: auto;
}
.timeline-tags-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 14px;
}
.filter-tag {
  border: 1px solid var(--line, #dcdfe6);
  background: var(--panel, #fff);
  color: var(--muted, #606266);
  border-radius: 999px;
  padding: 4px 12px;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.filter-tag.active {
  border-color: var(--accent, #217e9d);
  color: var(--accent, #217e9d);
  background: rgba(33, 126, 157, 0.08);
  font-weight: 600;
}
.timeline-alert {
  margin-bottom: 12px;
}
.timeline-list-wrap {
  min-height: 160px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.timeline-empty {
  text-align: center;
  padding: 36px 16px;
  color: var(--muted, #6b7280);
  border: 1px dashed var(--line, #d1d5db);
  border-radius: 10px;
}
.timeline-empty i {
  font-size: 28px;
  color: var(--accent, #217e9d);
  display: block;
  margin-bottom: 10px;
}
.timeline-item {
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 10px;
  padding: 16px 18px;
  background: var(--panel, #fff);
}
.timeline-item.is-pinned {
  border-left: 3px solid var(--accent, #217e9d);
}
.timeline-item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}
.timeline-item-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.timeline-item-title-row h3 {
  margin: 0;
  font-size: 16px;
  color: var(--text, #111827);
}
.pinned-icon {
  color: var(--accent, #217e9d);
}
.timeline-item-ops {
  display: flex;
  align-items: center;
  gap: 6px;
}
.timeline-time {
  font-size: 12px;
  color: var(--muted, #9ca3af);
  margin-right: 6px;
}
.danger-text {
  color: #dc2626;
}
.timeline-item-body {
  font-size: 14px;
  line-height: 1.75;
}
.timeline-item-foot {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--line, #f1f5f9);
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  align-items: center;
}
.note-tags,
.note-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.inline-tag {
  border: 0;
  background: var(--soft, #f3f4f6);
  color: var(--muted, #4b5563);
  border-radius: 6px;
  padding: 2px 8px;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.inline-tag:hover {
  color: var(--accent, #217e9d);
}
.inline-link-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid rgba(33, 126, 157, 0.3);
  color: var(--accent, #217e9d);
  text-decoration: none;
  font-size: 12px;
}
.inline-link-chip:hover {
  background: rgba(33, 126, 157, 0.08);
}
.timeline-pagination {
  margin-top: 16px;
  text-align: center;
}
.editor-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.editor-quick-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.quick-inserts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.quick-inserts button {
  border: 1px solid var(--line, #d1d5db);
  background: #f9fafb;
  color: var(--text, #374151);
  border-radius: 6px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}
.quick-inserts button:hover {
  border-color: var(--accent, #217e9d);
  color: var(--accent, #217e9d);
}
.editor-preview {
  min-height: 220px;
  max-height: 360px;
  overflow-y: auto;
  padding: 12px 14px;
  border: 1px solid var(--line, #dcdfe6);
  border-radius: 6px;
}
.editor-meta-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.editor-error {
  color: #dc2626;
  font-size: 12px;
}
</style>
