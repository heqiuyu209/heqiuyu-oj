<template>
  <section class="skill-tree-shell" v-loading="loading" aria-label="算法技能树">
    <el-alert v-if="error" :title="error" type="error" :closable="false" class="skill-tree-alert">
      <el-button type="text" @click="load">重新加载</el-button>
    </el-alert>

    <div v-else-if="tree" class="skill-tree-layout">
      <aside class="skill-tree-sidebar">
        <div class="skill-total">
          <div class="skill-total-row">
            <strong>技能</strong>
            <span>{{ tree.summary.masteredNodes }} / {{ tree.summary.totalNodes }}</span>
          </div>
          <div class="skill-total-bar">
            <div class="skill-total-fill" :style="{ width: totalPercent + '%' }" />
          </div>
          <div class="skill-total-meta">平均熟练度 {{ tree.summary.avgMastery }}%</div>
        </div>

        <nav class="skill-domain-list" aria-label="技能领域">
          <button
            v-for="dom in tree.domains"
            :key="dom.code"
            type="button"
            class="skill-domain-item"
            :class="{ active: activeDomain && activeDomain.code === dom.code }"
            @click="selectDomain(dom.code)"
          >
            <span class="domain-name">{{ dom.name }}</span>
            <span class="domain-count">{{ dom.masteredNodes }}/{{ dom.totalNodes }}</span>
          </button>
        </nav>

        <div v-if="activeDomain && activeDomain.recommendedProblems && activeDomain.recommendedProblems.length" class="skill-rec-box">
          <div class="skill-rec-title">推荐题目</div>
          <ul class="skill-rec-list">
            <li v-for="prob in activeDomain.recommendedProblems" :key="prob.problemId">
              <router-link :to="{ name: 'ProblemDetails', params: { problemID: prob.problemId } }">
                {{ prob.title }}
              </router-link>
            </li>
          </ul>
        </div>

        <div v-if="isAdmin" class="skill-admin-entry">
          <el-button size="mini" icon="el-icon-setting" @click="openConfigEditor">编辑配置</el-button>
        </div>
      </aside>

      <div
        ref="viewport"
        class="skill-canvas-viewport"
        @mousedown="startPan"
        @mousemove="onPan"
        @mouseup="endPan"
        @mouseleave="endPan"
        @wheel.prevent="onWheel"
      >
        <div class="skill-canvas-stage" :style="stageStyle">
          <svg
            class="skill-edges-svg"
            :width="canvasWidth"
            :height="canvasHeight"
            :viewBox="'0 0 ' + canvasWidth + ' ' + canvasHeight"
          >
            <path
              v-for="edge in layoutEdges"
              :key="edge.key"
              :d="edge.d"
              class="skill-edge-path"
              :class="{ 'is-active': edge.active }"
            />
          </svg>

          <button
            v-for="item in layoutNodes"
            :key="item.node.code"
            type="button"
            class="skill-node-card"
            :class="nodeClasses(item.node)"
            :style="{ left: item.x + 'px', top: item.y + 'px', width: nodeWidth + 'px', height: nodeHeight + 'px' }"
            @mousedown.stop
            @click="openNode(item.node)"
          >
            <div class="node-main-row">
              <span class="node-name">{{ item.node.name }}</span>
              <span v-if="item.node.status === 'RECOMMENDED'" class="node-badge-rec">推荐</span>
              <span v-else-if="item.node.mastery > 0" class="node-mastery-num">{{ item.node.mastery }}%</span>
            </div>
            <div v-if="item.node.status === 'IN_PROGRESS'" class="node-progress-track">
              <div class="node-progress-fill" :style="{ width: item.node.mastery + '%' }" />
            </div>
          </button>
        </div>

        <div class="skill-zoom-bar" @mousedown.stop>
          <button type="button" aria-label="缩小" @click="zoomBy(-0.12)">-</button>
          <span class="skill-zoom-label">{{ Math.round(scale * 100) }}%</span>
          <button type="button" aria-label="放大" @click="zoomBy(0.12)">+</button>
          <span class="skill-zoom-divider" />
          <button type="button" class="skill-fit-btn" @click="fitView">适配</button>
        </div>
      </div>
    </div>

    <el-drawer
      :visible.sync="drawerVisible"
      :title="selectedNode ? selectedNode.name : ''"
      size="400px"
      append-to-body
    >
      <div v-if="selectedNode" class="node-drawer-body">
        <div class="drawer-status-row">
          <el-tag size="small" :type="statusTagType(selectedNode.status)">{{ statusLabel(selectedNode.status) }}</el-tag>
          <span class="drawer-mastery-text">熟练度 {{ selectedNode.mastery }} / 100</span>
        </div>
        <el-progress :percentage="selectedNode.mastery" :stroke-width="8" :show-text="false" />

        <div class="drawer-stats">
          <div class="drawer-stat">
            <strong>{{ selectedNode.solved }} / {{ selectedNode.targetSolved }}</strong>
            <span>通过 / 目标</span>
          </div>
          <div class="drawer-stat">
            <strong>{{ selectedNode.attempted }}</strong>
            <span>尝试题数</span>
          </div>
          <div class="drawer-stat">
            <strong>{{ selectedNode.representativeRating !== null && selectedNode.representativeRating !== undefined ? selectedNode.representativeRating : '—' }}</strong>
            <span>难度 P75</span>
          </div>
          <div class="drawer-stat">
            <strong>{{ selectedNode.objectiveSolved }} / {{ selectedNode.objectiveAttempted }}</strong>
            <span>概念客观题</span>
          </div>
        </div>

        <section v-if="selectedNode.prerequisites && selectedNode.prerequisites.length" class="drawer-section">
          <h4>前置依赖</h4>
          <div class="drawer-chips">
            <button
              v-for="pre in selectedNode.prerequisites"
              :key="pre.code"
              type="button"
              class="drawer-chip"
              :class="{ 'is-done': pre.status === 'MASTERED' }"
              @click="jumpToNode(pre.domainCode, pre.code)"
            >
              <i :class="pre.status === 'MASTERED' ? 'el-icon-circle-check' : 'el-icon-time'" />
              {{ pre.name }}
            </button>
          </div>
        </section>

        <section v-if="selectedNode.lessons && selectedNode.lessons.length" class="drawer-section">
          <h4>学习路线小节</h4>
          <ul class="drawer-links">
            <li v-for="lesson in selectedNode.lessons" :key="lesson.id">
              <router-link :to="{ name: 'Knowledge', query: { lesson: lesson.id } }" @click.native="drawerVisible = false">
                <i class="el-icon-guide" /> {{ lesson.title }}
              </router-link>
              <small v-if="lesson.read" class="drawer-done-mark">已读</small>
            </li>
          </ul>
        </section>

        <section v-if="selectedNode.documents && selectedNode.documents.length" class="drawer-section">
          <h4>站内讲义与资料</h4>
          <ul class="drawer-links">
            <li v-for="doc in selectedNode.documents" :key="doc.documentId">
              <router-link
                :to="{ name: 'KnowledgeDocument', params: { documentID: doc.documentId }, query: doc.version ? { version: doc.version } : {} }"
                @click.native="drawerVisible = false"
              >
                <i class="el-icon-reading" /> {{ doc.title }}
              </router-link>
            </li>
          </ul>
        </section>

        <section class="drawer-section">
          <h4>关联练习题</h4>
          <ul v-if="selectedNode.problems && selectedNode.problems.length" class="drawer-links">
            <li v-for="prob in selectedNode.problems" :key="prob.problemId">
              <router-link :to="{ name: 'ProblemDetails', params: { problemID: prob.problemId } }" @click.native="drawerVisible = false">
                <i class="el-icon-edit-outline" /> {{ prob.problemId }} · {{ prob.title }}
              </router-link>
              <small :class="prob.solved ? 'drawer-done-mark' : 'drawer-muted'">{{ prob.solved ? '已通过' : '待通过' }}</small>
            </li>
          </ul>
          <p v-else class="drawer-empty">暂无公开关联题，可前往题库按该知识点标签筛选。</p>
        </section>
      </div>
    </el-drawer>

    <el-dialog
      title="编辑技能树配置（JSON 数据驱动）"
      :visible.sync="configDialogVisible"
      width="680px"
      append-to-body
    >
      <p class="config-hint">可自由增删领域 domains、节点 nodes、前置依赖 prerequisites（服务端自动做环检测）、层级 layer 与目标题数 targetSolved。</p>
      <el-input v-model="configDraft" type="textarea" :rows="16" class="config-textarea" />
      <p v-if="configError" class="config-error">{{ configError }}</p>
      <div slot="footer" class="config-footer">
        <el-button type="danger" plain size="small" :loading="configSaving" @click="resetConfig">恢复默认</el-button>
        <div>
          <el-button size="small" @click="configDialogVisible = false">取消</el-button>
          <el-button type="primary" size="small" :loading="configSaving" @click="saveConfig">保存并校验</el-button>
        </div>
      </div>
    </el-dialog>
  </section>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

