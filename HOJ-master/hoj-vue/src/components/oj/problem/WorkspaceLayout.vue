<template>
  <section class="workspace" :class="{ 'with-question-navigation': !!($slots.navigation || $scopedSlots.navigation) }">
    <div class="workspace-toolbar">
      <div class="workspace-title-group">
        <strong>解题工作台</strong>
        <el-tooltip
          placement="bottom-start"
          :content="tileGrid ? '拖动标题移动卡片，拖动右下角调整宽高' : custom ? '当前宽度下，卡片按顺序排列' : '拖动卡片标题调整顺序，拖动分隔线调整宽度'"
        >
          <i class="el-icon-question workspace-tip-icon" aria-label="布局操作说明" />
        </el-tooltip>
      </div>
      <div class="workspace-actions">
        <el-button size="mini" :type="!custom && !learning ? 'primary' : 'default'" @click="preset(false)">简洁双栏</el-button>
        <el-button v-if="allowLearning" size="mini" :type="!custom && learning ? 'primary' : 'default'" @click="preset(true)">学习模式</el-button>
        <el-button v-if="customCards.length" size="mini" :type="custom ? 'primary' : 'default'" @click="useCustom">自定义布局</el-button>
        <el-popover v-if="custom" placement="bottom-end" trigger="click" :width="190">
          <div class="workspace-card-picker" role="group" aria-label="显示卡片">
            <el-checkbox v-for="card in availableCards" :key="card.id" :value="openTools.includes(card.id)"
              @change="setToolOpen(card.id, $event)">{{ card.title }}</el-checkbox>
          </div>
          <el-button slot="reference" size="mini">显示卡片 <i class="el-icon-arrow-down" /></el-button>
        </el-popover>
      </div>
    </div>
    <div ref="grid" class="workspace-grid"
      :class="{ 'match-panel-heights': !custom && matchPanelHeights && !expanded, 'custom-layout': custom, 'tile-grid': tileGrid }"
      :style="gridStyle" @pointermove="moveTilePointer" @pointerup="finishTilePointer"
      @pointercancel="cancelTilePointer" @lostpointercapture="cancelTilePointer">
      <template v-for="(panel, index) in visiblePanels">
        <section :key="panel" class="workspace-card" :data-layout-panel="panel"
          :class="{ expanded: expanded === panel, 'adjusting-tile': editingTile === panel }"
          :style="cardStyle(panel)" @dragover.prevent @drop.prevent="drop(panel)">
          <header class="workspace-card-heading" :draggable="!custom"
            @dragstart="startDrag($event, panel)" @dragend="dragging = ''" @pointerdown="startTilePointer($event, panel, false)">
            <strong :tabindex="tileGrid && !expanded ? 0 : null"
              :aria-label="tileGrid && !expanded ? titles[panel] + '，方向键移动卡片' : null"
              @keydown="editTileWithKey($event, panel, false)">
              <i class="el-icon-rank" aria-hidden="true" /> {{ titles[panel] }}
            </strong>
            <div>
              <template v-if="!custom">
                <button :disabled="index === 0" @click="move(panel, -1)" :aria-label="titles[panel] + '向前移动'" title="向前移动">‹</button>
                <button :disabled="index === visiblePanels.length - 1" @click="move(panel, 1)" :aria-label="titles[panel] + '向后移动'" title="向后移动">›</button>
              </template>
              <button @click="expand(panel)" :aria-label="expanded === panel ? '恢复卡片' : '展开卡片'" :title="expanded === panel ? '恢复卡片' : '展开卡片'">⛶</button>
              <button v-if="custom && openTools.includes(panel)" @click="setToolOpen(panel, false)"
                :aria-label="'关闭' + titles[panel]" :title="'关闭' + titles[panel]">×</button>
            </div>
          </header>
          <div class="workspace-card-body" :data-panel="panel"
            :style="{ height: !custom && heights[panel] ? heights[panel] + 'px' : null }">
            <slot :name="panel" :tiled="tileGrid || expanded === panel" />
          </div>
          <button v-if="tileGrid && !expanded" type="button" class="workspace-size-handle"
            :aria-label="titles[panel] + '，方向键调整宽高'" title="调整宽高"
            @pointerdown="startTilePointer($event, panel, true)" @keydown="editTileWithKey($event, panel, true)" />
        </section>
        <div v-if="!custom && index < visiblePanels.length - 1" :key="panel + '-split'" class="workspace-split"
          role="separator" tabindex="0" aria-orientation="vertical" aria-label="调整卡片宽度"
          :aria-valuenow="Math.round(weights[panel])" aria-valuemin="16" aria-valuemax="80"
          @pointerdown="startResize($event, index)" @keydown.left.prevent="nudge(index, -2)" @keydown.right.prevent="nudge(index, 2)"><span /></div>
      </template>
    </div>
    <slot name="navigation" />
    <p v-if="!saved" class="muted">浏览器无法保存布局，当前调整仍可使用。</p>
  </section>
