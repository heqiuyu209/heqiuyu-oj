<template>
  <div ref="host" class="statement-highlighter" @mouseup="onPointerEnd" @keyup="onKeyEnd" @click="onHostClick">
    <slot />
    <div v-if="popover.open" ref="popover" class="statement-hl-popover" :style="popoverStyle" role="dialog" aria-label="题面划词标记">
      <div class="statement-hl-row">
        <button v-for="c in colors" :key="c.id" type="button" class="hl-swatch"
          :class="{ active: activeColor === c.id }" :style="{ background: c.swatch }"
          :title="'标记为' + c.label" :aria-label="'标记为' + c.label" @click="chooseColor(c.id)" />
        <button type="button" class="hl-btn" @click="toggleNoteEditor">
          {{ editingNote ? '收起批注' : (activeMark && activeMark.note ? '改批注' : '加批注') }}
        </button>
        <button v-if="notesKey" type="button" class="hl-btn" @click="sendToNotes">摘录到笔记</button>
        <button v-if="activeMark" type="button" class="hl-btn danger" @click="removeActive">删除</button>
      </div>
      <div v-if="editingNote" class="statement-hl-note">
        <input v-model="noteDraft" type="text" maxlength="300" placeholder="输入简短批注…" aria-label="批注内容"
          @keydown.enter.prevent="saveNote" />
        <button type="button" class="hl-btn primary" @click="saveNote">保存</button>
      </div>
    </div>
  </div>
</template>

<script>
import { readPreference, savePreference } from '@/common/appearance';
import { withLearningWorkspaceWrite } from '@/common/diagramBoard';
import { readNoteDocument } from '@/common/noteDiagrams';
import { HIGHLIGHT_COLORS, applyMarks, rangeToOffsets, readHighlights, saveHighlights } from '@/common/statementHighlights';
import myMessage from '@/common/message';

function newId() {
  return 'hl_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 7);
}

export default {
  name: 'StatementHighlighter',
  props: {
    scopeKey: { type: String, required: true },
    notesKey: { type: String, default: '' },
    contentSignature: { type: String, default: '' },
  },
  data: () => ({
    colors: HIGHLIGHT_COLORS,
    marks: [],
    popover: { open: false, top: 0, left: 0, markId: '', selection: null },
    editingNote: false,
    noteDraft: '',
    observer: null,
    syncTimer: null,
    applying: false,
  }),
  computed: {
    activeMark() {
      return this.popover.markId ? this.marks.find(m => m.id === this.popover.markId) || null : null;
    },
    activeColor() {
      return this.activeMark ? this.activeMark.color : '';
    },
    popoverStyle() {
      return { top: this.popover.top + 'px', left: this.popover.left + 'px' };
    },
  },
  watch: {
    scopeKey: {
      immediate: true,
      handler() {
        this.closePopover();
        this.marks = readHighlights(this.scopeKey);
        this.scheduleRestore();
      },
    },
    contentSignature() {
      this.closePopover();
      this.scheduleRestore();
    },
  },
  mounted() {
    document.addEventListener('mousedown', this.onOutsideClick, true);
    if (typeof MutationObserver !== 'undefined' && this.$refs.host) {
      this.observer = new MutationObserver(() => {
        if (!this.applying) this.scheduleRestore();
      });
      this.observer.observe(this.$refs.host, { childList: true, subtree: true, characterData: true });
    }
    this.scheduleRestore();
  },
  beforeDestroy() {
    clearTimeout(this.syncTimer);
    document.removeEventListener('mousedown', this.onOutsideClick, true);
    if (this.observer) {
      this.observer.disconnect();
      this.observer = null;
    }
  },
  methods: {
    scheduleRestore() {
      clearTimeout(this.syncTimer);
      this.syncTimer = setTimeout(() => {
        this.$nextTick(this.restoreMarks);
      }, 40);
    },
    restoreMarks() {
      if (!this.$refs.host) return;
      this.applying = true;
      try {
        applyMarks(this.$refs.host, this.marks);
      } finally {
        this.$nextTick(() => { this.applying = false; });
      }
    },
    positionPopover(rect) {
      const host = this.$refs.host;
      if (!host || !rect) return;
      const hostRect = host.getBoundingClientRect();
      const top = Math.max(4, rect.top - hostRect.top - 48);
      const maxLeft = Math.max(4, host.clientWidth - 320);
      const left = Math.max(4, Math.min(maxLeft, rect.left - hostRect.left));
      this.popover.top = Math.round(top);
      this.popover.left = Math.round(left);
    },
    onPointerEnd(event) {
      if (this.$refs.popover && this.$refs.popover.contains(event.target)) return;
      setTimeout(() => this.inspectSelection(), 0);
    },
    onKeyEnd() {
      this.inspectSelection();
    },
    inspectSelection() {
      const sel = window.getSelection ? window.getSelection() : null;
      if (!sel || !sel.rangeCount || sel.isCollapsed || !this.$refs.host) return;
      const range = sel.getRangeAt(0);
      const offsets = rangeToOffsets(this.$refs.host, range);
      if (!offsets) return;
      const rect = range.getBoundingClientRect();
      if (!rect || (!rect.width && !rect.height)) return;
      this.editingNote = false;
      this.noteDraft = '';
      this.popover.markId = '';
      this.popover.selection = offsets;
      this.positionPopover(rect);
      this.popover.open = true;
    },
    onHostClick(event) {
      if (this.$refs.popover && this.$refs.popover.contains(event.target)) return;
      const sel = window.getSelection ? window.getSelection() : null;
      if (sel && !sel.isCollapsed) return;
      const markEl = event.target && event.target.closest ? event.target.closest('mark.hoj-stmt-mark') : null;
      if (!markEl || !this.$refs.host || !this.$refs.host.contains(markEl)) return;
      const mark = this.marks.find(m => m.id === markEl.dataset.hlId);
      if (!mark) return;
      this.popover.markId = mark.id;
      this.popover.selection = null;
      this.noteDraft = mark.note || '';
      this.editingNote = Boolean(mark.note);
      this.positionPopover(markEl.getBoundingClientRect());
      this.popover.open = true;
    },
    onOutsideClick(event) {
      if (!this.popover.open) return;
      if (this.$refs.popover && this.$refs.popover.contains(event.target)) return;
      if (event.target && event.target.closest && event.target.closest('mark.hoj-stmt-mark')) return;
      this.closePopover();
    },
    closePopover() {
      this.popover.open = false;
      this.popover.markId = '';
      this.popover.selection = null;
      this.editingNote = false;
      this.noteDraft = '';
    },
    persist(next) {
      this.marks = next;
      saveHighlights(this.scopeKey, next);
      this.restoreMarks();
    },
    clearSelection() {
      try {
        const sel = window.getSelection && window.getSelection();
        if (sel) sel.removeAllRanges();
      } catch (_) {}
    },
    ensureActiveMark(color) {
      if (this.activeMark) {
        const updated = this.marks.map(m => (m.id === this.activeMark.id ? { ...m, color } : m));
        this.persist(updated);
        return this.activeMark.id;
      }
      if (!this.popover.selection) return '';
      const id = newId();
      const sel = this.popover.selection;
      // Drop overlapping existing highlights so non-overlapping storage stays clean.
      const filtered = this.marks.filter(m => m.end <= sel.start || m.start >= sel.end);
      filtered.push({ id, ...sel, color, note: '', createdAt: Date.now() });
      this.persist(filtered);
      this.clearSelection();
      this.popover.markId = id;
      this.popover.selection = null;
      return id;
    },
    chooseColor(color) {
      const id = this.ensureActiveMark(color);
      if (id && !this.editingNote) this.closePopover();
    },
    toggleNoteEditor() {
      if (!this.activeMark && this.popover.selection) {
        this.ensureActiveMark('yellow');
      }
      this.editingNote = !this.editingNote;
      if (this.editingNote && this.activeMark) {
        this.noteDraft = this.activeMark.note || '';
      }
    },
    saveNote() {
      if (!this.activeMark) return;
      const note = this.noteDraft.trim().slice(0, 300);
      const updated = this.marks.map(m => (m.id === this.activeMark.id ? { ...m, note } : m));
      this.persist(updated);
      this.closePopover();
    },
    removeActive() {
      if (!this.activeMark) return;
      const id = this.activeMark.id;
      this.persist(this.marks.filter(m => m.id !== id));
      this.closePopover();
    },
    async sendToNotes() {
      if (!this.notesKey) return;
      const text = this.activeMark ? this.activeMark.text : (this.popover.selection && this.popover.selection.text) || '';
      const note = this.activeMark ? this.activeMark.note : this.noteDraft.trim();
      if (!text.trim()) return;
      const snippet = '> ' + text.trim().replace(/\n+/g, '\n> ') + (note ? '\n批注：' + note : '');
      try {
        const next = await withLearningWorkspaceWrite(this.notesKey, () => {
          const prior = readNoteDocument(readPreference(this.notesKey, {}));
          const combined = prior.notes ? prior.notes + '\n\n' + snippet : snippet;
          const doc = { ...prior, notes: combined };
          if (!savePreference(this.notesKey, doc)) throw new Error('本地保存失败');
          return doc;
        });
        this.$root.$emit('hoj:problem-notes-changed', this.notesKey, next, this);
        myMessage.success('已摘录到本题笔记');
        this.closePopover();
      } catch (e) {
        myMessage.error((e && e.message) || '摘录失败');
      }
    },
  },
};
</script>

