<template>
  <section class="problem-scratchpad" aria-label="本题草稿板">
    <div class="scratchpad-toolbar" role="group" aria-label="绘图工具">
      <button v-for="item in tools" :key="item.id" type="button" class="scratchpad-tool"
        :aria-pressed="tool === item.id"
        :aria-expanded="item.id === 'pen' ? String(brushSettingsOpen) : null" @click="selectTool(item.id)">
        <i :class="item.icon" aria-hidden="true"></i>
        {{ item.label }}
      </button>
      <div class="scratchpad-history">
        <button v-if="paperSize" type="button" class="scratchpad-tool" @click="fitPaper">
          <i class="el-icon-full-screen" aria-hidden="true"></i> 适应卡片
        </button>
        <button type="button" class="scratchpad-tool" :disabled="!canUndo" @click="undo">
          <i class="el-icon-refresh-left" aria-hidden="true"></i> 撤销
        </button>
        <button type="button" class="scratchpad-tool" :disabled="!items.length" @click="clear">
          <i class="el-icon-delete" aria-hidden="true"></i> 清空
        </button>
      </div>
    </div>

    <div v-if="brushSettingsOpen" class="scratchpad-brush">
      <div class="scratchpad-colors" role="group" aria-label="画笔颜色">
        <button v-for="color in colors" :key="color.label" type="button" class="scratchpad-swatch"
          :style="{ '--swatch': color.value || 'var(--text)' }"
          :aria-label="color.label" :title="color.label" :aria-pressed="penColor === color.value"
          @click="penColor = color.value"></button>
      </div>
      <label class="scratchpad-width">
        粗细
        <input v-model.number="penWidth" type="range" min="1" max="12" aria-label="画笔粗细" />
        <span>{{ penWidth }}</span>
      </label>
    </div>

    <div v-if="tool === 'text' || tool === 'array'" class="scratchpad-options">
      <input v-if="tool === 'text'" ref="textInput" v-model="textValue" type="text" maxlength="60"
        aria-label="标注文字" placeholder="输入文字，再点画布" />
      <template v-else>
        <input ref="arrayInput" v-model="arrayValue" type="text" maxlength="96"
          aria-label="数组元素" placeholder="数组值用空格分隔，再点画布" />
        <small v-if="arrayValues.length > maxArrayLength">最多 {{ maxArrayLength }} 格</small>
      </template>
    </div>

    <div v-if="activeSheet" class="scratchpad-diagram-path">
      <button type="button" class="scratchpad-tool" @click="returnToParent">返回{{ activeSheet.parent ? '上一级' : '草稿板' }}</button>
      <span>{{ activeSheet.title }}</span>
    </div>
    <div v-if="tool === 'diagram'" class="scratchpad-options scratchpad-diagram-tools">
      <div v-if="diagrams.length" class="scratchpad-diagram-row">
        <label>
          <select aria-label="选择知识图" :value="selectedGraph ? selectedGraph.id : ''" @change="showDiagram($event.target.value)">
            <option value="">在画布上选择知识图</option>
            <option v-for="diagram in diagrams" :key="diagram.id" :value="diagram.id">{{ diagram.title }}</option>
          </select>
        </label>
        <label v-if="selectedGraph">
          <select aria-label="选择节点" :value="selectedNode ? selectedNode.id : ''" @change="selectDiagramNode(selectedGraph, $event.target.value)">
            <option v-for="node in selectedGraph.nodes" :key="node.id" :value="node.id">{{ node.label }}</option>
          </select>
        </label>
      </div>
      <template v-if="selectedNode">
        <div class="scratchpad-diagram-row">
          <input v-model="diagramLabel" maxlength="40" aria-label="节点名称" @keydown.enter.prevent="renameDiagramNode" />
          <button type="button" class="scratchpad-tool" :disabled="!diagramLabel.trim() || diagramLabel.trim() === selectedNode.label"
            @click="renameDiagramNode">改名</button>
        </div>
        <div class="scratchpad-diagram-row">
          <input v-model="branchLabel" maxlength="40" placeholder="新增分支的名称" aria-label="分支名称" @keydown.enter.prevent="addDiagramBranch" />
          <button type="button" class="scratchpad-tool" :disabled="!branchLabel.trim()" @click="addDiagramBranch">加分支</button>
        </div>
        <div v-if="connectableNodes.length" class="scratchpad-diagram-row">
          <select v-model="linkTarget" aria-label="连接到节点">
            <option value="">连接到已有节点</option>
            <option v-for="node in connectableNodes" :key="node.id" :value="node.id">{{ node.label }}</option>
          </select>
          <button type="button" class="scratchpad-tool" :disabled="!linkTarget" @click="connectDiagramNode">连线</button>
        </div>
        <div class="scratchpad-diagram-actions">
          <button type="button" class="scratchpad-tool" @click="openNodeSheet">打开子图</button>
          <button v-if="canSendDiagram" type="button" class="scratchpad-tool" @click="askDiagramHelp">请助教续画</button>
          <button type="button" class="scratchpad-tool" @click="resetDiagramSelection">新建起点</button>
        </div>
      </template>
      <input v-else v-model="diagramLabel" maxlength="40" aria-label="新知识点"
        placeholder="输入知识点，再点击画布放置起点" />
    </div>

    <div ref="viewport" class="scratchpad-viewport" :class="{ 'is-sized': displayedPaper }">
      <div ref="paper" class="scratchpad-paper" :class="{ 'is-sized': displayedPaper, 'is-resizing': resizingPaper }"
        @pointermove="previewPaperResize" @pointerup="finishPaperResize"
        @pointercancel="cancelPaperPointer" @lostpointercapture="cancelPaperPointer" @keydown.esc="escapePaperResize">
        <canvas ref="canvas" width="480" height="600" tabindex="0" aria-label="绘图画布" :style="canvasStyle"
          @pointerdown="startDrawing" @pointermove="moveDrawing" @pointerup="finishDrawing"
          @pointercancel="cancelDrawing" @lostpointercapture="cancelDrawing"
          @keydown.ctrl.z.prevent="undo" @keydown.meta.z.prevent="undo">
          当前浏览器无法显示画布。
        </canvas>
        <button v-for="edge in paperEdges" :key="edge.id" type="button" class="scratchpad-resize"
          :class="'resize-' + edge.id" :title="edge.title" :aria-label="edge.title"
          @pointerdown.stop="startPaperResize($event, edge.id)" @keydown="resizePaperWithKey($event, edge.id)" />
      </div>
    </div>
    <p v-if="!saved" class="scratchpad-error" role="status">当前浏览器无法保存草稿。</p>
    <p v-if="!sizeSaved" class="scratchpad-error" role="status">当前浏览器无法保存画布尺寸。</p>
    <p v-if="diagramError" class="scratchpad-error" role="alert">{{ diagramError }}</p>
  </section>