const NODE_W = 196;
const NODE_H = 54;
const COL_GAP = 86;
const ROW_GAP = 22;
const PAD_X = 64;
const PAD_Y = 48;

export default {
  name: 'SkillTreeCanvas',
  props: {
    uid: { type: String, default: '' },
    focusTopic: { type: String, default: '' },
  },
  data() {
    return {
      loading: false,
      error: '',
      tree: null,
      activeDomainCode: '',
      selectedNode: null,
      drawerVisible: false,
      scale: 1,
      panX: 0,
      panY: 0,
      dragging: false,
      dragStartX: 0,
      dragStartY: 0,
      nodeWidth: NODE_W,
      nodeHeight: NODE_H,
      configDialogVisible: false,
      configDraft: '',
      configError: '',
      configSaving: false,
    };
  },
  computed: {
    isAdmin() {
      const roles = (this.$store.getters.userInfo && this.$store.getters.userInfo.roleList) || [];
      return roles.some(r => r === 'root' || r === 'admin');
    },
    activeDomain() {
      if (!this.tree || !this.tree.domains || !this.tree.domains.length) return null;
      return this.tree.domains.find(d => d.code === this.activeDomainCode) || this.tree.domains[0];
    },
    totalPercent() {
      if (!this.tree || !this.tree.summary || !this.tree.summary.totalNodes) return 0;
      return Math.round((100 * this.tree.summary.masteredNodes) / this.tree.summary.totalNodes);
    },
    layoutData() {
      const dom = this.activeDomain;
      if (!dom || !dom.nodes || !dom.nodes.length) {
        return { nodes: [], edges: [], width: 640, height: 420 };
      }
      const columns = {};
      let maxLayer = 0;
      dom.nodes.forEach(node => {
        const layer = Math.max(0, Number(node.layer) || 0);
        if (layer > maxLayer) maxLayer = layer;
        if (!columns[layer]) columns[layer] = [];
        columns[layer].push(node);
      });
      let maxRows = 1;
      Object.keys(columns).forEach(k => {
        columns[k].sort((a, b) => (a.order || 0) - (b.order || 0));
        if (columns[k].length > maxRows) maxRows = columns[k].length;
      });
      const contentH = maxRows * NODE_H + (maxRows - 1) * ROW_GAP;
      const height = Math.max(460, contentH + PAD_Y * 2);
      const width = (maxLayer + 1) * NODE_W + maxLayer * COL_GAP + PAD_X * 2;
      const posMap = {};
      const nodes = [];
      Object.keys(columns).forEach(k => {
        const layer = Number(k);
        const list = columns[k];
        const colH = list.length * NODE_H + (list.length - 1) * ROW_GAP;
        const startY = Math.round((height - colH) / 2);
        const x = PAD_X + layer * (NODE_W + COL_GAP);
        list.forEach((node, idx) => {
          const y = startY + idx * (NODE_H + ROW_GAP);
          const item = { node, x, y };
          posMap[node.code] = item;
          nodes.push(item);
        });
      });
      const edges = (dom.edges || []).map(edge => {
        const from = posMap[edge.from];
        const to = posMap[edge.to];
        if (!from || !to) return null;
        const x1 = from.x + NODE_W;
        const y1 = from.y + NODE_H / 2;
        const x2 = to.x;
        const y2 = to.y + NODE_H / 2;
        const dx = Math.max(40, Math.abs(x2 - x1) * 0.5);
        const d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + dx) + ' ' + y1 + ', ' + (x2 - dx) + ' ' + y2 + ', ' + x2 + ' ' + y2;
        return { key: edge.from + '->' + edge.to, d, active: !!edge.active };
      }).filter(Boolean);
      return { nodes, edges, width, height };
    },
    layoutNodes() { return this.layoutData.nodes; },
    layoutEdges() { return this.layoutData.edges; },
    canvasWidth() { return this.layoutData.width; },
    canvasHeight() { return this.layoutData.height; },
    stageStyle() {
      return {
        width: this.canvasWidth + 'px',
        height: this.canvasHeight + 'px',
        transform: 'translate(' + this.panX + 'px, ' + this.panY + 'px) scale(' + this.scale + ')',
        transformOrigin: '0 0',
      };
    },
  },
  watch: {
    uid() { this.load(); },
    focusTopic() { this.applyFocusTopic(); },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      this.loading = true;
      this.error = '';
      try {
        const data = responseData(await api.learningSkillTree(this.uid));
        this.tree = data;
        if (!this.activeDomainCode && data.domains && data.domains.length) {
          this.activeDomainCode = data.domains[0].code;
        } else if (data.domains && !data.domains.some(d => d.code === this.activeDomainCode) && data.domains.length) {
          this.activeDomainCode = data.domains[0].code;
        }
        this.applyFocusTopic();
        this.$nextTick(() => this.fitView());
      } catch (err) {
        this.error = errorMessage(err);
      } finally {
        this.loading = false;
      }
    },
    applyFocusTopic() {
      const target = (this.focusTopic || '').trim();
      if (!target || !this.tree || !this.tree.domains) return;
      for (let i = 0; i < this.tree.domains.length; i++) {
        const dom = this.tree.domains[i];
        const found = (dom.nodes || []).find(n => n.code === target);
        if (found) {
          this.activeDomainCode = dom.code;
          this.selectedNode = found;
          this.drawerVisible = true;
          this.$nextTick(() => this.fitView());
          return;
        }
      }
    },
    selectDomain(code) {
      this.activeDomainCode = code;
      this.$nextTick(() => this.fitView());
    },
    nodeClasses(node) {
      return {
        'is-mastered': node.status === 'MASTERED',
        'is-recommended': node.status === 'RECOMMENDED',
        'is-in-progress': node.status === 'IN_PROGRESS',
        'is-locked': node.status === 'LOCKED',
        'is-selected': this.selectedNode && this.selectedNode.code === node.code,
      };
    },
    statusLabel(status) {
      return { MASTERED: '已掌握', IN_PROGRESS: '学习中', RECOMMENDED: '推荐学习', LOCKED: '前置未完成' }[status] || status;
    },
    statusTagType(status) {
      return { MASTERED: 'success', IN_PROGRESS: 'warning', RECOMMENDED: 'primary', LOCKED: 'info' }[status] || 'info';
    },
    openNode(node) {
      this.selectedNode = node;
      this.drawerVisible = true;
    },
    jumpToNode(domainCode, code) {
      if (domainCode && domainCode !== this.activeDomainCode) {
        this.activeDomainCode = domainCode;
        this.$nextTick(() => this.fitView());
      }
      if (!this.tree) return;
      for (let i = 0; i < this.tree.domains.length; i++) {
        const found = this.tree.domains[i].nodes.find(n => n.code === code);
        if (found) {
          this.selectedNode = found;
          return;
        }
      }
    },
    fitView() {
      const vp = this.$refs.viewport;
      if (!vp) return;
      const vw = vp.clientWidth || 760;
      const vh = vp.clientHeight || 520;
      const ratio = Math.min(1.08, Math.max(0.55, Math.min((vw - 32) / this.canvasWidth, (vh - 32) / this.canvasHeight)));
      this.scale = Math.round(ratio * 100) / 100;
      this.panX = Math.round((vw - this.canvasWidth * this.scale) / 2);
      this.panY = Math.round((vh - this.canvasHeight * this.scale) / 2);
    },
    zoomBy(delta) {
      const next = Math.min(1.8, Math.max(0.45, Math.round((this.scale + delta) * 100) / 100));
      this.scale = next;
    },
    onWheel(e) {
      this.zoomBy(e.deltaY < 0 ? 0.08 : -0.08);
    },
    startPan(e) {
      this.dragging = true;
      this.dragStartX = e.clientX - this.panX;
      this.dragStartY = e.clientY - this.panY;
    },
    onPan(e) {
      if (!this.dragging) return;
      this.panX = e.clientX - this.dragStartX;
      this.panY = e.clientY - this.dragStartY;
    },
    endPan() {
      this.dragging = false;
    },
    async openConfigEditor() {
      this.configError = '';
      this.configDialogVisible = true;
      try {
        const data = responseData(await api.skillTreeConfig());
        this.configDraft = JSON.stringify({ version: data.version, domains: data.domains, nodes: data.nodes }, null, 2);
      } catch (err) {
        this.configError = errorMessage(err);
      }
    },
    async saveConfig() {
      this.configError = '';
      let parsed;
      try {
        parsed = JSON.parse(this.configDraft);
      } catch (err) {
        this.configError = 'JSON 格式错误：' + err.message;
        return;
      }
      this.configSaving = true;
      try {
        await api.saveSkillTreeConfig(parsed);
        this.$message.success('技能树配置已保存');
        this.configDialogVisible = false;
        await this.load();
      } catch (err) {
        this.configError = errorMessage(err);
      } finally {
        this.configSaving = false;
      }
    },
    async resetConfig() {
      this.configSaving = true;
      this.configError = '';
      try {
        await api.resetSkillTreeConfig();
        this.$message.success('已恢复默认技能树配置');
        this.configDialogVisible = false;
        await this.load();
      } catch (err) {
        this.configError = errorMessage(err);
      } finally {
        this.configSaving = false;
      }
    },
  },
};
</script>

