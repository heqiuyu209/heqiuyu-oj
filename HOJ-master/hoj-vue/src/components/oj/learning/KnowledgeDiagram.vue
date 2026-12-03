<template>
  <figure class="knowledge-diagram">
    <figcaption>{{ diagram.title }}</figcaption>
    <div ref="viewport" class="knowledge-diagram-scroll" tabindex="0" aria-label="知识图画布">
      <canvas ref="canvas" role="img" :aria-label="description"
        :style="{ width: bounds.width + 'px', height: bounds.height + 'px' }" />
    </div>
  </figure>
</template>

<script>
import { appearanceRuntime } from '@/common/appearance';
import { diagramBounds, diagramPalette, drawKnowledgeDiagram, layoutDiagram } from '@/common/knowledgeDiagram';

export default {
  name: 'KnowledgeDiagram',
  props: { diagram: { type: Object, required: true } },
  data: () => ({ availableWidth: 422 }),
  computed: {
    positioned() {
      return { ...this.diagram, nodes: layoutDiagram(this.diagram.nodes, this.diagram.edges, this.availableWidth) };
    },
    bounds() { return diagramBounds(this.positioned.nodes); },
    dark() { return appearanceRuntime.dark; },
    description() {
      const names = new Map(this.diagram.nodes.map(node => [node.id, node.label]));
      const links = this.diagram.edges.map(edge => [names.get(edge.from), edge.label, names.get(edge.to)].filter(Boolean).join('，'));
      return [this.diagram.title, ...(links.length ? links : Array.from(names.values()))].join('。');
    },
  },
  watch: {
    positioned() { this.$nextTick(this.paint); },
    dark() { this.$nextTick(this.paint); },
  },
  mounted() {
    if (window.ResizeObserver) {
      this.resizeObserver = new ResizeObserver(this.resize);
      this.resizeObserver.observe(this.$refs.viewport);
    }
    this.resize();
    this.paint();
  },
  beforeDestroy() { if (this.resizeObserver) this.resizeObserver.disconnect(); },
  methods: {
    resize() {
      if (this.$refs.viewport) this.availableWidth = Math.max(204, Math.min(422, this.$refs.viewport.clientWidth));
    },
    paint() {
      const canvas = this.$refs.canvas;
      if (!canvas) return;
      const { width, height } = this.bounds;
      const scale = Math.min(window.devicePixelRatio || 1, 2, Math.sqrt(4000000 / (width * height)));
      canvas.width = Math.ceil(width * scale);
      canvas.height = Math.ceil(height * scale);
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.setTransform(scale, 0, 0, scale, 0, 0);
      const highlighted = this.diagram.baseRevision ? this.diagram.addedNodeIds : [];
      drawKnowledgeDiagram(ctx, this.positioned, diagramPalette(canvas), null, highlighted);
    },
  },
};
</script>

<style scoped>
.knowledge-diagram { margin: 0; min-width: 0; }
.knowledge-diagram figcaption { margin-bottom: 6px; font-size: 14px; font-weight: 600; }
.knowledge-diagram-scroll {
  max-height: 320px;
  overflow: auto;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--surface) radial-gradient(var(--line) 1px, transparent 1px) 0 0 / 15px 15px;
}
.knowledge-diagram-scroll:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.knowledge-diagram-scroll canvas { display: block; max-width: none; }
</style>
