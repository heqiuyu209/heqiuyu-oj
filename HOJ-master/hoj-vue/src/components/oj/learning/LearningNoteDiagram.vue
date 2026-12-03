<template>
  <div class="learning-note-diagram">
    <KnowledgeDiagram :diagram="diagram" />
    <div v-if="allowAi" class="learning-note-diagram-actions">
      <label v-if="diagram.nodes.length > 1">
        <span>续画起点</span>
        <select v-model="anchor" aria-label="笔记续画节点">
          <option v-for="node in diagram.nodes" :key="node.id" :value="node.id">{{ node.label }}</option>
        </select>
      </label>
      <el-button size="mini" @click="$emit('extend', { id: diagram.id, anchor })">请助教续画</el-button>
    </div>
  </div>
</template>

<script>
import KnowledgeDiagram from './KnowledgeDiagram';

export default {
  name: 'LearningNoteDiagram',
  components: { KnowledgeDiagram },
  props: { diagram: { type: Object, required: true }, allowAi: Boolean },
  data() { return { anchor: this.diagram.nodes[0].id }; },
  watch: {
    diagram() {
      if (!this.diagram.nodes.some(node => node.id === this.anchor)) this.anchor = this.diagram.nodes[0].id;
    },
  },
};
</script>

<style scoped>
.learning-note-diagram {
  box-sizing: border-box;
  min-width: 0;
  padding: 5px 8px 9px;
  background: var(--surface);
}
.learning-note-diagram-actions { display: flex; flex-wrap: wrap; gap: 6px 8px; align-items: center; margin-top: 7px; }
.learning-note-diagram-actions label { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; color: var(--muted); font-size: 12px; }
.learning-note-diagram-actions select {
  max-width: 100%;
  padding: 3px 5px;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: var(--surface);
  color: var(--text);
}
</style>
