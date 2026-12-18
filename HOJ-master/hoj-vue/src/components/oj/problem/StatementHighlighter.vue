<template>
  <div ref="shell" class="statement-highlighter-shell" :class="{ 'has-cbm-clouds': !cbmDisabled && resolvedClouds.length > 0 }">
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
    <div v-if="!cbmDisabled && resolvedClouds.length" ref="cbmLayer" class="cbm-cloud-layer" aria-label="题意核对提醒">
      <div
        v-for="item in resolvedClouds"
        :key="item.id"
        class="cbm-cloud-anchor"
        :style="{ top: item.top + 'px' }"
        @mouseenter="openCloud(item.id)"
      >
        <button
          type="button"
          class="cbm-cloud-badge"
          :class="{ active: activeCloudId === item.id }"
          :title="item.cloud.checkQuestion"
          :aria-label="'题意核对：' + item.cloud.checkQuestion"
          @click.stop="toggleCloud(item.id)"
        >
          <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M17.5 19H9a5 5 0 0 1-.8-9.94A6 6 0 0 1 19.8 11 4 4 0 0 1 17.5 19z" />
          </svg>
        </button>
        <div v-if="activeCloudId === item.id" class="cbm-cloud-popover" role="dialog" aria-label="题意核对气泡" @click.stop>
          <div class="cbm-cloud-head">
            <span class="cbm-cloud-tag" :class="'is-' + String(item.cloud.category || 'STATEMENT').toLowerCase()">{{ categoryLabel(item.cloud.category) }}</span>
            <button type="button" class="cbm-cloud-close" aria-label="忽略提醒" title="忽略提醒" @click.stop="dismissCloud(item.cloud)">×</button>
          </div>
          <p class="cbm-cloud-question">{{ item.cloud.checkQuestion }}</p>
          <div class="cbm-cloud-actions">
            <button type="button" class="cbm-cloud-mute" @click.stop="muteToday(item.cloud)">本日不再提醒</button>
            <button type="button" class="cbm-cloud-ask" @click.stop="askCloud(item.cloud)">问助教继续排查</button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script>