</template>
<script>
import { appearanceRuntime, readPreference, savePreference } from '@/common/appearance';
import { columns, gap, restoreTiles, shiftTile, moveTile, reopenTile } from './workspaceTiles';

const defaults = () => ({ order: ['statement', 'editor', 'learning'], learning: false, weights: { statement: 50, editor: 50, learning: 28 }, heights: {} });
const arrowSteps = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
const minGridWidth = 940;
export default {
  props: {
    editorTitle: { type: String, default: '编程与自测' },
    statementTitle: { type: String, default: '题目与提交记录' },
    learningTitle: { type: String, default: '学习记录' },
    allowLearning: { type: Boolean, default: true },
    customCards: { type: Array, default: () => [] },
    matchPanelHeights: Boolean,
    preferenceKey: { type: String, default: 'workspace-v1' },
  },
  data() {
    const state = defaults();
    const stored = readPreference(this.preferenceKey, {});
    if (Array.isArray(stored.order) && stored.order.length === 3 && new Set(stored.order).size === 3 && stored.order.every(id => state.order.includes(id))) state.order = stored.order;
    state.learning = this.allowLearning && stored.learning === true;
    Object.keys(state.weights).forEach(id => {
      const width = stored.weights && stored.weights[id];
      if (typeof width === 'number' && width >= 16 && width <= 80) state.weights[id] = width;
      const height = stored.heights && stored.heights[id];
      if (typeof height === 'number' && height >= 250 && height <= 2000) state.heights[id] = height;
    });
    const layout = stored.customLayout || {};
    const openTools = Array.isArray(layout.openTools)
      ? this.customCards.map(card => card.id).filter(id => layout.openTools.includes(id))
      : this.customCards.filter(card => !card.initiallyHidden).map(card => card.id);
    const custom = this.customCards.length > 0 && stored.custom === true;
    const tiles = restoreTiles(this.customCards, layout.tiles, openTools);
    return { ...state, dragging: '', expanded: '', saved: true, custom, openTools, tiles,
      gridWidth: 0, editingTile: '', previewTile: null };
  },
  computed: {
    availableCards() { return this.customCards.filter(card => card.available !== false); },
    titles() {
      const titles = { statement: this.statementTitle, editor: this.editorTitle, learning: this.learningTitle };
      for (const card of this.customCards) titles[card.id] = card.title;
      return titles;
    },
    visiblePanels() {
      if (!this.custom) return this.order.filter(id => id !== 'learning' || this.allowLearning && this.learning);
      const tools = this.availableCards.filter(card => this.openTools.includes(card.id)).map(card => card.id);
      return ['statement', 'editor', ...tools].sort((a, b) => this.tiles[a].y - this.tiles[b].y || this.tiles[a].x - this.tiles[b].x);
    },
    tileGrid() { return this.custom && this.gridWidth >= minGridWidth; },
    tileStep() { return (this.gridWidth + gap) / columns; },
    gridStyle() {
      if (!this.tileGrid) return null;
      return { gridTemplateColumns: 'repeat(' + columns + ', minmax(0, 1fr))',
        gridAutoRows: (this.tileStep - gap) + 'px', gap: gap + 'px' };
    },
  },
  watch: {
    customCards() {
      this.cancelTileEdit();
      this.tiles = restoreTiles(this.customCards, this.tiles, this.openTools);
      if (!this.visiblePanels.includes(this.expanded)) this.expanded = '';
      this.$nextTick(this.observe);
    },
  },
  mounted() { this.observe(); window.addEventListener('keydown', this.escape); },
  beforeDestroy() { if (this.observer) this.observer.disconnect(); this.stopResize(); this.cancelTileEdit(); window.removeEventListener('keydown', this.escape); clearTimeout(this.saveTimer); },
  methods: {
    persist() {
      const preferences = { order: this.order, learning: this.learning, weights: this.weights, heights: this.heights };
      if (this.customCards.length) {
        preferences.custom = this.custom;
        preferences.customLayout = { tiles: this.tiles, openTools: this.openTools };
      }
      this.saved = savePreference(this.preferenceKey, preferences);
      this.$nextTick(() => this.$emit('resize'));
    },
    preset(learning) {
      this.cancelTileEdit();
      this.custom = false;
      this.learning = learning;
      this.expanded = '';
      this.order = defaults().order;
      this.weights = learning ? { statement: 36, editor: 40, learning: 24 } : defaults().weights;
      this.persist();
      this.$nextTick(this.observe);
    },
    useCustom() {
      if (this.custom) return;
      this.stopResize();
      this.custom = true;
      this.expanded = '';
      this.syncGridWidth();
      this.persist();
      this.$nextTick(this.observe);
    },
    setToolOpen(id, show) {
      this.cancelTileEdit();
      if (show && !this.openTools.includes(id)) {
        const tiles = reopenTile(this.tiles, id, this.visiblePanels);
        if (tiles === this.tiles) return;
        this.tiles = tiles;
        this.openTools = [...this.openTools, id];
      } else if (!show) {
        this.openTools = this.openTools.filter(key => key !== id);
        if (this.expanded === id) this.expanded = '';
      }
      this.persist();
      this.$nextTick(this.observe);
    },
    openTool(id) {
      if (this.custom) {
        this.setToolOpen(id, true);
        return;
      }
      if (this.allowLearning && !this.learning) this.preset(true);
    },
    cardStyle(panel) {
      if (!this.custom) return { flexGrow: this.weights[panel] };
      if (!this.tileGrid) return null;
      const tile = this.tiles[panel];
      const style = { gridColumn: (tile.x + 1) + ' / span ' + tile.w, gridRow: (tile.y + 1) + ' / span ' + tile.h };
      const preview = this.previewTile;
      if (this.editingTile !== panel || !preview) return style;
      if (this.tilePointer.resize) {
        style.width = (preview.w * this.tileStep - gap) + 'px';
        style.height = (preview.h * this.tileStep - gap) + 'px';
      } else {
        const x = (preview.x - tile.x) * this.tileStep;
        const y = (preview.y - tile.y) * this.tileStep;
        style.transform = 'translate3d(' + x + 'px, ' + y + 'px, 0)';
      }
      return style;
    },
    startTilePointer(event, panel, resize) {
      if (!this.tileGrid || this.expanded || this.tilePointer || event.button !== 0 || !event.isPrimary) return;
      if (!resize && event.target.closest('button')) return;
      event.preventDefault();
      this.stopTileAnimations();
      const bounds = this.$refs.grid.getBoundingClientRect();
      const handle = event.currentTarget;
      this.tilePointer = { panel, resize, handle, pointerId: event.pointerId,
        x: event.clientX - bounds.left, y: event.clientY - bounds.top, step: this.tileStep };
      this.editingTile = panel;
      handle.setPointerCapture(event.pointerId);
    },
    moveTilePointer(event) {
      const pointer = this.tilePointer;
      if (!pointer || pointer.pointerId !== event.pointerId) return;
      pointer.clientX = event.clientX;
      pointer.clientY = event.clientY;
      if (this.tileFrame) return;
      this.tileFrame = requestAnimationFrame(() => {
        this.tileFrame = 0;
        this.previewTile = this.tileAtPoint(pointer.clientX, pointer.clientY, false);
      });
    },
    tileAtPoint(clientX, clientY, snap) {
      const pointer = this.tilePointer;
      const bounds = this.$refs.grid.getBoundingClientRect();
      const dx = (clientX - bounds.left - pointer.x) / pointer.step;
      const dy = (clientY - bounds.top - pointer.y) / pointer.step;
      return shiftTile(this.tiles[pointer.panel], snap ? Math.round(dx) : dx, snap ? Math.round(dy) : dy, pointer.resize);
    },
    finishTilePointer(event) {
      const pointer = this.tilePointer;
      if (!pointer || pointer.pointerId !== event.pointerId) return;
      const tile = this.tileAtPoint(event.clientX, event.clientY, true);
      const current = this.tiles[pointer.panel];
      const changed = tile.x !== current.x || tile.y !== current.y || tile.w !== current.w || tile.h !== current.h;
      const before = !appearanceRuntime.reduced && (this.previewTile || changed) ? this.tileBounds() : null;
      this.cancelTileEdit();
      if (changed) {
        this.tiles = moveTile(this.tiles, pointer.panel, tile, this.visiblePanels);
        this.persist();
      } else {
        this.$nextTick(() => this.$emit('resize'));
      }
      if (before) this.$nextTick(() => this.animatePlacement(before));
    },
    cancelTilePointer(event) {
      if (this.tilePointer && this.tilePointer.pointerId === event.pointerId && this.tilePointer.handle === event.target) {
        this.cancelTileEdit();
        this.$nextTick(() => this.$emit('resize'));
      }
    },
    cancelTileEdit() {
      const pointer = this.tilePointer;
      this.tilePointer = null;
      cancelAnimationFrame(this.tileFrame);
      this.tileFrame = 0;
      this.previewTile = null;
      this.editingTile = '';
      this.stopTileAnimations();
      if (pointer && pointer.handle.hasPointerCapture(pointer.pointerId)) pointer.handle.releasePointerCapture(pointer.pointerId);
    },
    tileBounds() {
      const grid = this.$refs.grid;
      const bounds = grid.getBoundingClientRect();
      const cards = Array.from(grid.children).filter(node => node.dataset.layoutPanel);
      return cards.map(node => {
        const rect = node.getBoundingClientRect();
        return { node, x: rect.left - bounds.left, y: rect.top - bounds.top, w: rect.width, h: rect.height };
      });
    },
    animatePlacement(before) {
      if (!this.$refs.grid || !this.tileGrid || this.tilePointer) return;
      const positions = new Map(before.map(rect => [rect.node, rect]));
      this.tileAnimations = [];
      for (const rect of this.tileBounds()) {
        const previous = positions.get(rect.node);
        if (!previous || !rect.node.animate || !rect.w || !rect.h) continue;
        const dx = previous.x - rect.x;
        const dy = previous.y - rect.y;
        if (Math.abs(dx) < 1 && Math.abs(dy) < 1 && Math.abs(previous.w - rect.w) < 1 && Math.abs(previous.h - rect.h) < 1) continue;
        const transform = 'translate(' + dx + 'px,' + dy + 'px) scale(' + (previous.w / rect.w) + ',' + (previous.h / rect.h) + ')';
        this.tileAnimations.push(rect.node.animate(
          [{ transform, transformOrigin: 'top left' }, { transform: 'none', transformOrigin: 'top left' }],
          { duration: 170, easing: 'cubic-bezier(.2,.75,.3,1)' }
        ));
      }
    },
    stopTileAnimations() {
      if (this.tileAnimations) this.tileAnimations.forEach(animation => animation.cancel());
      this.tileAnimations = null;
    },
    editTileWithKey(event, panel, resize) {
      const step = arrowSteps[event.key];
      if (!this.tileGrid || this.expanded || this.tilePointer || !step) return;
      event.preventDefault();
      const rect = shiftTile(this.tiles[panel], step[0], step[1], resize);
      this.tiles = moveTile(this.tiles, panel, rect, this.visiblePanels);
      this.persist();
    },
    startDrag(event, panel) { this.dragging = panel; event.dataTransfer.effectAllowed = 'move'; event.dataTransfer.setData('text/plain', panel); },
    drop(target) { if (!this.dragging || target === this.dragging) return; const next = [...this.order]; const a = next.indexOf(this.dragging); const b = next.indexOf(target); [next[a], next[b]] = [next[b], next[a]]; this.order = next; this.dragging = ''; this.persist(); },
    move(panel, direction) { const index = this.visiblePanels.indexOf(panel); const target = this.visiblePanels[index + direction]; if (target) { this.dragging = panel; this.drop(target); } },
    expand(panel) { this.expanded = this.expanded === panel ? '' : panel; this.$nextTick(() => this.$emit('resize')); },
    escape(event) {
      if (event.key !== 'Escape') return;
      this.cancelTileEdit();
      this.expanded = '';
      this.$nextTick(() => this.$emit('resize'));
    },
    nudge(index, amount) { const a = this.visiblePanels[index]; const b = this.visiblePanels[index + 1]; if (this.weights[a] + amount < 16 || this.weights[b] - amount < 16 || this.weights[a] + amount > 80 || this.weights[b] - amount > 80) return; this.weights[a] += amount; this.weights[b] -= amount; this.persist(); },
    startResize(event, index) { if (event.button !== 0) return; event.preventDefault(); this.resizeState = { index, x: event.clientX }; window.addEventListener('pointermove', this.resize); window.addEventListener('pointerup', this.stopResize); window.addEventListener('pointercancel', this.stopResize); },
    resize(event) { if (!this.resizeState) return; const amount = (event.clientX - this.resizeState.x) / this.$refs.grid.clientWidth * this.visiblePanels.reduce((n, id) => n + this.weights[id], 0); this.nudge(this.resizeState.index, amount); this.resizeState.x = event.clientX; },
    stopResize() { this.resizeState = null; window.removeEventListener('pointermove', this.resize); window.removeEventListener('pointerup', this.stopResize); window.removeEventListener('pointercancel', this.stopResize); },
    syncGridWidth() {
      if (!this.$refs.grid) return;
      const width = this.$refs.grid.clientWidth;
      if (width === this.gridWidth) return;
      if (width < minGridWidth) this.cancelTileEdit();
      this.gridWidth = width;
      this.$nextTick(() => this.$emit('resize'));
    },
    observe() {
      if (this.custom) this.syncGridWidth();
      if (!window.ResizeObserver || !this.$el.querySelectorAll) return;
      if (this.observer) this.observer.disconnect();
      if (this.custom) {
        this.observer = new ResizeObserver(this.syncGridWidth);
        this.observer.observe(this.$refs.grid);
      } else {
        this.observer = new ResizeObserver(entries => {
          if (this.expanded || this.custom) return;
          entries.forEach(entry => { const node = entry.target; if (node.style.height && node.offsetHeight >= 250) this.heights[node.dataset.panel] = Math.round(node.offsetHeight); });
          clearTimeout(this.saveTimer);
          this.saveTimer = setTimeout(() => this.persist(), 150);
        });
        this.$el.querySelectorAll('.workspace-card-body').forEach(node => this.observer.observe(node));
      }
    },
  },
};
</script>
<style scoped>
.workspace-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 6px 0 16px; }
.workspace-title-group { display: flex; align-items: center; gap: 6px; }
.workspace-toolbar strong { display: block; font-size: 19px; margin-bottom: 0; }
.workspace-tip-icon { color: var(--muted); font-size: 15px; cursor: help; }
.workspace-actions { display: flex; gap: 6px; flex-wrap: wrap; }
.workspace-actions .el-button { margin: 0; }
.workspace-card-picker { display: grid; gap: 8px; }
.workspace-card-picker .el-checkbox { margin: 0; }
.workspace-grid { display: flex; align-items: flex-start; }
.workspace-card { flex-basis: 0; min-width: 0; background: var(--surface); border: 1px solid var(--line); border-radius: 14px; overflow: hidden; }
.workspace-card-heading { display: flex; justify-content: space-between; align-items: center; padding: 12px 16px; border-bottom: 1px solid var(--line); cursor: grab; color: var(--text); background: var(--soft); }
.workspace-card-heading button { border: 0; background: transparent; color: var(--muted); cursor: pointer; font-size: 19px; min-width: 26px; padding: 0 4px; }
.workspace-card-heading button:disabled { opacity: .3; cursor: default; }
.workspace-card-body { min-height: 250px; overflow: auto; resize: vertical; max-height: 2000px; }
.workspace-split { width: 16px; align-self: stretch; cursor: col-resize; display: flex; align-items: center; justify-content: center; flex-shrink: 0; touch-action: none; }
.workspace-split span { width: 3px; height: 48px; border-radius: 8px; background: var(--line); }
.workspace-split:hover span, .workspace-split:focus span { background: var(--accent); }
.workspace-card.expanded { position: fixed; inset: 88px 18px 48px; z-index: 1998; }
.with-question-navigation .workspace-card.expanded { bottom: calc(96px + env(safe-area-inset-bottom, 0px)); }
.expanded .workspace-card-body { height: calc(100% - 50px) !important; resize: none; }
.workspace-grid.custom-layout { display: block; }
.custom-layout .workspace-card { margin-bottom: 12px; }
.custom-layout .workspace-card-heading { cursor: default; padding: 9px 12px; gap: 4px; }
.custom-layout .workspace-card-heading strong { min-width: 0; overflow-wrap: anywhere; }
.custom-layout .workspace-card-heading > div { flex-shrink: 0; }
.custom-layout .workspace-card-body { min-height: 0; max-height: none; resize: none; }
.workspace-grid.tile-grid { display: grid; align-items: stretch; overflow-anchor: none; }
.tile-grid .workspace-card:not(.expanded) { position: relative; display: flex; flex-direction: column; margin: 0; min-height: 0; box-sizing: border-box; }
.tile-grid .workspace-card-heading { flex-shrink: 0; cursor: grab; touch-action: none; user-select: none; }
.tile-grid .workspace-card.expanded .workspace-card-heading { cursor: default; }
.tile-grid .workspace-card-body { flex: 1 1 auto; }
.tile-grid .adjusting-tile { z-index: 2; border-color: var(--accent); box-shadow: 0 6px 24px var(--line); }
.tile-grid .adjusting-tile .workspace-card-heading { cursor: grabbing; }
.workspace-size-handle {
  position: absolute;
  right: 0;
  bottom: 0;
  width: 22px;
  height: 22px;
  padding: 0;
  border: 0;
  border-radius: 6px 0 0;
  color: var(--muted);
  background: var(--surface);
  cursor: nwse-resize;
  touch-action: none;
}
.workspace-size-handle::before {
  content: '';
  position: absolute;
  inset: 7px 5px 5px 7px;
  border-right: 2px solid currentColor;
  border-bottom: 2px solid currentColor;
  border-bottom-right-radius: 2px;
}
.workspace-size-handle:hover { color: var(--accent); }
.custom-layout:not(.tile-grid) .workspace-card:last-of-type:not(.expanded) .workspace-card-body { padding-bottom: 76px; }
@media (min-width: 768px) {
  .workspace-grid.match-panel-heights { align-items: stretch; }
  .match-panel-heights .workspace-card { display: flex; flex-direction: column; }
  .match-panel-heights .workspace-card-body { flex: 1 1 auto; }
  .match-panel-heights .workspace-card-body:not([data-panel="editor"]) { contain: size; }
}
@media(max-width: 1100px) { .workspace-toolbar { align-items: flex-start; flex-direction: column; } }
@media(max-width: 767px) { .workspace-grid { display: block; } .workspace-card { margin-bottom: 16px; } .workspace-split { display: none; } .workspace-card.expanded { inset: 68px 6px 12px; } .workspace-toolbar .muted { font-size: 12px; } }
</style>
