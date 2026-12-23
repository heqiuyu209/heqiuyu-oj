<template>
  <div class="learning-problem-notes">
    <LearningNoteEditor :key="scope" :value="notes" :active="active" :diagrams="diagrams" :allow-ai="allowAi"
      :get-diagram-choices="diagramChoices" :insert-diagram="insertDiagram" @input="saveText" @extend-diagram="extendDiagram" />
    <div class="learning-note-actions">
      <small v-if="error" class="learning-note-error" role="alert">{{ error }}</small>
      <small v-else class="muted">本地草稿（当前浏览器）· 可同步至云端复盘</small>
      <div class="learning-note-right-actions">
        <el-button
          v-if="allowAi && problem && problem.problemId"
          type="text"
          size="mini"
          :loading="syncingCloud"
          @click="saveToTimeline"
        >沉淀到复盘时间线</el-button>
        <LearningNoteExport :key="scope" :problem="problem" :read-code="readCode" :notes="notes" :diagrams="diagrams" />
      </div>
    </div>
    <div v-if="allowAi && cloudBacklinks.length" class="cloud-backlinks">
      <i class="el-icon-notebook-2" aria-hidden="true" />
      <span>已关联 {{ cloudBacklinks.length }} 条云端复盘：</span>
      <router-link v-for="item in cloudBacklinks.slice(0, 3)" :key="item.id" to="/learning" class="cloud-backlink-item">{{ item.title }}</router-link>
    </div>
  </div>
</template>

<script>
import api from '@/common/api';
import { readPreference, savePreference } from '@/common/appearance';
import { noteDiagramPreviews, registerDiagramDestination, withLearningWorkspaceWrite } from '@/common/diagramBoard';
import { diagramId, diagramSnapshot, resolveScratchpadItems } from '@/common/knowledgeDiagram';
import { readNoteDocument, noteDiagramInsertion, noteDiagramReferences } from '@/common/noteDiagrams';
import { responseData } from '@/common/objective';
import LearningNoteEditor from './LearningNoteEditor';
import LearningNoteExport from './LearningNoteExport';

