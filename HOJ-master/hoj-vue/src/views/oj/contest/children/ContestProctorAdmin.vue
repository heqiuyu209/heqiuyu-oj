<template>
  <div class="proctor-admin">
    <div class="proctor-admin-head">
      <div>
        <h3>监考与防作弊风控面板</h3>
        <small>
          当前模式：{{ summary.proctorMode === 2 ? 'L2 插件监考' : summary.proctorMode === 1 ? 'L1 网页取证' : '未开启' }}
          · {{ summary.allowLocalIde ? '允许本地 IDE（不统计切屏与粘贴）' : '强制网页编码模式' }}
          · 风险分仅作复核排序参考，不自动处罚
        </small>
      </div>
      <el-button size="small" icon="el-icon-refresh" :loading="loading" @click="loadSummary">刷新</el-button>
    </div>

    <div class="proctor-kpi-grid">
      <div class="kpi-box"><span>监控人数</span><strong>{{ summary.totalMonitored }}</strong></div>
      <div class="kpi-box"><span>L2 插件在线</span><strong>{{ summary.onlineExtCount }}</strong></div>
      <div class="kpi-box is-warn"><span>关注 (30-59)</span><strong>{{ summary.warnRiskCount }}</strong></div>
      <div class="kpi-box is-high"><span>高危 (60+)</span><strong>{{ summary.highRiskCount }}</strong></div>
    </div>

    <el-table v-loading="loading" :data="summary.sessions" size="small" border empty-text="暂无监考会话记录">
      <el-table-column prop="username" label="选手" min-width="120" />
      <el-table-column label="风险分" width="95" align="center">
        <template slot-scope="{ row }">
          <el-tag size="small" :type="riskTagType(row.risk_score)" effect="dark">{{ row.risk_score }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column v-if="summary.proctorMode === 2" label="L2 插件" width="120" align="center">
        <template slot-scope="{ row }">
          <el-tag size="mini" :type="row.heartbeatAlive ? 'success' : 'danger'" effect="plain">
            {{ row.heartbeatAlive ? '在线' : '离线' }}
          </el-tag>
          <small v-if="row.heartbeat_gap_count" class="gap-warn">断 {{ row.heartbeat_gap_count }}次</small>
        </template>
      </el-table-column>
      <el-table-column prop="blacklist_hit_count" label="站外黑名单" width="100" align="center" />
      <el-table-column prop="internal_ai_attempts" label="站内AI越权" width="100" align="center" />
      <el-table-column v-if="!summary.allowLocalIde" label="切屏/大粘贴" width="120" align="center">
        <template slot-scope="{ row }">{{ row.blur_count }}次 / {{ row.large_paste_count }}次</template>
      </el-table-column>
      <el-table-column prop="ip_change_count" label="IP变更" width="80" align="center" />
      <el-table-column label="复核状态" width="105" align="center">
        <template slot-scope="{ row }">
          <el-tag size="mini" :type="reviewTagType(row.review_status)">{{ reviewLabel(row.review_status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="95" align="center">
        <template slot-scope="{ row }">
          <el-button type="text" size="small" @click="openDetail(row)">查看证据</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-drawer
      :title="activeUser ? activeUser.username + ' · 监考证据链' : '监考证据链'"
      :visible.sync="drawerVisible"
      size="min(780px, 94vw)"
      append-to-body
    >
      <div v-loading="detailLoading" class="detail-body">
        <div v-if="detail.session" class="review-card">
          <div class="review-row">
            <el-radio-group v-model="reviewForm.reviewStatus" size="mini">
              <el-radio-button label="PENDING">待复核</el-radio-button>
              <el-radio-button label="CLEARED">确认正常</el-radio-button>
              <el-radio-button label="SUSPECTED">高度存疑</el-radio-button>
              <el-radio-button label="PENALIZED">已作弊处理</el-radio-button>
            </el-radio-group>
            <el-button type="primary" size="mini" :loading="reviewSaving" @click="saveReview">保存复核</el-button>
          </div>
          <el-input v-model="reviewForm.reviewNote" size="small" placeholder="复核备注（可选）" maxlength="500" />
        </div>

        <el-tabs v-model="detailTab">
          <el-tab-pane :label="'行为时间轴 (' + detail.events.length + ')'" name="events">
            <el-table :data="detail.events" size="mini" border empty-text="暂无异常事件">
              <el-table-column label="时间" width="150">
                <template slot-scope="{ row }">{{ formatTime(row.created_at) }}</template>
              </el-table-column>
              <el-table-column label="级别" width="75" align="center">
                <template slot-scope="{ row }">
                  <el-tag size="mini" :type="row.severity === 'HIGH' ? 'danger' : row.severity === 'WARN' ? 'warning' : 'info'">
                    {{ row.severity }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="事件" width="125">
                <template slot-scope="{ row }">{{ eventLabel(row.event_type) }}</template>
              </el-table-column>
              <el-table-column label="详情">
                <template slot-scope="{ row }">{{ formatEventDetail(row) }}</template>
              </el-table-column>
            </el-table>
          </el-tab-pane>

          <el-tab-pane :label="'代码演进回放 (' + detail.snapshots.length + ')'" name="replay">
            <div v-if="!snapshotProblems.length" class="empty-tip">暂无代码演进快照。</div>
            <template v-else>
              <div class="replay-bar">
                <el-select v-model="selectedDisplayId" size="mini" style="width:120px" @change="snapshotIndex = 0">
                  <el-option v-for="pid in snapshotProblems" :key="pid" :label="'题目 ' + pid" :value="pid" />
                </el-select>
                <el-button size="mini" :disabled="snapshotIndex <= 0" @click="snapshotIndex--">上一帧</el-button>
                <span class="replay-pos">{{ snapshotIndex + 1 }} / {{ currentProblemSnapshots.length }}</span>
                <el-button size="mini" :disabled="snapshotIndex >= currentProblemSnapshots.length - 1" @click="snapshotIndex++">下一帧</el-button>
                <small v-if="currentSnapshot" class="replay-meta">
                  {{ formatTime(currentSnapshot.created_at) }} · {{ currentSnapshot.trigger_type }} · {{ currentSnapshot.char_count }} 字 ({{ currentSnapshot.delta_chars >= 0 ? '+' : '' }}{{ currentSnapshot.delta_chars }})
                </small>
              </div>
              <pre v-if="currentSnapshot" class="replay-code">{{ currentSnapshot.code_text }}</pre>
            </template>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-drawer>
  </div>
</template>

<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';

export default {
  name: 'ContestProctorAdmin',
  data() {
    return {
      loading: false,
      summary: {
        proctorMode: 0,
        allowLocalIde: false,
        totalMonitored: 0,
        onlineExtCount: 0,
        highRiskCount: 0,
        warnRiskCount: 0,
        sessions: [],
      },
      drawerVisible: false,
      detailLoading: false,
      activeUser: null,
      detailTab: 'events',
      detail: { session: null, events: [], snapshots: [] },
      reviewForm: { reviewStatus: 'PENDING', reviewNote: '' },
      reviewSaving: false,
      selectedDisplayId: '',
      snapshotIndex: 0,
    };
  },
  computed: {
    cid() {
      return Number(this.$route.params.contestID || 0);
    },
    snapshotProblems() {
      const set = new Set();
      (this.detail.snapshots || []).forEach(s => { if (s.display_id) set.add(s.display_id); });
      return Array.from(set);
    },
    currentProblemSnapshots() {
      return (this.detail.snapshots || []).filter(s => s.display_id === this.selectedDisplayId);
    },
    currentSnapshot() {
      return this.currentProblemSnapshots[this.snapshotIndex] || null;
    },
  },
  mounted() {
    this.loadSummary();
  },
  methods: {
    async loadSummary() {
      if (!this.cid) return;
      this.loading = true;
      try {
        this.summary = responseData(await api.contestProctorAdminSummary(this.cid));
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.loading = false;
      }
    },
    async openDetail(row) {
      this.activeUser = row;
      this.drawerVisible = true;
      this.detailLoading = true;
      this.detailTab = 'events';
      this.snapshotIndex = 0;
      try {
        const data = responseData(await api.contestProctorAdminDetail(this.cid, row.uid));
        this.detail = {
          session: data.session,
          events: data.events || [],
          snapshots: data.snapshots || [],
        };
        this.reviewForm = {
          reviewStatus: (data.session && data.session.review_status) || 'PENDING',
          reviewNote: (data.session && data.session.review_note) || '',
        };
        this.selectedDisplayId = this.snapshotProblems[0] || '';
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.detailLoading = false;
      }
    },
    async saveReview() {
      if (!this.activeUser) return;
      this.reviewSaving = true;
      try {
        await api.contestProctorAdminReview({
          cid: this.cid,
          uid: this.activeUser.uid,
          reviewStatus: this.reviewForm.reviewStatus,
          reviewNote: this.reviewForm.reviewNote,
        });
        this.$message.success('复核状态已保存');
        this.loadSummary();
      } catch (e) {
        this.$message.error(errorMessage(e));
      } finally {
        this.reviewSaving = false;
      }
    },
    riskTagType(score) {
      if (score >= 60) return 'danger';
      if (score >= 30) return 'warning';
      return 'info';
    },
    reviewTagType(st) {
      if (st === 'CLEARED') return 'success';
      if (st === 'SUSPECTED') return 'warning';
      if (st === 'PENALIZED') return 'danger';
      return 'info';
    },
    reviewLabel(st) {
      return { PENDING: '待复核', CLEARED: '正常', SUSPECTED: '存疑', PENALIZED: '已处理' }[st] || st;
    },
    eventLabel(type) {
      return {
        BLUR: '切屏失焦',
        PASTE: '大段粘贴',
        FILE_IMPORT: '导入代码文件',
        STATEMENT_COPY: '复制题面',
        BLACKLIST_TAB: '访问黑名单网页',
        HEARTBEAT_LOST: 'L2心跳断档',
        IP_CHANGED: 'IP 变更',
        INTERNAL_AI_ATTEMPT: '尝试站内AI',
      }[type] || type;
    },
    formatEventDetail(row) {
      let detail = {};
      if (row.detail_json) {
        try { detail = JSON.parse(row.detail_json); } catch (_) {}
      }
      if (row.event_type === 'BLACKLIST_TAB') {
        return `[${detail.category || 'WEB'}] ${detail.domain || ''} ${detail.title ? '· ' + detail.title : ''}`;
      }
      if (row.event_type === 'HEARTBEAT_LOST') {
        return `中断 ${row.duration_sec || detail.gapSec || 0} 秒后恢复（疑似中途关闭插件）`;
      }
      if (row.event_type === 'PASTE' || row.event_type === 'FILE_IMPORT') {
        return `题目 ${row.display_id || '-'} 一次性输入 ${row.char_count || 0} 字符`;
      }
      if (row.event_type === 'BLUR') {
        return `题目 ${row.display_id || '-'} 切出 ${row.duration_sec || 0} 秒`;
      }
      if (row.event_type === 'IP_CHANGED') {
        return `${detail.fromIp || ''} -> ${detail.toIp || ''}`;
      }
      if (row.event_type === 'INTERNAL_AI_ATTEMPT') {
        return `赛时尝试访问 ${detail.target || 'AI'}`;
      }
      return row.detail_json || '-';
    },
    formatTime(ts) {
      if (!ts) return '-';
      const d = new Date(ts);
      return Number.isNaN(d.getTime()) ? String(ts) : d.toLocaleString();
    },
  },
};
</script>

<style scoped>
.proctor-admin {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.proctor-admin-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}
.proctor-admin-head h3 {
  margin: 0 0 4px;
  font-size: 16px;
}
.proctor-admin-head small {
  color: var(--muted, #657c88);
  font-size: 12.5px;
}
.proctor-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.kpi-box {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.kpi-box span { font-size: 12px; color: var(--muted, #657c88); }
.kpi-box strong { font-size: 20px; color: var(--text, #233e4c); }
.kpi-box.is-warn strong { color: #c78b2a; }
.kpi-box.is-high strong { color: #cf524e; }
.gap-warn { display: block; color: #cf524e; font-size: 11px; margin-top: 2px; }
.detail-body { padding: 0 20px 24px; display: flex; flex-direction: column; gap: 14px; }
.review-card { padding: 12px; border-radius: 8px; background: var(--soft, #f4f8fa); border: 1px solid var(--line, #d8e5eb); display: flex; flex-direction: column; gap: 8px; }
.review-row { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; }
.replay-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 10px; }
.replay-pos { font-size: 12.5px; font-weight: 600; }
.replay-meta { font-size: 12px; color: var(--muted, #657c88); }
.replay-code { margin: 0; padding: 12px; border-radius: 8px; background: var(--soft, #f4f8fa); border: 1px solid var(--line, #d8e5eb); font-family: Consolas, Menlo, monospace; font-size: 12.5px; line-height: 1.5; max-height: 460px; overflow: auto; white-space: pre-wrap; }
.empty-tip { color: var(--muted, #657c88); font-size: 13px; padding: 16px 0; }
</style>