</template>

<script>
import { appearanceRuntime, readPreference, savePreference } from '@/common/appearance';
import { problemWorkspaceKey } from '@/common/learning';
import { matchesCanvasZoom } from '@/common/learningShortcuts';
import { registerDiagramDestination, withLearningWorkspaceWrite } from '@/common/diagramBoard';
import {
  DIAGRAM_NODE_WIDTH, DIAGRAM_NODE_HEIGHT, DIAGRAM_NODE_LIMIT, DIAGRAM_EDGE_LIMIT, diagramBounds, diagramId, diagramNodeAt,
  diagramNodeId, diagramPalette, diagramSnapshot, diagramUpdate, drawKnowledgeDiagram, layoutDiagram,
  resolveScratchpadItems, savedDiagram, scratchpadBottom, sheetItems,
} from '@/common/knowledgeDiagram';

const WIDTH = 480;
const HEIGHT = 600;
const MIN_SIZE = 96;
const MAX_SIZE = 1600;
const MAX_PIXELS = 5000000;
const MAX_ARRAY_LENGTH = 12;
const PAPER_EDGES = [
  { id: 'right', title: '调整画布宽度' },
  { id: 'bottom', title: '调整画布高度' },
  { id: 'corner', title: '调整画布宽高' },
];
const TOOLS = [
  { id: 'pen', label: '画笔', icon: 'el-icon-edit' },
  { id: 'eraser', label: '橡皮', icon: 'scratchpad-eraser-icon' },
  { id: 'box', label: '方框', icon: 'el-icon-crop' },
  { id: 'circle', label: '圆圈', icon: 'scratchpad-circle-icon' },
  { id: 'arrow', label: '箭头', icon: 'el-icon-right' },
  { id: 'text', label: '文字', icon: 'el-icon-tickets' },
  { id: 'array', label: '数组', icon: 'el-icon-s-grid' },
  { id: 'diagram', label: '知识图', icon: 'el-icon-share' },
];
const COLORS = [
  { label: '默认笔色', value: null },
  { label: '蓝色', value: '#2577bc' },
  { label: '红色', value: '#cf414e' },
  { label: '绿色', value: '#248452' },
  { label: '橙色', value: '#c66c24' },
  { label: '紫色', value: '#8056ba' },
];

function isFreehand(kind) {
  return kind === 'pen' || kind === 'eraser';
}

function clamp(value, min, max) { return Math.max(min, Math.min(max, value)); }

function validSize(size) {
  return size && [size.width, size.height].every(value => Number.isInteger(value) && value > 0 && value <= MAX_SIZE);
}

function resizedPaper(paper, edge, dx, dy) {
  return {
    ...paper,
    width: edge === 'bottom' || !dx ? paper.width : clamp(Math.round(paper.width + dx / paper.zoom), MIN_SIZE, MAX_SIZE),
    height: edge === 'right' || !dy ? paper.height : clamp(Math.round(paper.height + dy / paper.zoom), MIN_SIZE, MAX_SIZE),
  };
}

function cellWidth(count, width = WIDTH) {
  return Math.min(40, (width - 16) / count);
}

function drawArray(ctx, item) {
  const { x, y, values } = item;
  const width = item.cellWidth || cellWidth(values.length);
  ctx.save();
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.font = '18px Consolas, monospace';
  values.forEach((value, index) => {
    const left = x + index * width;
    ctx.strokeRect(left, y, width, 35);
    ctx.fillText(value, left + width / 2, y + 18, width - 5);
  });
  ctx.globalAlpha = 0.65;
  ctx.font = '15px Consolas, monospace';
  values.forEach((_, index) => ctx.fillText(String(index), x + (index + 0.5) * width, y + 47));
  ctx.restore();
}

