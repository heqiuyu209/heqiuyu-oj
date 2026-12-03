<template>
  <div class="learning-note-editor" :class="{ 'live-preview': live }">
    <div class="learning-note-toolbar">
      <el-radio-group v-model="live" size="mini" aria-label="笔记编辑模式">
        <el-radio-button :label="true">实时预览</el-radio-button>
        <el-radio-button :label="false">源码</el-radio-button>
      </el-radio-group>
      <el-popover v-model="pickerOpen" width="230" trigger="click" @show="openPicker" @hide="closePicker">
        <div class="learning-note-picker">
          <button v-for="choice in choices" :key="choice.source + ':' + (choice.id || choice.runId)"
            type="button" :disabled="inserting" @click="chooseDiagram(choice)">
            <span>{{ choice.title }}</span>
            <small>{{ choice.source === 'scratchpad' ? '草稿板' : '助教预览' }}</small>
          </button>
          <small v-if="!choices.length">先在草稿板或助教里创建知识图。</small>
        </div>
        <el-button slot="reference" class="learning-note-insert" size="mini" :loading="inserting">
          插入知识图
        </el-button>
      </el-popover>
    </div>
    <textarea ref="source" aria-label="本题笔记" placeholder="记录本题思路、卡点和复杂度"></textarea>
    <p v-if="insertError" class="learning-note-insert-error" role="alert">{{ insertError }}</p>
  </div>
</template>

<script>
import Vue from 'vue';
import { CodeMirror } from 'vue-codemirror-lite';
import 'codemirror/mode/markdown/markdown';
import 'codemirror/addon/selection/active-line';
import 'codemirror/addon/display/placeholder';
import 'codemirror/addon/edit/continuelist';
import { errorMessage } from '@/common/objective';
import { noteDiagramReferences } from '@/common/noteDiagrams';
import LearningNoteDiagram from './LearningNoteDiagram';

export default {
  name: 'LearningNoteEditor',
  props: {
    value: { type: String, default: '' },
    active: Boolean,
    diagrams: { type: Array, default: () => [] },
    allowAi: Boolean,
    getDiagramChoices: { type: Function, required: true },
    insertDiagram: { type: Function, required: true },
  },
  data: () => ({ live: true, pickerOpen: false, choices: [], inserting: false, insertError: '' }),
  watch: {
    value(value) {
      if (this.editor && this.editor.getValue() !== value) this.updateEditorValue(value);
    },
    active(visible) {
      if (visible) this.$nextTick(this.refresh);
    },
    live() {
      this.$nextTick(() => {
        this.syncDiagramWidgets();
        this.refresh();
      });
    },
    diagrams() { this.syncDiagramWidgets(); },
    allowAi() { this.syncDiagramWidgets(); },
  },
  mounted() {
    this.editor = CodeMirror.fromTextArea(this.$refs.source, {
      mode: {
        name: 'markdown',
        highlightFormatting: true,
        strikethrough: true,
        tokenTypeOverrides: { list1: 'note-list', list2: 'note-list', list3: 'note-list' },
      },
      lineWrapping: true,
      styleActiveLine: true,
      screenReaderLabel: '本题笔记',
      extraKeys: { Enter: 'newlineAndIndentContinueMarkdownList' },
    });
    this.editor.setValue(this.value);
    this.editor.clearHistory();
    this.widgets = new Map();
    this.editor.on('focus', () => { this.hasCaret = true; });
    this.editor.on('change', editor => {
      const value = editor.getValue();
      if (value !== this.value) this.$emit('input', value);
      if (this.diagrams.length) this.syncDiagramWidgets();
    });
    this.syncDiagramWidgets();
    if (window.ResizeObserver) {
      this.observer = new ResizeObserver(() => {
        if (this.active && this.$el.clientWidth) this.refresh();
      });
      this.observer.observe(this.$el);
    }
  },
  beforeDestroy() {
    if (this.observer) this.observer.disconnect();
    this.releaseBookmark();
    for (const entry of this.widgets.values()) this.removeDiagramWidget(entry);
    this.editor.toTextArea();
  },
  methods: {
    refresh() { if (this.editor) this.editor.refresh(); },
    openPicker() {
      if (this.inserting) return;
      this.insertError = '';
      this.choices = this.getDiagramChoices();
      this.releaseBookmark();
      const cursor = this.editor.getCursor();
      if (this.hasCaret || cursor.line || cursor.ch) {
        const line = cursor.line;
        this.bookmark = this.editor.setBookmark({ line, ch: this.editor.getLine(line).length });
      }
    },
    closePicker() {
      if (!this.inserting) this.releaseBookmark();
    },
    releaseBookmark() {
      if (this.bookmark) this.bookmark.clear();
      this.bookmark = null;
    },
    async chooseDiagram(choice) {
      if (this.inserting) return;
      this.inserting = true;
      this.pickerOpen = false;
      const bookmark = this.bookmark;
      try {
        await this.insertDiagram(choice, () => {
          if (this._isDestroyed || this._isBeingDestroyed) return null;
          const position = bookmark && bookmark.find();
          if (bookmark && !position) return null;
          return { text: this.editor.getValue(), line: position ? position.line : null };
        });
      } catch (error) {
        this.insertError = error.data || error.response ? errorMessage(error) : error.message;
      } finally {
        this.releaseBookmark();
        this.inserting = false;
      }
    },
    updateEditorValue(value) {
      const previous = this.editor.getValue();
      let start = 0, end = previous.length, nextEnd = value.length;
      while (start < end && start < nextEnd && previous[start] === value[start]) start++;
      while (start < end && start < nextEnd && previous[end - 1] === value[nextEnd - 1]) {
        end--;
        nextEnd--;
      }
      this.editor.replaceRange(value.slice(start, nextEnd), this.editor.posFromIndex(start), this.editor.posFromIndex(end), 'note-sync');
    },
    removeDiagramWidget(entry) {
      entry.widget.clear();
      entry.component.$destroy();
    },
    syncDiagramWidgets() {
      if (!this.editor || !this.widgets) return;
      const retained = new Set();
      const diagrams = new Map(this.diagrams.map(diagram => [diagram.id, diagram]));
      const references = this.live && diagrams.size ? noteDiagramReferences(this.editor.getValue()) : [];
      for (const reference of references) {
        const line = this.editor.getLineHandle(reference.line), diagram = diagrams.get(reference.id);
        if (!diagram) continue;
        retained.add(line);
        const existing = this.widgets.get(line);
        if (existing && existing.component.diagram.id === diagram.id) {
          existing.component.diagram = diagram;
          existing.component.allowAi = this.allowAi;
          continue;
        }
        if (existing) this.removeDiagramWidget(existing);
        const component = new Vue({
          parent: this,
          data: () => ({ diagram, allowAi: this.allowAi }),
          render(h) {
            return h(LearningNoteDiagram, {
              props: { diagram: this.diagram, allowAi: this.allowAi },
              on: { extend: target => this.$parent.$emit('extend-diagram', target) },
            });
          },
        }).$mount();
        const widget = this.editor.addLineWidget(line, component.$el, { noHScroll: true });
        const resize = typeof ResizeObserver === 'function' ? new ResizeObserver(() => widget.changed()) : null;
        if (resize) {
          resize.observe(component.$el);
          component.$once('hook:beforeDestroy', () => resize.disconnect());
        }
        this.widgets.set(line, { component, widget });
      }
      for (const [line, entry] of this.widgets) {
        if (retained.has(line)) continue;
        this.removeDiagramWidget(entry);
        this.widgets.delete(line);
      }
    },
  },
};
</script>