<style scoped>
.skill-tree-shell {
  min-height: 560px;
}
.skill-tree-layout {
  display: grid;
  grid-template-columns: 224px minmax(0, 1fr);
  border: 1px solid var(--line, #e4e7ed);
  border-radius: 12px;
  overflow: hidden;
  background: var(--panel, #fff);
  min-height: 580px;
}
.skill-tree-sidebar {
  border-right: 1px solid var(--line, #e4e7ed);
  background: var(--panel, #fff);
  padding: 18px 14px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.skill-total-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  font-size: 13px;
  color: var(--text, #1f2937);
}
.skill-total-row span {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.skill-total-bar {
  margin-top: 8px;
  height: 5px;
  border-radius: 999px;
  background: #e5e7eb;
  overflow: hidden;
}
.skill-total-fill {
  height: 100%;
  background: var(--accent, #217e9d);
  border-radius: 999px;
  transition: width 0.25s ease;
}
.skill-total-meta {
  margin-top: 6px;
  font-size: 12px;
  color: var(--muted, #6b7280);
}
.skill-domain-list {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.skill-domain-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text, #374151);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
  text-align: left;
  transition: background 0.15s ease, color 0.15s ease;
}
.skill-domain-item:hover {
  background: var(--soft, #f3f4f6);
}
.skill-domain-item.active {
  background: var(--soft, #eef2f6);
  color: var(--text, #111827);
  font-weight: 600;
}
.domain-count {
  font-size: 12px;
  color: var(--muted, #9ca3af);
  font-variant-numeric: tabular-nums;
}
.skill-rec-box {
  margin-top: 6px;
  padding-top: 12px;
  border-top: 1px solid var(--line, #e5e7ed);
}
.skill-rec-title {
  font-size: 12px;
  color: var(--muted, #6b7280);
  margin-bottom: 8px;
}
.skill-rec-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.skill-rec-list a {
  font-size: 13px;
  color: var(--text, #1f2937);
  text-decoration: none;
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.skill-rec-list a:hover {
  color: var(--accent, #217e9d);
}
.skill-admin-entry {
  margin-top: auto;
  padding-top: 8px;
}
.skill-canvas-viewport {
  position: relative;
  overflow: hidden;
  cursor: grab;
  user-select: none;
  background-color: #fafbfc;
  background-image: radial-gradient(#d5dce4 1px, transparent 1px);
  background-size: 20px 20px;
  min-height: 580px;
}
.skill-canvas-viewport:active {
  cursor: grabbing;
}
.skill-canvas-stage {
  position: relative;
}
.skill-edges-svg {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.skill-edge-path {
  fill: none;
  stroke: #cbd5e1;
  stroke-width: 1.75;
}
.skill-edge-path.is-active {
  stroke: #475569;
  stroke-width: 2;
}
.skill-node-card {
  position: absolute;
  box-sizing: border-box;
  border-radius: 10px;
  padding: 0 14px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: transform 0.14s ease, box-shadow 0.14s ease;
}
.skill-node-card:hover {
  transform: translateY(-1px);
}
.skill-node-card.is-mastered {
  background: #ffffff;
  border: 1.5px solid #1f2937;
  box-shadow: 0 3px 0 #1f2937;
  color: #111827;
  font-weight: 600;
}
.skill-node-card.is-recommended {
  background: #ffffff;
  border: 1.5px solid var(--accent, #217e9d);
  box-shadow: 0 2px 0 rgba(33, 126, 157, 0.25);
  color: #111827;
  font-weight: 600;
}
.skill-node-card.is-in-progress {
  background: #ffffff;
  border: 1.5px solid var(--accent, #217e9d);
  color: #111827;
}
.skill-node-card.is-locked {
  background: #f3f4f6;
  border: 1px solid #d1d5db;
  color: #9ca3af;
}
.skill-node-card.is-selected {
  box-shadow: 0 0 0 3px rgba(33, 126, 157, 0.22);
}
.node-main-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}
.node-name {
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-badge-rec {
  font-size: 11px;
  color: var(--accent, #217e9d);
  font-weight: 500;
  flex-shrink: 0;
}
.node-mastery-num {
  font-size: 11px;
  color: var(--muted, #6b7280);
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.node-progress-track {
  width: 100%;
  height: 4px;
  background: #e5e7eb;
  border-radius: 999px;
  overflow: hidden;
}
.node-progress-fill {
  height: 100%;
  background: var(--accent, #217e9d);
}
.skill-zoom-bar {
  position: absolute;
  right: 16px;
  bottom: 16px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid var(--line, #d1d5db);
  box-shadow: 0 4px 12px rgba(15, 23, 42, 0.08);
  cursor: default;
}
.skill-zoom-bar button {
  border: 0;
  background: transparent;
  color: var(--text, #374151);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
  padding: 2px 6px;
  border-radius: 6px;
}
.skill-zoom-bar button:hover {
  background: var(--soft, #f3f4f6);
}
.skill-zoom-label {
  font-size: 12px;
  color: var(--muted, #4b5563);
  min-width: 38px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.skill-zoom-divider {
  width: 1px;
  height: 14px;
  background: var(--line, #d1d5db);
}
.node-drawer-body {
  padding: 0 20px 24px;
}
.drawer-status-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}
.drawer-mastery-text {
  font-size: 13px;
  font-weight: 600;
  color: var(--text, #1f2937);
}
.drawer-stats {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
  margin: 16px 0;
}
.drawer-stat {
  padding: 10px 12px;
  border-radius: 8px;
  border: 1px solid var(--line, #e5e7ed);
  background: #f9fafb;
}
.drawer-stat strong {
  display: block;
  font-size: 16px;
  color: var(--text, #111827);
}
.drawer-stat span {
  font-size: 12px;
  color: var(--muted, #6b7280);
}
.drawer-section {
  margin-top: 18px;
}
.drawer-section h4 {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--muted, #6b7280);
}
.drawer-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.drawer-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 10px;
  border-radius: 999px;
  border: 1px solid var(--line, #d1d5db);
  background: #fff;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  color: var(--text, #374151);
}
.drawer-chip.is-done {
  border-color: #10b981;
  color: #065f46;
  background: #ecfdf5;
}
.drawer-links {
  list-style: none;
  margin: 0;
  padding: 0;
}
.drawer-links li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 0;
  border-bottom: 1px solid var(--line, #f1f5f9);
}
.drawer-links a {
  color: var(--text, #1f2937);
  text-decoration: none;
  font-size: 13px;
}
.drawer-links a:hover {
  color: var(--accent, #217e9d);
}
.drawer-done-mark {
  color: #059669;
  font-size: 12px;
  flex-shrink: 0;
}
.drawer-muted,
.drawer-empty {
  color: var(--muted, #6b7280);
  font-size: 12px;
}
.config-hint {
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--muted, #6b7280);
}
.config-textarea >>> textarea {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}
.config-error {
  margin: 8px 0 0;
  font-size: 12px;
  color: #dc2626;
}
.config-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
@media (max-width: 900px) {
  .skill-tree-layout {
    grid-template-columns: 1fr;
  }
  .skill-tree-sidebar {
    border-right: 0;
    border-bottom: 1px solid var(--line, #e4e7ed);
  }
  .skill-domain-list {
    flex-direction: row;
    flex-wrap: wrap;
  }
  .skill-domain-item {
    width: auto;
  }
}
</style>
