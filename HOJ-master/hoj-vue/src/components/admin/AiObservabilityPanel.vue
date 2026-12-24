<template>
  <section class="ai-obs-panel">
    <div class="ai-obs-toolbar">
      <el-radio-group v-model="days" size="small" :disabled="loading" @change="load">
        <el-radio-button :label="7">近 7 天</el-radio-button>
        <el-radio-button :label="14">近 14 天</el-radio-button>
        <el-radio-button :label="30">近 30 天</el-radio-button>
      </el-radio-group>
      <el-button size="small" icon="el-icon-refresh" :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" class="ai-obs-alert" />

    <div v-if="summary" class="ai-obs-kpis">
      <div class="ai-obs-card">
        <span class="ai-obs-label">总调用量</span>
        <strong class="ai-obs-value">{{ summary.totals.calls }}</strong>
        <small>成功 {{ summary.totals.okCalls }} · 失败 {{ summary.totals.errorCalls }} · 拦截 {{ summary.totals.blockedCalls }}</small>
      </div>
      <div class="ai-obs-card">
        <span class="ai-obs-label">总 Token 消耗</span>
        <strong class="ai-obs-value">{{ totalTokens }}</strong>
        <small>缓存命中 {{ summary.totals.cachedInputTokens }} ({{ cacheHitPercent }}%)</small>
      </div>
      <div class="ai-obs-card">
        <span class="ai-obs-label">平均 RAG 耗时</span>
        <strong class="ai-obs-value">{{ summary.totals.avgRagMs }} ms</strong>
        <small>失败率 {{ percentText(summary.totals.failureRate) }}</small>
      </div>
      <div class="ai-obs-card">
        <span class="ai-obs-label">CBM 云朵采纳率</span>
        <strong class="ai-obs-value">{{ percentText(summary.cbmCloud.adoptionRate) }}</strong>
        <small>忽略率 {{ percentText(summary.cbmCloud.dismissRate) }} · 展示 {{ summary.cbmCloud.shown }}</small>
      </div>
    </div>

    <div v-if="summary" class="ai-obs-section">
      <h3>各场景性能与 Token 统计</h3>
      <el-table :data="summary.scenes" size="small" border empty-text="暂无调用记录">
        <el-table-column prop="scene" label="场景" width="110" />
        <el-table-column prop="totalCalls" label="调用量" width="80" align="right" />
        <el-table-column prop="blockedCalls" label="拦截" width="70" align="right" />
        <el-table-column label="失败率" width="80" align="right">
          <template slot-scope="scope">{{ percentText(scope.row.failureRate) }}</template>
        </el-table-column>
        <el-table-column prop="promptTokens" label="Prompt Tokens" width="120" align="right" />
        <el-table-column prop="completionTokens" label="Completion Tokens" width="135" align="right" />
        <el-table-column prop="p50Ms" label="P50 (ms)" width="90" align="right" />
        <el-table-column prop="p95Ms" label="P95 (ms)" width="90" align="right" />
        <el-table-column prop="avgRagMs" label="RAG 均值 (ms)" width="115" align="right" />
        <el-table-column label="TTFT 均值 (ms)" min-width="115" align="right">
          <template slot-scope="scope">{{ scope.row.avgTtftMs === null ? '-' : scope.row.avgTtftMs }}</template>
        </el-table-column>
      </el-table>
    </div>

    <div v-if="summary" class="ai-obs-grid">
      <div class="ai-obs-section">
        <h3>风控与拦截分布</h3>
        <el-table :data="summary.guardDistribution" size="small" border empty-text="暂无记录">
          <el-table-column prop="guardDecision" label="决策" width="110" />
          <el-table-column prop="ruleCode" label="规则码" min-width="160" />
          <el-table-column prop="count" label="次数" width="80" align="right" />
        </el-table>
      </div>
      <div class="ai-obs-section">
        <h3>每日调用与 Token 趋势</h3>
        <el-table :data="dailyRows" size="small" border empty-text="暂无记录">
          <el-table-column prop="day" label="日期" width="110" />
          <el-table-column prop="calls" label="调用" width="70" align="right" />
          <el-table-column label="Token" min-width="160">
            <template slot-scope="scope">
              <div class="ai-obs-bar-wrap">
                <div class="ai-obs-bar" :style="{ width: barWidth(scope.row.totalTokens) }"></div>
                <span>{{ scope.row.totalTokens }}</span>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>
  </section>
</template>

<script>
import api from '@/common/api';
import { errorMessage, responseData } from '@/common/objective';

export default {
  name: 'AiObservabilityPanel',
  data() {
    return {
      days: 7,
      loading: false,
      error: '',
      summary: null,
    };
  },
  computed: {
    totalTokens() {
      if (!this.summary || !this.summary.totals) return 0;
      return (this.summary.totals.promptTokens || 0) + (this.summary.totals.completionTokens || 0);
    },
    cacheHitPercent() {
      if (!this.summary || !this.summary.totals || !this.summary.totals.promptTokens) return '0.0';
      return ((this.summary.totals.cachedInputTokens || 0) * 100 / this.summary.totals.promptTokens).toFixed(1);
    },
    dailyRows() {
      if (!this.summary || !Array.isArray(this.summary.dailyTrend)) return [];
      const merged = {};
      for (let i = 0; i < this.summary.dailyTrend.length; i++) {
        const row = this.summary.dailyTrend[i];
        if (!merged[row.day]) merged[row.day] = { day: row.day, calls: 0, totalTokens: 0 };
        merged[row.day].calls += row.calls || 0;
        merged[row.day].totalTokens += row.totalTokens || 0;
      }
      return Object.keys(merged).sort().map(key => merged[key]);
    },
    maxDailyTokens() {
      let max = 0;
      for (let i = 0; i < this.dailyRows.length; i++) {
        if (this.dailyRows[i].totalTokens > max) max = this.dailyRows[i].totalTokens;
      }
      return max || 1;
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      if (this.loading) return;
      this.loading = true;
      this.error = '';
      try {
        const data = responseData(await api.adminGetAiObservabilitySummary(this.days));
        if (!this._isDestroyed) this.summary = data;
      } catch (err) {
        if (!this._isDestroyed) this.error = errorMessage(err);
      } finally {
        if (!this._isDestroyed) this.loading = false;
      }
    },
    percentText(rate) {
      const value = Number(rate || 0) * 100;
      return value.toFixed(1) + '%';
    },
    barWidth(tokens) {
      const pct = Math.min(100, Math.round((tokens || 0) * 100 / this.maxDailyTokens));
      return pct + '%';
    },
  },
};
</script>

<style scoped>
.ai-obs-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
}
.ai-obs-alert {
  margin-bottom: 14px;
}
.ai-obs-kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 12px;
  margin-bottom: 18px;
}
.ai-obs-card {
  border: 1px solid var(--line, #ebeef5);
  border-radius: 8px;
  padding: 14px;
  background: var(--surface, #fff);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.ai-obs-label {
  font-size: 12px;
  color: var(--muted, #606266);
}
.ai-obs-value {
  font-size: 22px;
  color: var(--text, #303133);
}
.ai-obs-card small {
  font-size: 12px;
  color: var(--muted, #909399);
}
.ai-obs-section {
  margin-bottom: 18px;
}
.ai-obs-section h3 {
  margin: 0 0 10px;
  font-size: 14px;
  color: var(--text, #303133);
}
.ai-obs-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(340px, 1fr));
  gap: 14px;
}
.ai-obs-bar-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ai-obs-bar {
  height: 8px;
  border-radius: 4px;
  background: #409eff;
  min-width: 2px;
}
</style>