export default {
  name: 'LearningProblemNotes',
  components: { LearningNoteEditor, LearningNoteExport },
  props: { notesKey: { type: String, required: true }, active: Boolean, allowAi: Boolean, problem: Object, readCode: Function },
  data: () => ({ notes: '', savedText: '', diagrams: [], error: '', savingText: false, syncingCloud: false, cloudBacklinks: [], generation: 0 }),
  computed: {
    scope() { return this.notesKey + ':' + this.$store.getters.authEpoch; },
    scratchpadKey() { return 'sketch:' + this.notesKey.slice('notes:'.length); },
  },
  watch: {
    scope: {
      immediate: true,
      handler() {
        const document = this.document(this.notesKey);
        this.generation++;
        this.savingText = false;
        this.notes = document.notes;
        this.savedText = document.notes;
        this.diagrams = document.diagrams;
        this.error = '';
        this.loadCloudBacklinks();
      },
    },
  },
  mounted() {
    this.unregisterDestination = registerDiagramDestination({
      key: () => this.notesKey,
      available: () => this.allowAi && this.active,
      apply: this.applyDiagram,
    });
    this.$root.$on('hoj:problem-notes-changed', this.receiveNotes);
    window.addEventListener('storage', this.storageChanged);
  },
  beforeDestroy() {
    this.generation++;
    this.unregisterDestination();
    this.$root.$off('hoj:problem-notes-changed', this.receiveNotes);
    window.removeEventListener('storage', this.storageChanged);
  },
  methods: {
    document(key) { return readNoteDocument(readPreference(key, {})); },
    receiveNotes(key, document, sender) {
      if (sender === this || key !== this.notesKey) return;
      this.diagrams = document.diagrams;
      if (this.notes === this.savedText) {
        this.notes = document.notes;
        this.savedText = document.notes;
        this.error = '';
      }
    },
    storageChanged(event) {
      if (event.key === 'cdutetc:' + this.notesKey) this.receiveNotes(this.notesKey, this.document(this.notesKey));
    },
    writeDocument(change, { includeText = false, current = () => true } = {}) {
      const key = this.notesKey, generation = this.generation;
      return withLearningWorkspaceWrite(key, () => {
        if (key !== this.notesKey || generation !== this.generation || !current())
          throw new Error('笔记或助教状态已变化。');
        const prior = this.document(key);
        const next = change(prior);
        if (next !== prior && !savePreference(key, next)) throw new Error('浏览器保存失败，请复制笔记备份。');
        if (includeText || this.notes === this.savedText) {
          this.notes = next.notes;
          this.savedText = next.notes;
        }
        this.diagrams = next.diagrams;
        if (next !== prior) this.$root.$emit('hoj:problem-notes-changed', key, next, this);
        return next;
      });
    },
    requireCurrentText(prior) {
      if (prior.notes !== this.savedText && prior.notes !== this.notes) {
        throw new Error('另一页面已修改本题笔记。当前文字仍在编辑器里，请复制备份后刷新。');
      }
    },
    async saveText(value) {
      this.notes = value;
      if (this.savingText) return;
      const generation = this.generation;
      let saved = false;
      this.savingText = true;
      try {
        await this.writeDocument(prior => {
          this.requireCurrentText(prior);
          return prior.notes === this.notes ? prior : { ...prior, notes: this.notes };
        }, { includeText: true });
        saved = true;
        if (generation === this.generation) this.error = '';
      } catch (error) {
        if (generation === this.generation) this.error = error.message;
      } finally {
        if (generation === this.generation) {
          this.savingText = false;
          if (saved && this.notes !== this.savedText) this.saveText(this.notes);
        }
      }
    },
    async saveToTimeline() {
      if (!this.allowAi || !this.problem || !this.problem.problemId) return;
      const body = (this.notes || '').trim();
      if (!body) {
        this.$message.info('请先写下本题思路或复盘内容');
        return;
      }
      this.syncingCloud = true;
      try {
        const pid = String(this.problem.problemId);
        const title = pid + (this.problem.title ? ' ' + this.problem.title : '') + ' 做题复盘';
        await api.createReviewNote({
          title,
          contentMd: body + '\n\n@problem:' + pid + ' #做题沉淀',
          sourceKind: 'PROBLEM',
          sourceRef: pid,
          tags: ['做题沉淀'],
          links: [{ type: 'problem', ref: pid, label: pid }],
        });
        this.$message.success('已沉淀到学习工作台「复盘时间线」');
        this.loadCloudBacklinks();
      } catch (err) {
        this.$message.error((err && err.message) || '沉淀失败，请稍后重试');
      } finally {
        this.syncingCloud = false;
      }
    },
    async loadCloudBacklinks() {
      if (!this.allowAi || !this.problem || !this.problem.problemId || !this.$store.getters.isAuthenticated) {
        this.cloudBacklinks = [];
        return;
      }
      try {
        const list = responseData(await api.reviewNoteBacklinks({
          linkType: 'problem',
          linkRef: String(this.problem.problemId),
        }));
        this.cloudBacklinks = Array.isArray(list) ? list : [];
      } catch (_) {
        this.cloudBacklinks = [];
      }
    },
    scratchpadDiagrams() {
      const items = readPreference(this.scratchpadKey, []);
      return resolveScratchpadItems(Array.isArray(items) ? items : []).filter(item => item.kind === 'diagram');
    },
    diagramChoices() {
      const saved = this.scratchpadDiagrams().map(graph => ({ id: graph.id, title: graph.title, mark: graph.mark, source: 'scratchpad' }));
      const previews = this.allowAi
        ? noteDiagramPreviews(this.notesKey).map(preview => ({ ...preview, source: 'assistant' }))
        : [];
      return [...saved, ...previews];
    },
    async insertDiagram(choice, getPlacement) {
      const generation = this.generation;
      let prepared;
      if (choice.source === 'assistant') {
        if (!this.allowAi || !noteDiagramPreviews(this.notesKey).some(preview => preview.runId === choice.runId))
          throw new Error('助教的绘图预览已过期，请重新生成。');
        const status = responseData(await api.aiLearningRun(choice.runId));
        if (status.state !== 'SUCCEEDED' || !status.diagram) throw new Error('这次绘图结果不可用，请重新生成。');
        prepared = status.diagram;
      }
      const current = () => generation === this.generation && this.active
        && (choice.source !== 'assistant' || this.allowAi && noteDiagramPreviews(this.notesKey).some(preview => preview.runId === choice.runId));
      await this.writeDocument(prior => {
        this.requireCurrentText(prior);
        const graph = prepared || this.scratchpadDiagrams().find(item => item.id === choice.id && item.mark === choice.mark);
        if (!graph) throw new Error('草稿板里的图已经改过，请重新选择。');
        const placement = getPlacement();
        if (!placement || placement.text !== this.notes) throw new Error('笔记编辑位置已变化，请重新插入。');
        const { title, nodes, edges } = diagramSnapshot(graph);
        const id = diagramId();
        const copy = { id, title, nodes, edges, revision: 1, mark: diagramId() };
        return { ...prior, notes: noteDiagramInsertion(placement.text, placement.line, id), diagrams: [...prior.diagrams, copy] };
      }, { includeText: true, current });
      this.error = '';
    },
    extendDiagram({ id, anchor }) {
      if (!this.allowAi || !this.active || !noteDiagramReferences(this.notes).some(reference => reference.id === id)) return;
      const graph = this.diagrams.find(item => item.id === id);
      if (!graph || !graph.nodes.some(node => node.id === anchor)) return;
      this.$root.$emit('hoj:extend-knowledge-diagram', { key: this.notesKey, mark: graph.mark, graph: diagramSnapshot(graph, anchor) });
    },
    async applyDiagram(diagram, target, runId, current) {
      if (!target || target.key !== this.notesKey || diagram.id !== target.graph.id || diagram.baseRevision < target.graph.revision)
        throw new Error('要更新的笔记图已变化，请重新选择。');
      await this.writeDocument(prior => {
        const graph = prior.diagrams.find(item => item.id === target.graph.id);
        if (!graph || !noteDiagramReferences(prior.notes).some(reference => reference.id === graph.id)
            || !noteDiagramReferences(this.notes).some(reference => reference.id === graph.id))
          throw new Error('笔记里的这张图已移除。');
        if (graph.mark === runId) return prior;
        if (graph.mark !== target.mark || graph.revision !== target.graph.revision)
          throw new Error('笔记里的图已被修改，请从当前版本重新续画。');
        const currentGraph = diagramSnapshot(graph);
        if (diagram.nodes.length <= graph.nodes.length
            || JSON.stringify(diagram.nodes.slice(0, graph.nodes.length)) !== JSON.stringify(currentGraph.nodes)
            || JSON.stringify(diagram.edges.slice(0, graph.edges.length)) !== JSON.stringify(currentGraph.edges))
          throw new Error('续画结果和笔记里的原图不一致。');
        const changed = { ...graph, nodes: diagram.nodes, edges: diagram.edges, revision: graph.revision + 1, mark: runId };
        return { ...prior, diagrams: prior.diagrams.map(item => item.id === graph.id ? changed : item) };
      }, { current: () => this.allowAi && this.active && current() });
      return '已更新笔记里的图。';
    },
  },
};
</script>

<style scoped>
.learning-problem-notes { min-width: 0; min-height: 0; display: flex; flex-direction: column; flex: 1; }
.learning-note-actions { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.learning-note-right-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.cloud-backlinks { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 8px; padding: 6px 10px; border-radius: 6px; background: var(--soft, #f4f8fa); font-size: 12px; color: var(--muted, #657c88); }
.cloud-backlink-item { color: var(--accent, #217c9e); text-decoration: none; max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cloud-backlink-item:hover { text-decoration: underline; }
.learning-note-error { color: var(--error, #c53939); }
</style>