<style scoped>
.learning-note-editor { display: grid; gap: 8px; min-width: 0; }
.learning-note-toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 8px; }
.learning-note-picker { display: grid; gap: 4px; max-height: 240px; overflow: auto; }
.learning-note-picker button {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding: 6px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--text);
  font: inherit;
  text-align: left;
}
.learning-note-picker button:hover, .learning-note-picker button:focus-visible { background: var(--soft); }
.learning-note-picker small { color: var(--muted); white-space: nowrap; }
.learning-note-insert-error { margin: 0; font-size: 12px; color: var(--error, #c53939); }
.learning-note-editor ::v-deep .CodeMirror {
  height: min(320px, 45vh);
  min-height: 170px;
  background: var(--surface);
  color: var(--text);
  font: inherit;
  line-height: 1.6;
}
.learning-note-editor ::v-deep .CodeMirror-lines { padding: 9px 6px; }
.learning-note-editor ::v-deep .CodeMirror-placeholder { color: var(--muted); }
.learning-note-editor ::v-deep .CodeMirror-activeline-background { background: transparent; }
.live-preview ::v-deep .cm-header { color: var(--text); font-weight: 700; }
.live-preview ::v-deep .cm-header-1 { font-size: 22px; }
.live-preview ::v-deep .cm-header-2 { font-size: 19px; }
.live-preview ::v-deep .cm-header-3 { font-size: 17px; }
.live-preview ::v-deep .cm-quote { color: var(--muted); }
.live-preview ::v-deep .cm-link { color: var(--accent); }
.live-preview ::v-deep .cm-comment { font-family: Consolas, monospace; color: var(--text); }
.live-preview ::v-deep .cm-formatting-header,
.live-preview ::v-deep .cm-formatting-strong,
.live-preview ::v-deep .cm-formatting-em,
.live-preview ::v-deep .cm-formatting-code,
.live-preview ::v-deep .cm-formatting-strikethrough { display: none; }
.live-preview ::v-deep .CodeMirror-focused .CodeMirror-activeline .cm-formatting { display: inline; color: var(--muted); }
.live-preview ::v-deep .cm-formatting-list-ul { font-size: 0; }
.live-preview ::v-deep .cm-formatting-list-ul::before { content: '•'; margin-inline-end: 0.45em; font-size: 1rem; color: var(--muted); }
.live-preview ::v-deep .CodeMirror-focused .CodeMirror-activeline .cm-formatting-list-ul { font-size: inherit; }
.live-preview ::v-deep .CodeMirror-focused .CodeMirror-activeline .cm-formatting-list-ul::before { content: none; }
</style>