function drawItem(ctx, item) {
  if (item.kind === 'array') {
    drawArray(ctx, item);
    return;
  }
  if (item.kind === 'text') {
    ctx.font = '22px sans-serif';
    ctx.textBaseline = 'top';
    ctx.fillText(item.text, item.x, item.y, item.maxWidth || WIDTH - item.x - 4);
    return;
  }

  const { points } = item;
  const first = points[0];
  if (isFreehand(item.kind)) {
    ctx.save();
    if (item.kind === 'eraser') {
      ctx.globalCompositeOperation = 'destination-out';
      ctx.strokeStyle = ctx.fillStyle = '#000';
      ctx.lineWidth = 24;
    } else {
      if (item.color) ctx.strokeStyle = ctx.fillStyle = item.color;
      if (item.width) ctx.lineWidth = item.width;
    }
    ctx.beginPath();
    if (points.length === 1) {
      ctx.arc(first.x, first.y, ctx.lineWidth / 2, 0, Math.PI * 2);
      ctx.fill();
    } else {
      ctx.moveTo(first.x, first.y);
      for (const point of points) ctx.lineTo(point.x, point.y);
      ctx.stroke();
    }
    ctx.restore();
    return;
  }

  const last = points[points.length - 1];
  const dx = last.x - first.x;
  const dy = last.y - first.y;
  if (item.kind === 'box') {
    ctx.strokeRect(first.x, first.y, dx, dy);
    return;
  }
  if (item.kind === 'circle') {
    ctx.beginPath();
    ctx.arc(first.x, first.y, Math.hypot(dx, dy), 0, Math.PI * 2);
    ctx.stroke();
    return;
  }

  const angle = Math.atan2(dy, dx);
  const head = Math.min(15, Math.hypot(dx, dy) * 0.5);
  ctx.beginPath();
  ctx.moveTo(first.x, first.y);
  ctx.lineTo(last.x, last.y);
  ctx.moveTo(last.x - head * Math.cos(angle - Math.PI / 6), last.y - head * Math.sin(angle - Math.PI / 6));
  ctx.lineTo(last.x, last.y);
  ctx.lineTo(last.x - head * Math.cos(angle + Math.PI / 6), last.y - head * Math.sin(angle + Math.PI / 6));
  ctx.stroke();
}