<style scoped>
.statement-highlighter {
  position: relative;
}
.statement-hl-popover {
  position: absolute;
  z-index: 40;
  background: var(--panel, #fff);
  color: var(--text, #1f2937);
  border: 1px solid var(--line, #dce3ec);
  border-radius: 8px;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.14);
  padding: 6px 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.statement-hl-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: nowrap;
}
.hl-swatch {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
  padding: 0;
}
.hl-swatch.active {
  border-color: var(--text, #1f2937);
}
.hl-btn {
  border: 1px solid var(--line, #dce3ec);
  background: var(--soft, #f6f8fa);
  color: var(--text, #1f2937);
  border-radius: 5px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
}
.hl-btn:hover {
  border-color: var(--accent, #2086a2);
}
.hl-btn.primary {
  background: var(--accent, #2086a2);
  color: #fff;
  border-color: var(--accent, #2086a2);
}
.hl-btn.danger {
  color: #c84b48;
}
.statement-hl-note {
  display: flex;
  gap: 6px;
}
.statement-hl-note input {
  flex: 1 1 auto;
  min-width: 170px;
  border: 1px solid var(--line, #dce3ec);
  background: var(--bg, #fff);
  color: var(--text, #1f2937);
  border-radius: 5px;
  padding: 4px 8px;
  font-size: 12px;
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark {
  color: inherit;
  border-radius: 3px;
  padding: 0 1px;
  cursor: pointer;
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark--yellow {
  background: rgba(246, 213, 92, 0.45);
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark--green {
  background: rgba(111, 207, 151, 0.4);
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark--blue {
  background: rgba(100, 181, 246, 0.38);
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark--pink {
  background: rgba(244, 143, 177, 0.38);
}
.statement-highlighter ::v-deep mark.hoj-stmt-mark.is-noted {
  text-decoration: underline wavy;
  text-decoration-color: var(--accent, #2086a2);
}
</style>