import { readPreference, savePreference } from '@/common/appearance';
import { withLearningWorkspaceWrite } from '@/common/diagramBoard';
import { readNoteDocument } from '@/common/noteDiagrams';
import { HIGHLIGHT_COLORS, applyMarks, rangeToOffsets, readHighlights, saveHighlights } from '@/common/statementHighlights';
import { CBM_CATEGORY_LABELS, resolveCbmAnchor, computeRightMarginTop } from '@/common/statementCbmAnchors';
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
    cbmClouds: { type: Array, default: () => [] },
    cbmDisabled: { type: Boolean, default: true },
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
    resolvedClouds: [],
    activeCloudId: '',
    shownCloudIds: [],
    cbmTimer: null,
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
        this.shownCloudIds = [];
        this.activeCloudId = '';
        this.resolvedClouds = [];
        this.marks = readHighlights(this.scopeKey);
        this.scheduleRestore();
        this.scheduleCbmResolve();
      },
    },
    contentSignature() {
      this.closePopover();
      this.scheduleRestore();
      this.scheduleCbmResolve();
    },
    cbmClouds: {
      deep: true,
      handler() {
        this.scheduleCbmResolve();
      },
    },
    cbmDisabled(disabled) {
      if (disabled) {
        clearTimeout(this.cbmTimer);
        this.resolvedClouds = [];
        this.activeCloudId = '';
      } else {
        this.scheduleCbmResolve();
      }
    },
  },
  mounted() {
    document.addEventListener('mousedown', this.onOutsideClick, true);
    window.addEventListener('resize', this.scheduleCbmResolve);
    if (typeof MutationObserver !== 'undefined' && this.$refs.host) {
      this.observer = new MutationObserver(() => {
        if (!this.applying) this.scheduleRestore();
      });
      this.observer.observe(this.$refs.host, { childList: true, subtree: true, characterData: true });
    }
    this.scheduleRestore();
    this.scheduleCbmResolve();
  },
  beforeDestroy() {
    clearTimeout(this.syncTimer);
    clearTimeout(this.cbmTimer);
    document.removeEventListener('mousedown', this.onOutsideClick, true);
    window.removeEventListener('resize', this.scheduleCbmResolve);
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
      if (this.activeCloudId && (!this.$refs.cbmLayer || !this.$refs.cbmLayer.contains(event.target))) {
        this.activeCloudId = '';
      }
      if (!this.popover.open) return;
      if (this.$refs.popover && this.$refs.popover.contains(event.target)) return;
      if (event.target && event.target.closest && event.target.closest('mark.hoj-stmt-mark')) return;
      this.closePopover();
    },
    categoryLabel(category) {
      return CBM_CATEGORY_LABELS[category] || CBM_CATEGORY_LABELS.STATEMENT;
    },
    scheduleCbmResolve() {
      clearTimeout(this.cbmTimer);
      if (this.cbmDisabled || !Array.isArray(this.cbmClouds) || !this.cbmClouds.length) {
        this.resolvedClouds = [];
        this.activeCloudId = '';
        return;
      }
      this.cbmTimer = setTimeout(() => {
        this.$nextTick(this.resolveCbmPositions);
      }, 60);
    },
    resolveCbmPositions() {
      if (this.cbmDisabled || !this.$refs.host || !Array.isArray(this.cbmClouds) || !this.cbmClouds.length) {
        this.resolvedClouds = [];
        return;
      }
      const next = [];
      for (let i = 0; i < this.cbmClouds.length; i++) {
        const cloud = this.cbmClouds[i];
        if (!cloud || !cloud.constraintId || !cloud.anchor) continue;
        const resolved = resolveCbmAnchor(this.$refs.host, cloud.anchor);
        const top = resolved && resolved.blockEl ? computeRightMarginTop(this.$refs.host, resolved.blockEl) : 8;
        next.push({ id: cloud.constraintId, top, cloud });
        if (!this.shownCloudIds.includes(cloud.constraintId)) {
          this.shownCloudIds.push(cloud.constraintId);
          this.$emit('cbm-shown', cloud);
        }
      }
      this.resolvedClouds = next;
      if (next.length && !next.some(item => item.id === this.activeCloudId)) {
        this.activeCloudId = next[0].id;
      }
    },
    openCloud(id) {
      if (!this.cbmDisabled) this.activeCloudId = id;
    },
    toggleCloud(id) {
      if (this.cbmDisabled) return;
      this.activeCloudId = this.activeCloudId === id ? '' : id;
    },
    askCloud(cloud) {
      this.$emit('cbm-ask', cloud);
    },
    dismissCloud(cloud) {
      if (this.activeCloudId === cloud.constraintId) this.activeCloudId = '';
      this.$emit('cbm-dismiss', cloud);
    },
    muteToday(cloud) {
      if (this.activeCloudId === cloud.constraintId) this.activeCloudId = '';
      this.$emit('cbm-mute-today', cloud);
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
.statement-highlighter-shell {
  position: relative;
}
.statement-highlighter-shell.has-cbm-clouds .statement-highlighter {
  padding-right: 34px;
}
.statement-highlighter {
  position: relative;
}
.cbm-cloud-layer {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 0;
  z-index: 38;
  pointer-events: none;
}
.cbm-cloud-anchor {
  position: absolute;
  right: 2px;
  pointer-events: auto;
}
.cbm-cloud-badge {
  width: 26px;
  height: 26px;
  border-radius: 999px;
  border: 1px solid rgba(32, 134, 162, 0.36);
  background: var(--panel, #fff);
  color: var(--accent, #2086a2);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  box-shadow: 0 3px 10px rgba(32, 134, 162, 0.16);
  transition: transform 0.15s ease, background 0.15s ease, color 0.15s ease;
}
.cbm-cloud-badge:hover,
.cbm-cloud-badge.active {
  background: var(--accent, #2086a2);
  color: #fff;
  transform: scale(1.06);
}
.cbm-cloud-popover {
  position: absolute;
  top: -4px;
  right: 32px;
  width: 264px;
  max-width: calc(100vw - 48px);
  background: var(--panel, #fff);
  color: var(--text, #1f2937);
  border: 1px solid rgba(32, 134, 162, 0.35);
  border-radius: 10px;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.14);
  padding: 10px 12px;
  z-index: 42;
}
.cbm-cloud-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}
.cbm-cloud-tag {
  font-size: 11px;
  font-weight: 600;
  color: var(--accent, #2086a2);
  background: rgba(32, 134, 162, 0.12);
  border-radius: 4px;
  padding: 1px 6px;
}
.cbm-cloud-tag.is-complexity_risk {
  color: #b45309;
  background: rgba(245, 158, 11, 0.15);
}
.cbm-cloud-tag.is-recurring_mistake {
  color: #b91c1c;
  background: rgba(239, 68, 68, 0.14);
}
:root[data-theme='dark'] .cbm-cloud-tag.is-complexity_risk {
  color: #fbbf24;
  background: rgba(245, 158, 11, 0.2);
}
:root[data-theme='dark'] .cbm-cloud-tag.is-recurring_mistake {
  color: #fca5a5;
  background: rgba(239, 68, 68, 0.22);
}
.cbm-cloud-close {
  border: none;
  background: transparent;
  color: var(--muted, #6b7280);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  padding: 0 2px;
}
.cbm-cloud-close:hover {
  color: var(--text, #1f2937);
}
.cbm-cloud-question {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--text, #1f2937);
}
.cbm-cloud-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.cbm-cloud-mute {
  border: none;
  background: transparent;
  color: var(--muted, #6b7280);
  font-size: 11px;
  padding: 2px 0;
  cursor: pointer;
}
.cbm-cloud-mute:hover {
  color: var(--text, #1f2937);
  text-decoration: underline;
}
.cbm-cloud-ask {
  border: 1px solid rgba(32, 134, 162, 0.45);
  background: rgba(32, 134, 162, 0.1);
  color: var(--accent, #2086a2);
  border-radius: 6px;
  padding: 3px 9px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}
.cbm-cloud-ask:hover {
  background: var(--accent, #2086a2);
  color: #fff;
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