export default {
  name: 'ProblemScratchpad',
  props: { active: { type: Boolean, default: true } },
  data: () => ({
    tools: TOOLS,
    colors: COLORS,
    maxArrayLength: MAX_ARRAY_LENGTH,
    tool: 'pen',
    penClicked: false,
    brushSettingsOpen: false,
    penColor: null,
    penWidth: 3,
    items: [],
    cleared: null,
    textValue: '',
    arrayValue: '',
    saved: true,
    paperSize: null,
    paperPreview: null,
    resizingPaper: false,
    paperEdges: PAPER_EDGES,
    sizeSaved: true,
    sheet: null,
    diagramSelection: null,
    diagramLabel: '',
    branchLabel: '',
    linkTarget: '',
    diagramError: '',
  }),
  computed: {
    storageKey() {
      const { isAuthenticated, userInfo } = this.$store.getters;
      return 'sketch:' + problemWorkspaceKey(isAuthenticated && userInfo ? userInfo.uid : null, this.$route);
    },
    dark() { return appearanceRuntime.dark; },
    canUndo() { return this.items.length > 0 || this.cleared !== null; },
    arrayValues() { return this.arrayValue.split(/[\s,，]+/).filter(Boolean); },
    scene() { return resolveScratchpadItems(this.items); },
    diagrams() { return this.scene.filter(item => item.kind === 'diagram'); },
    currentItems() { return sheetItems(this.scene, this.sheet); },
    activeSheet() { return this.diagrams.find(graph => graph.id === this.sheet); },
    selectedGraph() { return this.diagramSelection && this.diagrams.find(graph => graph.id === this.diagramSelection.graph); },
    selectedNode() { return this.selectedGraph && this.selectedGraph.nodes.find(node => node.id === this.diagramSelection.node); },
    connectableNodes() {
      if (!this.selectedNode) return [];
      const linked = new Set(this.selectedGraph.edges.filter(edge => edge.from === this.selectedNode.id).map(edge => edge.to));
      return this.selectedGraph.nodes.filter(node => node.id !== this.selectedNode.id && !linked.has(node.id));
    },
    canSendDiagram() { return this.$store.getters.isAuthenticated && !this.$route.params.contestID; },
    displayedPaper() {
      const chosen = this.paperPreview || this.paperSize;
      const diagrams = this.currentItems.filter(item => item.kind === 'diagram');
      if (!diagrams.length) return chosen;
      const paper = chosen || { width: WIDTH, height: HEIGHT, scale: 1, zoom: 1 };
      const bounds = diagramBounds(diagrams.flatMap(graph => graph.nodes));
      const scale = Math.min(paper.scale, MAX_SIZE / Math.max(bounds.width, bounds.height));
      return { ...paper, scale, width: Math.ceil(Math.max(paper.width, bounds.width * scale)),
        height: Math.ceil(Math.max(paper.height, bounds.height * scale)) };
    },
    canvasStyle() {
      const paper = this.displayedPaper;
      return paper && { width: Math.round(paper.width * paper.zoom) + 'px', height: Math.round(paper.height * paper.zoom) + 'px' };
    },
  },
  watch: {
    storageKey: { immediate: true, handler(key) { this.load(key); } },
    dark() { this.requestPaint(); },
  },
  mounted() {
    if (window.ResizeObserver) {
      this.resizeObserver = new ResizeObserver(this.requestPaint);
      this.resizeObserver.observe(this.$refs.canvas);
    }
    this.unregisterDiagramBoard = registerDiagramDestination({
      key: () => this.storageKey,
      available: () => this.canSendDiagram && this.active,
      apply: (diagram, target, runId, current) => this.applyAssistantDiagram(diagram, target, runId, current),
    });
    this.$root.$on('hoj:scratchpad-changed', this.otherScratchpadChanged);
    window.addEventListener('storage', this.storageChanged);
    this.$refs.viewport.addEventListener('wheel', this.zoomPaper, { passive: false });
    window.addEventListener('pagehide', this.flushPaperSave);
    this.requestPaint();
  },
  beforeDestroy() {
    this.unregisterDiagramBoard();
    this.$root.$off('hoj:scratchpad-changed', this.otherScratchpadChanged);
    window.removeEventListener('storage', this.storageChanged);
    if (this.resizeObserver) this.resizeObserver.disconnect();
    cancelAnimationFrame(this.paintFrame);
    this.cancelPaperResize();
    this.stopStroke();
    this.$refs.viewport.removeEventListener('wheel', this.zoomPaper);
    window.removeEventListener('pagehide', this.flushPaperSave);
    this.flushPaperSave();
  },
  methods: {
    load(key) {
      this.flushPaperSave();
      this.cancelPaperResize();
      this.stopStroke();
      const stored = readPreference(key, []);
      this.items = Array.isArray(stored) ? stored : [];
      this.loadedKey = key;
      this.cleared = null;
      this.sheet = null;
      this.resetDiagramSelection();
      this.textValue = '';
      this.arrayValue = '';
      this.saved = true;
      const size = readPreference('paper:' + key, null);
      this.paperSize = validSize(size) && Number.isFinite(size.scale) && size.scale > 0
        ? { ...size, zoom: Number.isFinite(size.zoom) ? clamp(size.zoom, 0.3, 3) : 1 } : null;
      this.sizeSaved = true;
      this.requestPaint();
    },
    async writeItems(change, authorized = () => true) {
      const key = this.loadedKey;
      try {
        return await withLearningWorkspaceWrite(key, () => {
          if (key !== this.loadedKey || key !== this.storageKey || !authorized()) throw new Error('草稿板或助教状态已变化。');
          const stored = readPreference(key, []);
          const previous = Array.isArray(stored) ? stored : [];
          const next = change(previous);
          if (next === previous) return true;
          this.saved = savePreference(key, next);
          if (!this.saved) throw new Error('浏览器保存失败，草稿板保留原内容。');
          this.diagramError = '';
          this.updateItems(next);
          this.$root.$emit('hoj:scratchpad-changed', key, next, this);
          return true;
        });
      } catch (error) {
        this.diagramError = error.message || '草稿板保存失败，请重试。';
        return false;
      }
    },
    updateItems(items) {
      this.items = items;
      if (this.sheet && !this.activeSheet) this.sheet = null;
      if (!this.selectedNode) this.resetDiagramSelection();
      this.requestPaint();
    },
    otherScratchpadChanged(key, items, sender) {
      if (key !== this.loadedKey || sender === this) return;
      this.cleared = null;
      this.updateItems(items);
    },
    storageChanged(event) {
      if (event.key !== 'cdutetc:' + this.loadedKey) return;
      const items = readPreference(this.loadedKey, []);
      this.otherScratchpadChanged(this.loadedKey, Array.isArray(items) ? items : []);
    },
    appendDrawing(item) {
      const stored = this.sheet ? { ...item, sheet: this.sheet } : item;
      return this.writeItems(items => [...items, stored]);
    },
    resetDiagramSelection() {
      this.diagramSelection = null;
      this.diagramLabel = '';
      this.branchLabel = '';
      this.linkTarget = '';
      this.requestPaint();
    },
    selectDiagramNode(graph, id) {
      const node = graph.nodes.find(item => item.id === id);
      if (!node) return;
      this.diagramSelection = { graph: graph.id, node: node.id };
      this.diagramLabel = node.label;
      this.branchLabel = '';
      this.linkTarget = '';
      this.diagramError = '';
      this.requestPaint();
    },
    showDiagram(id, anchor) {
      const graph = this.diagrams.find(item => item.id === id);
      this.stopStroke();
      if (!graph) {
        this.resetDiagramSelection();
        return;
      }
      this.sheet = graph.parent || graph.separate ? graph.id : null;
      this.tool = 'diagram';
      this.selectDiagramNode(graph, anchor || graph.nodes[0].id);
      this.$nextTick(this.requestPaint);
    },
    returnToParent() {
      const parent = this.activeSheet && this.activeSheet.parent;
      this.sheet = null;
      if (parent) this.showDiagram(parent.diagram, parent.node);
      else this.resetDiagramSelection();
      this.$nextTick(this.requestPaint);
    },
    async selectDiagramAt(point, width, height) {
      this.diagramError = '';
      for (const graph of this.currentItems.filter(item => item.kind === 'diagram').reverse()) {
        const node = diagramNodeAt(graph, point);
        if (node) {
          this.selectDiagramNode(graph, node.id);
          return;
        }
      }
      const label = this.diagramLabel.trim();
      if (this.selectedNode || !label) return;
      const root = { id: diagramNodeId(), label,
        x: Math.max(4, Math.min(point.x, width - DIAGRAM_NODE_WIDTH - 4)),
        y: Math.max(4, Math.min(point.y, height - DIAGRAM_NODE_HEIGHT - 4)) };
      const parent = this.activeSheet ? { diagram: this.activeSheet.id, node: this.activeSheet.nodes[0].id } : null;
      const graph = savedDiagram({ id: diagramId(), title: label, revision: 1, edges: [] }, [root], parent);
      if (await this.writeItems(items => [...items, graph])) this.showDiagram(graph.id);
    },
    currentGraph(items, expected) {
      const graph = resolveScratchpadItems(items).find(item => item.kind === 'diagram' && item.id === expected.id);
      if (!graph || graph.revision !== expected.revision || graph.mark !== expected.mark)
        throw new Error('知识图已经改过，请选中当前节点后重试。');
      return graph;
    },
    diagramFits(nodes) {
      const limit = MAX_SIZE / (this.paperSize ? this.paperSize.scale : 1);
      const { width, height } = diagramBounds(nodes);
      return width <= limit && height <= limit;
    },
    placeDiagram(graph, scene, added = null) {
      const bottom = scratchpadBottom(scene);
      const maxWidth = Math.max(220, Math.min(660, Math.floor(MAX_SIZE / (this.paperSize ? this.paperSize.scale : 1))));
      return layoutDiagram(graph.nodes, graph.edges, maxWidth, Math.max(18, bottom + 26), added);
    },
    async renameDiagramNode() {
      const graph = this.selectedGraph, node = this.selectedNode, label = this.diagramLabel.trim();
      if (!node || !label || label === node.label) return;
      this.diagramError = '';
      await this.writeItems(items => {
        const current = this.currentGraph(items, graph);
        return [...items, diagramUpdate(current, [], [], { id: node.id, label })];
      });
    },
    async addDiagramBranch() {
      const graph = this.selectedGraph, node = this.selectedNode, label = this.branchLabel.trim();
      if (!node || !label) return;
      this.diagramError = '';
      const newNode = { id: diagramNodeId(), label };
      const link = { from: node.id, to: newNode.id, label: '' };
      const saved = await this.writeItems(items => {
        const current = this.currentGraph(items, graph);
        if (current.nodes.length === DIAGRAM_NODE_LIMIT || current.edges.length === DIAGRAM_EDGE_LIMIT)
          throw new Error('这张图已经排满，请打开子图继续。');
        const scene = sheetItems(resolveScratchpadItems(items), this.sheet);
        const nodes = this.placeDiagram({ nodes: [...current.nodes, newNode], edges: [...current.edges, link] }, scene, new Set([newNode.id]));
        if (!this.diagramFits(nodes)) throw new Error('当前画布空间不足，请打开子图继续。');
        return [...items, diagramUpdate(current, nodes, [link])];
      });
      if (saved) this.branchLabel = '';
    },
    async connectDiagramNode() {
      const graph = this.selectedGraph, node = this.selectedNode, link = this.linkTarget;
      if (!node || !this.connectableNodes.some(item => item.id === link)) return;
      this.diagramError = '';
      const saved = await this.writeItems(items => {
        const current = this.currentGraph(items, graph);
        if (current.edges.length === DIAGRAM_EDGE_LIMIT) throw new Error('这张图已经排满，请打开子图继续。');
        return [...items, diagramUpdate(current, [], [{ from: node.id, to: link, label: '' }])];
      });
      if (saved) this.linkTarget = '';
    },
    async openNodeSheet() {
      const graph = this.selectedGraph, node = this.selectedNode;
      if (!node) return;
      this.diagramError = '';
      let child;
      const saved = await this.writeItems(items => {
        this.currentGraph(items, graph);
        child = resolveScratchpadItems(items).reverse()
          .find(item => item.parent && item.parent.diagram === graph.id && item.parent.node === node.id);
        if (child) return items;
        const subgraph = { id: diagramId(), title: node.label + '子图', revision: 1, edges: [] };
        child = savedDiagram(subgraph, [{ id: diagramNodeId(), label: node.label, x: 18, y: 18 }],
          { diagram: graph.id, node: node.id });
        return [...items, child];
      });
      if (saved && child) this.showDiagram(child.id);
    },
    askDiagramHelp() {
      if (!this.canSendDiagram || !this.selectedNode) return;
      this.$root.$emit('hoj:extend-knowledge-diagram', {
        key: this.storageKey,
        mark: this.selectedGraph.mark,
        graph: diagramSnapshot(this.selectedGraph, this.selectedNode.id),
      });
    },
    async applyAssistantDiagram(diagram, target, runId, current) {
      let appliedId = diagram.id;
      let message = '已加入草稿板。';
      this.diagramError = '';
      const saved = await this.writeItems(items => {
        const handled = items.find(item => item.mark === runId);
        if (handled) {
          appliedId = handled.id;
          message = '这张图已保存。';
          return items;
        }
        const scene = resolveScratchpadItems(items);
        if (target) {
          if (target.key !== this.storageKey || target.graph.id !== diagram.id || target.graph.revision > diagram.baseRevision)
            throw new Error('这次续画的目标已变化，请重新选择。');
          const graph = this.currentGraph(items, { ...target.graph, mark: target.mark });
          const oldNodes = new Set(graph.nodes.map(node => node.id));
          const added = new Set(diagram.nodes.filter(node => !oldNodes.has(node.id)).map(node => node.id));
          const previous = diagram.nodes.filter(node => oldNodes.has(node.id));
          const edges = diagram.edges.filter(edge => added.has(edge.to));
          const oldEdges = diagram.edges.filter(edge => !added.has(edge.to));
          if (!added.size || previous.length !== graph.nodes.length
            || previous.some((node, i) => node.id !== graph.nodes[i].id || node.label !== graph.nodes[i].label)
            || JSON.stringify(oldEdges) !== JSON.stringify(graph.edges))
            throw new Error('这次续画与草稿板内容不一致，请重新生成。');
          const sheet = graph.parent || graph.separate ? graph.id : null;
          const placed = this.placeDiagram(diagram, sheetItems(scene, sheet), added);
          if (this.diagramFits(placed)) {
            message = '已把新分支加入原图。';
            return [...items, diagramUpdate(graph, placed, edges, null, runId)];
          }
          const anchor = graph.nodes.find(node => node.id === (target.graph.anchorId || diagram.anchorId));
          const newNodes = diagram.nodes.filter(node => added.has(node.id));
          const section = { id: diagramId(), revision: 1, title: newNodes[0].label + '子图',
            nodes: [{ id: anchor.id, label: anchor.label }, ...newNodes], edges };
          const child = savedDiagram(section, this.placeDiagram(section, []), { diagram: graph.id, node: anchor.id }, runId);
          appliedId = child.id;
          message = '当前画布空间不足，新分支已放入节点的子图。';
          return [...items, child];
        }
        if (scene.some(item => item.kind === 'diagram' && item.id === diagram.id))
          throw new Error('草稿板已有这张图，请选中原图继续扩展。');
        const placed = this.placeDiagram(diagram, sheetItems(scene, null));
        if (this.diagramFits(placed)) return [...items, savedDiagram(diagram, placed, null, runId)];
        const separate = savedDiagram(diagram, this.placeDiagram(diagram, []), null, runId);
        message = '当前画布空间不足，已在草稿板中打开单独的图。';
        return [...items, { ...separate, separate: true }];
      }, () => this.canSendDiagram && current() && !this._isBeingDestroyed && !this._isDestroyed);
      if (!saved) throw new Error(this.diagramError);
      this.showDiagram(appliedId, diagram.anchorId);
      return message;
    },
    persistPaper() {
      clearTimeout(this.paperSaveTimer);
      this.paperSaveTimer = 0;
      this.sizeSaved = savePreference('paper:' + this.loadedKey, this.paperSize);
    },
    flushPaperSave() {
      if (this.paperSaveTimer) this.persistPaper();
    },
    fitPaper() {
      this.cancelPaperResize();
      this.stopStroke();
      this.paperSize = null;
      this.persistPaper();
      this.$nextTick(this.requestPaint);
    },
    basePaper() {
      if (this.displayedPaper) return this.displayedPaper;
      const paper = this.measurePaper();
      return { ...paper, zoom: 1 };
    },
    startPaperResize(event, edge) {
      if (event.button !== 0 || !event.isPrimary || this.paperPointer || this.stroke) return;
      const paper = this.basePaper();
      if (!paper.scale) return;
      event.preventDefault();
      const handle = event.currentTarget;
      this.paperPointer = { id: event.pointerId, handle, edge, paper, x: event.clientX, y: event.clientY };
      this.resizingPaper = true;
      handle.focus({ preventScroll: true });
      handle.setPointerCapture(event.pointerId);
    },
    previewPaperResize(event) {
      const pointer = this.paperPointer;
      if (!pointer || pointer.id !== event.pointerId) return;
      pointer.dx = event.clientX - pointer.x;
      pointer.dy = event.clientY - pointer.y;
      if (this.paperFrame) return;
      this.paperFrame = requestAnimationFrame(() => {
        this.paperFrame = 0;
        this.paperPreview = resizedPaper(pointer.paper, pointer.edge, pointer.dx, pointer.dy);
      });
    },
    finishPaperResize(event) {
      const pointer = this.paperPointer;
      if (!pointer || pointer.id !== event.pointerId) return;
      const next = resizedPaper(pointer.paper, pointer.edge, event.clientX - pointer.x, event.clientY - pointer.y);
      this.cancelPaperResize();
      if (next.width !== pointer.paper.width || next.height !== pointer.paper.height) {
        this.paperSize = next;
        this.persistPaper();
      }
      this.$nextTick(this.requestPaint);
    },
    cancelPaperPointer(event) {
      const pointer = this.paperPointer;
      if (pointer && pointer.id === event.pointerId && pointer.handle === event.target) {
        this.cancelPaperResize();
        this.$nextTick(this.requestPaint);
      }
    },
    escapePaperResize(event) {
      if (!this.paperPointer) return;
      event.stopPropagation();
      this.cancelPaperResize();
      this.$nextTick(this.requestPaint);
    },
    cancelPaperResize() {
      const pointer = this.paperPointer;
      this.paperPointer = null;
      cancelAnimationFrame(this.paperFrame);
      this.paperFrame = 0;
      this.paperPreview = null;
      this.resizingPaper = false;
      if (pointer && pointer.handle.hasPointerCapture(pointer.id)) pointer.handle.releasePointerCapture(pointer.id);
    },
    resizePaperWithKey(event, edge) {
      if (this.paperPointer || this.stroke) return;
      const dx = edge === 'bottom' ? 0 : event.key === 'ArrowRight' ? 16 : event.key === 'ArrowLeft' ? -16 : 0;
      const dy = edge === 'right' ? 0 : event.key === 'ArrowDown' ? 16 : event.key === 'ArrowUp' ? -16 : 0;
      if (!dx && !dy) return;
      const paper = this.basePaper();
      if (!paper.scale) return;
      event.preventDefault();
      this.paperSize = resizedPaper(paper, edge, dx, dy);
      this.persistPaper();
      this.$nextTick(this.requestPaint);
    },
    zoomPaper(event) {
      if (!event.cancelable || !matchesCanvasZoom(event) || !this.$refs.paper.contains(event.target)) return;
      event.preventDefault();
      if (this.stroke || this.paperPointer) return;
      const paper = this.basePaper();
      const delta = (event.deltaY || event.deltaX) * (event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? 400 : 1);
      if (!paper.scale || !delta) return;
      const zoom = Math.round(clamp(paper.zoom * Math.exp(-delta / 650), 0.3, 3) * 1000) / 1000;
      if (zoom === paper.zoom) return;
      const canvas = this.$refs.canvas;
      const bounds = canvas.getBoundingClientRect();
      const x = event.clientX;
      const y = event.clientY;
      const anchorX = (x - bounds.left) / bounds.width;
      const anchorY = (y - bounds.top) / bounds.height;
      const next = { ...paper, zoom };
      this.paperSize = next;
      clearTimeout(this.paperSaveTimer);
      this.paperSaveTimer = window.setTimeout(this.persistPaper, 180);
      this.$nextTick(() => {
        if (this.paperSize !== next || !this.$refs.viewport) return;
        const rect = canvas.getBoundingClientRect();
        const viewport = this.$refs.viewport;
        viewport.scrollLeft += rect.left + rect.width * anchorX - x;
        const deltaY = rect.top + rect.height * anchorY - y;
        const previous = viewport.scrollTop;
        viewport.scrollTop += deltaY;
        const body = viewport.closest('.workspace-card-body');
        if (body) body.scrollTop += deltaY - (viewport.scrollTop - previous);
        this.requestPaint();
      });
    },
    selectTool(id) {
      this.stopStroke();
      const isPen = id === 'pen';
      this.brushSettingsOpen = isPen && this.penClicked && !this.brushSettingsOpen;
      this.penClicked = isPen;
      this.tool = id;
      this.requestPaint();
      if (id !== 'text' && id !== 'array') return;
      this.$nextTick(() => {
        const input = id === 'text' ? this.$refs.textInput : this.$refs.arrayInput;
        if (input) input.focus();
      });
    },
    measurePaper() {
      const { clientWidth: width, clientHeight: height } = this.$refs.canvas;
      const paper = this.displayedPaper;
      const scale = paper ? paper.scale * paper.zoom : Math.min(width / WIDTH, height / HEIGHT);
      return { width, height, scale };
    },
    point(event, paper = this.measurePaper()) {
      const bounds = this.$refs.canvas.getBoundingClientRect();
      return {
        x: Math.max(0, Math.min(1, (event.clientX - bounds.left) / bounds.width)) * paper.width / paper.scale,
        y: Math.max(0, Math.min(1, (event.clientY - bounds.top) / bounds.height)) * paper.height / paper.scale,
      };
    },
    startDrawing(event) {
      if (event.button !== 0 || !event.isPrimary || this.stroke || this.paperPointer) return;
      event.preventDefault();
      const canvas = this.$refs.canvas;
      const paper = this.measurePaper();
      if (!paper.scale) return;
      const point = this.point(event, paper);
      const width = paper.width / paper.scale;
      const height = paper.height / paper.scale;
      canvas.focus({ preventScroll: true });
      if (this.tool === 'diagram') {
        this.selectDiagramAt(point, width, height);
        return;
      }
      if (this.tool === 'text') {
        const text = this.textValue.trim();
        if (!text) {
          this.$refs.textInput.focus();
          return;
        }
        const x = Math.max(0, Math.min(point.x, width - 52));
        this.appendDrawing({ kind: 'text', text, x, y: Math.max(0, Math.min(point.y, height - 26)), maxWidth: width - x - 4 });
        return;
      }
      if (this.tool === 'array') {
        const values = this.arrayValues.length ? this.arrayValues : Array(6).fill('');
        if (values.length > MAX_ARRAY_LENGTH) {
          this.$refs.arrayInput.focus();
          return;
        }
        const size = cellWidth(values.length, width);
        this.appendDrawing({
          kind: 'array', values,
          cellWidth: size,
          x: Math.max(4, Math.min(point.x, width - size * values.length - 4)),
          y: Math.max(0, Math.min(point.y, height - 57)),
        });
        return;
      }

      const points = isFreehand(this.tool) ? [point] : [point, point];
      const item = { kind: this.tool, points };
      if (this.tool === 'pen') {
        item.color = this.penColor;
        item.width = this.penWidth;
      }
      this.stroke = { id: event.pointerId, key: this.loadedKey, item };
      canvas.setPointerCapture(event.pointerId);
      this.requestPaint();
    },
    moveDrawing(event) {
      if (!this.stroke || this.stroke.id !== event.pointerId) return;
      const { kind, points } = this.stroke.item;
      const next = this.point(event);
      if (isFreehand(kind)) {
        const last = points[points.length - 1];
        if (Math.hypot(next.x - last.x, next.y - last.y) < 1.5) return;
        points.push(next);
      } else {
        points[1] = next;
      }
      this.requestPaint();
    },
    finishDrawing(event) {
      if (!this.stroke || this.stroke.id !== event.pointerId) return;
      this.moveDrawing(event);
      const { key, item } = this.stroke;
      this.stopStroke();
      const [start, end] = item.points;
      if (key === this.storageKey && (isFreehand(item.kind) || Math.hypot(end.x - start.x, end.y - start.y) >= 3)) {
        this.appendDrawing(item);
      } else {
        this.requestPaint();
      }
    },
    stopStroke() {
      const stroke = this.stroke;
      this.stroke = null;
      const canvas = this.$refs.canvas;
      if (stroke && canvas && canvas.hasPointerCapture(stroke.id)) canvas.releasePointerCapture(stroke.id);
    },
    cancelDrawing(event) {
      if (!this.stroke || this.stroke.id !== event.pointerId) return;
      this.stopStroke();
      this.requestPaint();
    },
    async undo() {
      if (!this.canUndo) return;
      this.stopStroke();
      this.diagramError = '';
      let restored = false;
      const saved = await this.writeItems(items => {
        if (items.length) return items.slice(0, -1);
        restored = this.cleared !== null;
        return restored ? this.cleared : items;
      });
      if (saved && restored) this.cleared = null;
    },
    async clear() {
      if (!this.items.length) return;
      this.stopStroke();
      this.diagramError = '';
      let cleared;
      const saved = await this.writeItems(items => {
        cleared = items;
        return [];
      });
      if (saved) this.cleared = cleared;
    },
    requestPaint() {
      if (!this.$refs.canvas || this.paintFrame) return;
      this.paintFrame = requestAnimationFrame(() => {
        this.paintFrame = 0;
        this.paint();
      });
    },
    paint() {
      const canvas = this.$refs.canvas;
      const paper = this.measurePaper();
      if (!paper.width || !paper.height) return;
      const ratio = Math.min(window.devicePixelRatio || 1, Math.sqrt(MAX_PIXELS / (paper.width * paper.height)),
        4096 / Math.max(paper.width, paper.height));
      const width = Math.max(1, Math.round(paper.width * ratio));
      const height = Math.max(1, Math.round(paper.height * ratio));
      if (canvas.width !== width) canvas.width = width;
      if (canvas.height !== height) canvas.height = height;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, width, height);
      ctx.setTransform(width / paper.width * paper.scale, 0, 0, height / paper.height * paper.scale, 0, 0);
      ctx.lineWidth = 2.6;
      ctx.lineJoin = 'round';
      ctx.lineCap = 'round';
      ctx.fillStyle = ctx.strokeStyle = getComputedStyle(canvas).color;
      const palette = diagramPalette(canvas);
      this.currentItems.forEach(item => {
        if (item.kind === 'diagram') {
          const selected = this.tool === 'diagram' && this.selectedGraph === item && this.selectedNode ? this.selectedNode.id : null;
          drawKnowledgeDiagram(ctx, item, palette, selected);
        } else drawItem(ctx, item);
      });
      if (this.stroke) drawItem(ctx, this.stroke.item);
    },
  },
};
</script>

<style scoped>
.problem-scratchpad { display: grid; gap: 10px; min-width: 0; }
.scratchpad-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.scratchpad-history { display: flex; flex-wrap: wrap; gap: 6px; margin-inline-start: auto; }
.scratchpad-tool {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 30px;
  padding: 4px 7px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.scratchpad-tool:hover, .scratchpad-tool[aria-pressed="true"] { color: var(--accent); background: var(--soft); }
.scratchpad-tool[aria-pressed="true"] { border-color: var(--line); }
.scratchpad-tool:disabled { opacity: .45; cursor: default; }
.scratchpad-tool:focus-visible, .scratchpad-swatch:focus-visible, .scratchpad-resize:focus-visible, canvas:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}
.scratchpad-circle-icon, .scratchpad-eraser-icon {
  display: inline-block;
  box-sizing: border-box;
  width: 11px;
  height: 11px;
  border: 1px solid currentColor;
}
.scratchpad-circle-icon { border-radius: 50%; }
.scratchpad-eraser-icon { height: 8px; border-radius: 2px; transform: rotate(-35deg); }
.scratchpad-brush, .scratchpad-colors, .scratchpad-width {
  display: flex;
  align-items: center;
}
.scratchpad-brush { flex-wrap: wrap; gap: 8px 12px; }
.scratchpad-colors { gap: 4px; }
.scratchpad-swatch {
  width: 23px;
  height: 23px;
  padding: 3px;
  border: 1px solid transparent;
  border-radius: 50%;
  background: transparent;
  cursor: pointer;
}
.scratchpad-swatch::before { content: ''; display: block; height: 100%; border-radius: 50%; background: var(--swatch); }
.scratchpad-swatch:hover, .scratchpad-swatch[aria-pressed="true"] { border-color: var(--accent); }
.scratchpad-width { flex: 1 0 94px; gap: 5px; color: var(--muted); font-size: 12px; white-space: nowrap; }
.scratchpad-width input { flex: 1; min-width: 36px; width: 80px; margin: 0; accent-color: var(--accent); }
.scratchpad-width span { min-width: 2ch; text-align: right; font-variant-numeric: tabular-nums; }
.scratchpad-options { display: grid; gap: 4px; font-size: 12px; color: var(--muted); }
.scratchpad-options input, .scratchpad-options select {
  box-sizing: border-box;
  width: 100%;
  padding: 7px 9px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--surface);
  color: var(--text);
  font: inherit;
}
.scratchpad-diagram-row { display: flex; gap: 6px; align-items: center; }
.scratchpad-diagram-row input, .scratchpad-diagram-row select, .scratchpad-diagram-row label { flex: 1; min-width: 0; }
.scratchpad-diagram-row button { white-space: nowrap; }
.scratchpad-diagram-path, .scratchpad-diagram-actions { display: flex; flex-wrap: wrap; gap: 5px; align-items: center; }
.scratchpad-diagram-path { color: var(--muted); font-size: 12px; }
.scratchpad-viewport { min-width: 0; overflow: auto; overflow-anchor: none; }
.scratchpad-viewport.is-sized { max-height: min(68vh, 720px); }
.scratchpad-paper {
  position: relative;
  box-sizing: border-box;
  width: 100%;
  max-width: min(620px, max(280px, calc((100vh - 200px) * .8)));
  border: 1px solid var(--line);
  border-radius: 8px;
  background-color: var(--surface);
  background-image: radial-gradient(var(--line) 1px, transparent 1px);
  background-size: 15px 15px;
}
.scratchpad-paper.is-sized { width: max-content; max-width: none; }
.scratchpad-paper.is-resizing { border-color: var(--accent); }
.scratchpad-resize {
  position: absolute;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--muted);
  touch-action: none;
}
.scratchpad-resize:hover { background: var(--primary-soft); color: var(--accent); }
.resize-right { right: 0; top: 0; bottom: 20px; width: 8px; cursor: ew-resize; }
.resize-bottom { bottom: 0; left: 0; right: 20px; height: 8px; cursor: ns-resize; }
.resize-corner { bottom: 0; right: 0; width: 20px; height: 20px; cursor: nwse-resize; }
.resize-corner::before {
  content: '';
  position: absolute;
  inset: 6px 4px 4px 6px;
  border-right: 2px solid currentColor;
  border-bottom: 2px solid currentColor;
  border-radius: 0 0 2px;
}
canvas {
  display: block;
  width: 100%;
  height: auto;
  aspect-ratio: 4 / 5;
  border-radius: inherit;
  color: var(--text);
  cursor: crosshair;
  touch-action: none;
}
.scratchpad-error { margin: 0; color: #f56c6c; font-size: 12px; }
</style>
