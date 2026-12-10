<template>
  <section class="user-compare">
    <header class="compare-header">
      <div>
        <h1>多人训练对比</h1>
        <p>对比 2–4 位同学的提交热力图、知识点能力、比赛 Rating 曲线与互补题目，并支持 AI 对比分析。</p>
      </div>
      <div class="compare-nav-links">
        <router-link to="/rank/contest">比赛 Rating 榜</router-link>
        <router-link to="/problem">前往题库</router-link>
      </div>
    </header>

    <el-card shadow="never" class="compare-picker-card">
      <div class="picker-row">
        <el-select
          v-model="pendingPick"
          filterable
          remote
          clearable
          reserve-keyword
          size="small"
          placeholder="输入用户名或昵称搜索添加（最多 4 人）"
          :remote-method="searchUsers"
          :loading="searching"
          :disabled="selectedUsers.length >= 4"
          class="picker-select"
          @focus="searchUsers('')"
          @change="addUser"
        >
          <el-option
            v-for="item in searchResults"
            :key="item.uid"
            :label="item.username + (item.nickname ? ' (' + item.nickname + ')' : '')"
            :value="item.username"
            :disabled="selectedUsers.includes(item.username)"
          />
        </el-select>
        <el-button size="small" type="primary" :loading="loading" :disabled="!selectedUsers.length" @click="loadCompare">
          刷新对比
        </el-button>
      </div>

      <div class="selected-chips">
        <span
          v-for="(name, idx) in selectedUsers"
          :key="name"
          class="user-chip"
          :style="{ '--chip-color': seriesColor(idx) }"
        >
          <span class="chip-dot"></span>
          <router-link :to="{ name: 'UserHome', query: { username: name } }">{{ name }}</router-link>
          <button type="button" class="chip-remove" :aria-label="'移除 ' + name" @click="removeUser(name)">×</button>
        </span>
        <span v-if="selectedUsers.length < 2" class="muted-hint">
          请至少添加 2 位用户开始对比（当前 {{ selectedUsers.length }} 位）。
        </span>
      </div>

      <div v-if="users.length" class="controls-row">
        <div class="source-tabs" role="group" aria-label="数据来源">
          <button
            v-for="opt in sourceOptions"
            :key="opt.value"
            type="button"
            :aria-pressed="source === opt.value"
            @click="selectSource(opt.value)"
          >{{ opt.label }}</button>
        </div>
        <div class="metric-tabs" role="group" aria-label="雷达图指标">
          <button
            type="button"
            :aria-pressed="metric === 'coverage'"
            @click="metric = 'coverage'"
          >编程覆盖题数</button>
          <button
            type="button"
            :disabled="difficultyDisabled"
            :aria-pressed="metric === 'difficulty'"
            @click="metric = 'difficulty'"
          >通过难度 P75</button>
        </div>
      </div>
    </el-card>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="compare-alert" />

    <div v-if="loading" v-loading="true" class="compare-loading">正在加载对比数据…</div>

    <template v-else-if="users.length">
      <!-- 1. 热力图与活跃度 -->
      <section class="compare-section">
        <div class="section-head">
          <h2>近一年训练热力图与节奏</h2>
          <span class="muted-hint">统计近 30 天 / 90 天 / 365 天活跃情况及连续打卡</span>
        </div>
        <div class="heatmap-grid">
          <el-card v-for="(u, idx) in users" :key="u.uid" shadow="never" class="heatmap-card">
            <div class="heatmap-user-head">
              <div class="user-ident">
                <span class="series-dot" :style="{ background: seriesColor(idx) }"></span>
                <router-link :to="{ name: 'UserHome', query: { uid: u.uid } }" class="user-link">{{ u.username }}</router-link>
                <small v-if="u.nickname" class="muted-hint">{{ u.nickname }}</small>
              </div>
              <span class="solved-pill">公开 AC {{ u.publicSolvedCount }} 题</span>
            </div>
            <div class="heat-metrics">
              <div><strong>{{ u.heatmap.activeDays30 }}</strong><span>近30天活跃</span></div>
              <div><strong>{{ u.heatmap.activeDays365 }}</strong><span>近一年活跃</span></div>
              <div><strong>{{ u.heatmap.currentStreak }}</strong><span>当前连胜</span></div>
              <div><strong>{{ u.heatmap.longestStreak }}</strong><span>最长连胜</span></div>
              <div><strong>{{ u.heatmap.submissions30 }}</strong><span>近30天提交</span></div>
            </div>
            <div class="heatmap-wrap">
              <calendar-heatmap
                :values="u.heatmap.dataList || []"
                :end-date="u.heatmap.endDate"
                :tooltip-unit="$t('m.Calendar_Tooltip_Uint')"
                :locale="calendarHeatLocale"
                :range-color="['rgb(218, 226, 239)', '#9be9a8', '#40c463', '#30a14e', '#216e39']"
              />
            </div>
          </el-card>
        </div>
      </section>

      <!-- 2. 知识点能力雷达 & 对比表 -->
      <section class="compare-section">
        <div class="section-head">
          <h2>知识点能力雷达与明细</h2>
          <span class="muted-hint">{{ metric === 'difficulty' ? '展示各知识方向已通过难度 P75（不同平台难度不混算）' : '展示各知识方向已通过不同题目数' }}</span>
        </div>
        <el-card shadow="never">
          <div v-if="!axesList.length" class="empty-block">暂无知识点分类数据。</div>
          <div v-else class="radar-layout">
            <figure class="radar-figure">
              <svg viewBox="0 0 480 410" role="img" aria-label="多人知识点能力对比雷达图">
                <polygon v-for="ring in 4" :key="'ring-' + ring" :points="ringPoints(ring / 4)" class="radar-ring" />
                <g v-for="(axis, aIdx) in axesList" :key="'axis-' + axis.code">
                  <line x1="240" y1="200" :x2="point(aIdx, 1).x" :y2="point(aIdx, 1).y" class="radar-spoke" />
                  <text :x="point(aIdx, 1.24).x" :y="point(aIdx, 1.24).y" text-anchor="middle" class="axis-label">
                    {{ axis.name }}
                  </text>
                </g>
                <text v-for="ring in 4" :key="'scale-' + ring" x="246" :y="200 - 130 * ring / 4" class="scale-label">
                  {{ Math.round(radarMax * ring / 4) }}
                </text>
                <g v-for="(series, uIdx) in radarSeries" :key="series.uid">
                  <polygon
                    v-if="series.complete"
                    :points="series.polygonPoints"
                    :style="{ fill: hexAlpha(series.color, 0.14), stroke: series.color }"
                    class="radar-area"
                  />
                  <path
                    v-else-if="series.pathData"
                    :d="series.pathData"
                    :style="{ stroke: series.color }"
                    class="radar-path"
                  />
                  <circle
                    v-for="pt in series.dots"
                    :key="series.uid + '-' + pt.code"
                    :cx="pt.x"
                    :cy="pt.y"
                    r="3.8"
                    :style="{ fill: series.color }"
                    class="radar-dot"
                  >
                    <title>{{ series.username }} · {{ pt.name }}: {{ pt.raw }}</title>
                  </circle>
                </g>
              </svg>
              <div class="radar-legend">
                <span v-for="(u, idx) in users" :key="u.uid">
                  <i :style="{ background: seriesColor(idx) }"></i>{{ u.username }}
                </span>
              </div>
            </figure>

            <div class="radar-table-wrap">
              <table class="compare-table">
                <thead>
                  <tr>
                    <th>知识方向</th>
                    <th v-for="(u, idx) in users" :key="u.uid">
                      <span class="series-dot" :style="{ background: seriesColor(idx) }"></span>{{ u.username }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="axis in axesList" :key="axis.code">
                    <th scope="row">{{ axis.name }}</th>
                    <td v-for="u in users" :key="u.uid" :class="{ 'is-leader': isAxisLeader(u.uid, axis.code) }">
                      <template v-if="axisCell(u, axis.code)">
                        <strong>{{ metric === 'difficulty' ? (axisCell(u, axis.code).representativeRating === null ? '—' : axisCell(u, axis.code).representativeRating) : axisCell(u, axis.code).solved }}</strong>
                        <small>
                          {{ axisCell(u, axis.code).solved }}/{{ axisCell(u, axis.code).attempted }} 题
                          <template v-if="metric === 'difficulty' && axisCell(u, axis.code).ratedSolved < 3"> · 样本不足</template>
                        </small>
                      </template>
                      <span v-else class="muted-hint">—</span>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
        </el-card>
      </section>

      <!-- 3. 站内比赛 Rating 曲线叠加 -->
      <section class="compare-section">
        <div class="section-head">
          <h2>站内比赛 Rating 走势</h2>
          <span class="muted-hint">仅展示站内正式计分赛记录</span>
        </div>
        <el-card shadow="never">
          <div class="rating-cards">
            <div v-for="(u, idx) in users" :key="u.uid" class="rating-mini-card">
              <div class="user-ident">
                <span class="series-dot" :style="{ background: seriesColor(idx) }"></span>
                <strong>{{ u.username }}</strong>
              </div>
              <div class="rating-vals">
                <span>当前 <b>{{ u.rating && u.rating.contestRating != null ? u.rating.contestRating : '未定级' }}</b></span>
                <span>最高 <b>{{ u.rating && u.rating.contestPeak != null ? u.rating.contestPeak : '—' }}</b></span>
                <span>场次 <b>{{ u.rating && u.rating.contestCount != null ? u.rating.contestCount : 0 }}</b></span>
              </div>
            </div>
          </div>
          <div v-if="!ratingChart.hasPoints" class="empty-block">所选成员暂无站内比赛计分记录。</div>
          <svg v-else viewBox="0 0 760 240" class="rating-svg" role="img" aria-label="站内比赛 Rating 对比曲线">
            <g v-for="tick in ratingChart.yTicks" :key="tick.val">
              <line x1="48" :y1="tick.y" x2="736" :y2="tick.y" class="chart-grid" />
              <text x="40" :y="tick.y + 4" text-anchor="end" class="chart-axis-text">{{ tick.val }}</text>
            </g>
            <g v-for="series in ratingChart.series" :key="series.uid">
              <path v-if="series.path" :d="series.path" fill="none" :stroke="series.color" stroke-width="2.2" />
              <circle
                v-for="(pt, pIdx) in series.points"
                :key="series.uid + '-' + pIdx"
                :cx="pt.x"
                :cy="pt.y"
                r="3.8"
                :fill="series.color"
              >
                <title>{{ series.username }} · {{ pt.title }}: {{ pt.rating }} ({{ pt.delta >= 0 ? '+' + pt.delta : pt.delta }})</title>
              </circle>
            </g>
            <text x="48" y="232" class="chart-axis-text">{{ ratingChart.minDateLabel }}</text>
            <text x="736" y="232" text-anchor="end" class="chart-axis-text">{{ ratingChart.maxDateLabel }}</text>
          </svg>
        </el-card>
      </section>

      <!-- 4. 互补差异题单 -->
      <section v-if="users.length >= 2" class="compare-section">
        <div class="section-head">
          <h2>互补差异题单（共同通过 {{ commonSolvedCount }} 题）</h2>
          <span class="muted-hint">列出其他对比成员已 AC、当前成员尚未 AC 的公开题目，方便互补补题</span>
        </div>
        <el-card shadow="never">
          <el-tabs v-model="complementaryTab">
            <el-tab-pane v-for="u in users" :key="u.uid" :label="u.username + ' 待补 (' + (u.exclusiveToOthers || []).length + ')'" :name="u.uid">
              <el-table :data="u.exclusiveToOthers || []" size="small" empty-text="其他成员暂无比 TA 多出的公开 AC 题（或样本都在同一集合）">
                <el-table-column label="题号" width="130">
                  <template slot-scope="{ row }">
                    <router-link :to="{ name: 'ProblemDetails', params: { problemID: row.problemId } }" class="problem-link">
                      {{ row.problemId }}
                    </router-link>
                  </template>
                </el-table-column>
                <el-table-column prop="title" label="题目" min-width="200" />
                <el-table-column label="难度" width="100">
                  <template slot-scope="{ row }">{{ difficultyLabel(row.difficulty) }}</template>
                </el-table-column>
                <el-table-column label="已通过队友" min-width="160">
                  <template slot-scope="{ row }">{{ (row.solvedBy || []).join('、') }}</template>
                </el-table-column>
              </el-table>
            </el-tab-pane>
          </el-tabs>
        </el-card>
      </section>

      <!-- 5. AI 对比分析 -->
      <section v-if="users.length >= 2" class="compare-section">
        <div class="section-head">
          <h2>AI 对比分析</h2>
          <span class="muted-hint">仅基于上方公开训练记录生成，比赛期间由服务端禁用</span>
        </div>
        <el-card shadow="never">
          <div v-if="!isAuthenticated" class="ai-notice">
            登录后可使用你个人配置的模型对当前成员生成对比分析。
          </div>
          <div v-else-if="aiSettings && aiSettings.contestBlocked" class="ai-notice is-warn">
            比赛或受限答题期间已禁用 AI 分析。
          </div>
          <div v-else-if="aiSettings && !aiSettings.configured" class="ai-notice">
            尚未配置模型。请先在页面右下角「AI 助教 → 设置」配置 API 地址、模型与 Key。
          </div>
          <template v-else>
            <div class="ai-controls">
              <el-input
                v-model="aiFocus"
                size="small"
                maxlength="200"
                clearable
                placeholder="可选分析侧重点，例如：ICPC 三人组队分工与短板补齐建议"
              />
              <el-button type="primary" size="small" :loading="aiLoading" @click="runAiAnalyze">
                生成 AI 对比分析
              </el-button>
            </div>
            <p v-if="aiSettings && aiSettings.model" class="muted-hint ai-model-line">
              当前模型：{{ aiSettings.model }}（来源范围：{{ sourceLabel }}）
            </p>
            <el-alert v-if="aiError" :title="aiError" type="error" :closable="false" class="compare-alert" />
            <div v-if="aiReply" class="ai-result">
              <Markdown :is-avoid-xss="true" :content="aiReply" />
            </div>
          </template>
        </el-card>
      </section>
    </template>
  </section>
</template>

<script>
import { mapGetters } from 'vuex';
import api from '@/common/api';
import { PROBLEM_LEVEL } from '@/common/constants';
import { responseData, errorMessage } from '@/common/objective';
import Markdown from '@/components/oj/common/Markdown';
import 'vue-calendar-heatmap/dist/vue-calendar-heatmap.css';
import { CalendarHeatmap } from 'vue-calendar-heatmap';

const SERIES_COLORS = ['#2086a2', '#d97706', '#7c3aed', '#059669'];
const SOURCE_OPTIONS = [
  { value: 'ALL', label: '综合覆盖' },
  { value: 'HOJ', label: '本站' },
  { value: 'CODEFORCES', label: 'Codeforces' },
  { value: 'ATCODER', label: 'AtCoder' },
  { value: 'NOWCODER', label: '牛客' },
];

export default {
  name: 'UserCompare',
  components: { CalendarHeatmap, Markdown },
  data: () => ({
    pendingPick: '',
    searchResults: [],
    searching: false,
    selectedUsers: [],
    users: [],
    commonSolvedCount: 0,
    loading: false,
    error: '',
    source: 'ALL',
    metric: 'coverage',
    complementaryTab: '',
    requestToken: 0,
    autoSeeded: false,
    skipRouteSync: false,
    aiSettings: null,
    aiFocus: '',
    aiLoading: false,
    aiError: '',
    aiReply: '',
  }),
  computed: {
    ...mapGetters(['isAuthenticated', 'userInfo']),
    sourceOptions: () => SOURCE_OPTIONS,
    sourceLabel() {
      const hit = SOURCE_OPTIONS.find(o => o.value === this.source);
      return hit ? hit.label : this.source;
    },
    calendarHeatLocale() {
      return {
        months: [
          this.$i18n.t('m.Jan'), this.$i18n.t('m.Feb'), this.$i18n.t('m.Mar'), this.$i18n.t('m.Apr'),
          this.$i18n.t('m.May'), this.$i18n.t('m.Jun'), this.$i18n.t('m.Jul'), this.$i18n.t('m.Aug'),
          this.$i18n.t('m.Sep'), this.$i18n.t('m.Oct'), this.$i18n.t('m.Nov'), this.$i18n.t('m.Dec'),
        ],
        days: [
          this.$i18n.t('m.Sun'), this.$i18n.t('m.Mon'), this.$i18n.t('m.Tue'), this.$i18n.t('m.Wed'),
          this.$i18n.t('m.Thu'), this.$i18n.t('m.Fri'), this.$i18n.t('m.Sat'),
        ],
        on: this.$i18n.t('m.on'),
        less: this.$i18n.t('m.Less'),
        more: this.$i18n.t('m.More'),
      };
    },
    difficultyDisabled() {
      return !this.users.some(u => {
        const view = this.userView(u);
        return view && !view.coverageOnly;
      });
    },
    axesList() {
      if (!this.users.length) return [];
      const view = this.userView(this.users[0]);
      return view && Array.isArray(view.axes) ? view.axes : [];
    },
    radarMax() {
      let max = 0;
      for (const u of this.users) {
        const view = this.userView(u);
        if (!view || !Array.isArray(view.axes)) continue;
        for (const axis of view.axes) {
          const val = this.axisValue(axis);
          if (val !== null && val > max) max = val;
        }
      }
      return this.metric === 'difficulty' ? Math.max(2000, Math.ceil(max / 500) * 500) : Math.max(4, Math.ceil(max / 4) * 4);
    },
    radarSeries() {
      if (!this.axesList.length) return [];
      return this.users.map((u, idx) => {
        const view = this.userView(u);
        const axes = view && Array.isArray(view.axes) ? view.axes : [];
        const color = this.seriesColor(idx);
        const values = this.axesList.map(baseAxis => {
          const found = axes.find(a => a.code === baseAxis.code);
          return found ? this.axisValue(found) : null;
        });
        const complete = values.length > 0 && values.every(v => v !== null);
        const polygonPoints = complete
          ? values.map((v, aIdx) => this.coordinate(aIdx, v / this.radarMax)).join(' ')
          : '';
        const pathData = !complete
          ? values.map((v, aIdx) => {
            const nextIdx = (aIdx + 1) % values.length;
            if (v === null || values[nextIdx] === null) return '';
            return 'M' + this.coordinate(aIdx, v / this.radarMax) + 'L' + this.coordinate(nextIdx, values[nextIdx] / this.radarMax);
          }).join(' ')
          : '';
        const dots = [];
        values.forEach((v, aIdx) => {
          if (v === null) return;
          const p = this.point(aIdx, v / this.radarMax);
          dots.push({ code: this.axesList[aIdx].code, name: this.axesList[aIdx].name, x: p.x, y: p.y, raw: v });
        });
        return { uid: u.uid, username: u.username, color, complete, polygonPoints, pathData, dots };
      });
    },
    ratingChart() {
      const seriesRaw = this.users.map((u, idx) => {
        const hist = u.rating && Array.isArray(u.rating.history) ? [...u.rating.history] : [];
        hist.sort((a, b) => new Date(a.occurredAt).getTime() - new Date(b.occurredAt).getTime());
        return {
          uid: u.uid,
          username: u.username,
          color: this.seriesColor(idx),
          points: hist.filter(item => Number.isFinite(Number(item.rating)) && item.occurredAt),
        };
      });
      const all = seriesRaw.reduce((acc, s) => acc.concat(s.points), []);
      if (!all.length) return { hasPoints: false, yTicks: [], series: [] };

      const times = all.map(p => new Date(p.occurredAt).getTime());
      const ratings = all.map(p => Number(p.rating));
      const minT = Math.min(...times);
      const maxT = Math.max(...times);
      const minR = Math.floor((Math.min(...ratings) - 80) / 100) * 100;
      const maxR = Math.ceil((Math.max(...ratings) + 80) / 100) * 100;
      const spanT = Math.max(1, maxT - minT);
      const spanR = Math.max(100, maxR - minR);

      const xOf = t => (maxT === minT ? 392 : 48 + ((t - minT) / spanT) * 688);
      const yOf = r => 18 + (1 - (r - minR) / spanR) * 186;

      const yTicks = [];
      for (let i = 0; i <= 4; i++) {
        const val = Math.round(minR + (spanR * i) / 4);
        yTicks.push({ val, y: yOf(val) });
      }
      const series = seriesRaw.map(s => {
        const pts = s.points.map(item => ({
          x: xOf(new Date(item.occurredAt).getTime()),
          y: yOf(Number(item.rating)),
          rating: Number(item.rating),
          delta: Number(item.delta || 0),
          title: item.title || '',
        }));
        const path = pts.length > 1
          ? pts.map((pt, idx) => (idx === 0 ? 'M' : 'L') + pt.x.toFixed(1) + ',' + pt.y.toFixed(1)).join(' ')
          : '';
        return { uid: s.uid, username: s.username, color: s.color, points: pts, path };
      });
      return {
        hasPoints: true,
        yTicks,
        series,
        minDateLabel: new Date(minT).toLocaleDateString(),
        maxDateLabel: new Date(maxT).toLocaleDateString(),
      };
    },
  },
  watch: {
    '$route.query.u': {
      immediate: true,
      handler(val) {
        this.syncFromRoute(val);
      },
    },
    isAuthenticated(authed) {
      if (authed) this.loadAiSettings();
      else this.aiSettings = null;
    },
  },
  mounted() {
    if (this.isAuthenticated) this.loadAiSettings();
  },
  beforeDestroy() {
    this.requestToken++;
  },
  methods: {
    seriesColor(idx) {
      return SERIES_COLORS[idx % SERIES_COLORS.length];
    },
    hexAlpha(hex, alpha) {
      const clean = hex.replace('#', '');
      const r = parseInt(clean.slice(0, 2), 16);
      const g = parseInt(clean.slice(2, 4), 16);
      const b = parseInt(clean.slice(4, 6), 16);
      return `rgba(${r}, ${g}, ${b}, ${alpha})`;
    },
    syncFromRoute(raw) {
      if (this.skipRouteSync) {
        this.skipRouteSync = false;
        return;
      }
      let list = typeof raw === 'string' && raw.trim()
        ? raw.split(',').map(s => s.trim()).filter(Boolean).slice(0, 4)
        : [];
      if (!list.length && !this.autoSeeded && this.isAuthenticated && this.userInfo && this.userInfo.username) {
        list = [this.userInfo.username];
      }
      if (list.length) this.autoSeeded = true;
      const same = list.length === this.selectedUsers.length && list.every((v, i) => v === this.selectedUsers[i]);
      if (same && this.users.length) return;
      this.selectedUsers = list;
      if (list.length) this.loadCompare();
      else {
        this.users = [];
        this.commonSolvedCount = 0;
      }
    },
    pushQueryUsers() {
      const nextU = this.selectedUsers.join(',');
      if ((this.$route.query.u || '') !== nextU) {
        this.skipRouteSync = true;
        this.$router.replace({ name: 'UserCompare', query: nextU ? { u: nextU } : {} }).catch(() => {
          this.skipRouteSync = false;
        });
      }
    },
    async searchUsers(keyword) {
      this.searching = true;
      try {
        this.searchResults = responseData(await api.searchCompareUsers(keyword || ''));
      } catch (_) {
        this.searchResults = [];
      } finally {
        this.searching = false;
      }
    },
    addUser(username) {
      this.pendingPick = '';
      if (!username || this.selectedUsers.includes(username) || this.selectedUsers.length >= 4) return;
      this.autoSeeded = true;
      this.selectedUsers = [...this.selectedUsers, username];
      this.aiReply = '';
      this.aiError = '';
      this.pushQueryUsers();
      this.loadCompare();
    },
    removeUser(username) {
      this.autoSeeded = true;
      this.selectedUsers = this.selectedUsers.filter(u => u !== username);
      this.aiReply = '';
      this.aiError = '';
      this.pushQueryUsers();
      if (this.selectedUsers.length) this.loadCompare();
      else {
        this.users = [];
        this.commonSolvedCount = 0;
      }
    },
    async loadCompare() {
      if (!this.selectedUsers.length) return;
      const token = ++this.requestToken;
      this.loading = true;
      this.error = '';
      try {
        const data = responseData(await api.learningCompare(this.selectedUsers));
        if (token !== this.requestToken) return;
        this.users = Array.isArray(data.users) ? data.users : [];
        this.commonSolvedCount = Number(data.commonSolvedCount || 0);
        if (this.users.length) {
          if (!this.users.some(u => u.uid === this.complementaryTab)) {
            this.complementaryTab = this.users[0].uid;
          }
          if (this.difficultyDisabled && this.metric === 'difficulty') {
            this.metric = 'coverage';
          }
        }
      } catch (e) {
        if (token === this.requestToken) this.error = errorMessage(e);
      } finally {
        if (token === this.requestToken) this.loading = false;
      }
    },
    selectSource(src) {
      this.source = src;
      if (this.difficultyDisabled && this.metric === 'difficulty') {
        this.metric = 'coverage';
      }
    },
    userView(u) {
      if (!u || !u.evidence) return null;
      if (this.source === 'ALL') return u.evidence.combined || null;
      const list = Array.isArray(u.evidence.sources) ? u.evidence.sources : [];
      return list.find(item => item.source === this.source) || null;
    },
    axisCell(u, code) {
      const view = this.userView(u);
      if (!view || !Array.isArray(view.axes)) return null;
      return view.axes.find(a => a.code === code) || null;
    },
    axisValue(axis) {
      if (!axis) return null;
      return this.metric === 'difficulty' ? axis.representativeRating : axis.solved;
    },
    isAxisLeader(uid, code) {
      if (this.users.length < 2) return false;
      let best = -1;
      let leaders = 0;
      let mine = null;
      for (const u of this.users) {
        const cell = this.axisCell(u, code);
        const val = this.axisValue(cell);
        if (val === null || val <= 0) continue;
        if (val > best) {
          best = val;
          leaders = 1;
        } else if (val === best) {
          leaders++;
        }
        if (u.uid === uid) mine = val;
      }
      return mine !== null && mine === best && leaders === 1;
    },
    point(index, ratio) {
      const count = Math.max(1, this.axesList.length);
      const angle = (index * Math.PI * 2) / count - Math.PI / 2;
      return { x: 240 + Math.cos(angle) * 130 * ratio, y: 200 + Math.sin(angle) * 130 * ratio };
    },
    coordinate(index, ratio) {
      const p = this.point(index, ratio);
      return p.x.toFixed(1) + ',' + p.y.toFixed(1);
    },
    ringPoints(ratio) {
      return this.axesList.map((_, idx) => this.coordinate(idx, ratio)).join(' ');
    },
    difficultyLabel(level) {
      const entry = PROBLEM_LEVEL && PROBLEM_LEVEL[level];
      return entry ? entry.name : '未知';
    },
    async loadAiSettings() {
      try {
        this.aiSettings = responseData(await api.aiSettings());
      } catch (_) {
        this.aiSettings = null;
      }
    },
    async runAiAnalyze() {
      if (this.aiLoading || this.users.length < 2 || !this.aiSettings || !this.aiSettings.configured) return;
      this.aiLoading = true;
      this.aiError = '';
      try {
        const res = responseData(await api.aiCompareAnalyze({
          uids: this.users.map(u => u.uid),
          source: this.source,
          focus: this.aiFocus,
          modelFingerprint: this.aiSettings.fingerprint,
        }));
        this.aiReply = res.content || '';
      } catch (e) {
        this.aiError = errorMessage(e);
      } finally {
        this.aiLoading = false;
      }
    },
  },
};
</script>

<style scoped>
.user-compare {
  padding: 24px 28px 48px;
  color: var(--text);
  max-width: 1320px;
  margin: 0 auto;
}
.compare-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}
.compare-header h1 {
  margin: 0 0 6px;
  font-size: 26px;
}
.compare-header p,
.muted-hint {
  margin: 0;
  color: var(--muted);
  font-size: 13px;
}
.compare-nav-links {
  display: flex;
  gap: 14px;
  font-size: 13px;
}
.compare-nav-links a,
.user-link,
.problem-link {
  color: var(--accent);
  text-decoration: none;
  font-weight: 600;
}
.compare-nav-links a:hover,
.user-link:hover,
.problem-link:hover {
  text-decoration: underline;
}
.compare-picker-card {
  margin-bottom: 18px;
}
.picker-row {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.picker-select {
  flex: 1 1 280px;
  max-width: 440px;
}
.selected-chips {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
  margin-top: 12px;
}
.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid var(--chip-color);
  background: var(--soft);
  font-size: 13px;
}
.user-chip a {
  color: var(--text);
  text-decoration: none;
  font-weight: 600;
}
.chip-dot,
.series-dot {
  display: inline-block;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: var(--chip-color, var(--accent));
}
.series-dot {
  margin-right: 6px;
}
.chip-remove {
  border: 0;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  font-size: 15px;
  line-height: 1;
  padding: 0 2px;
}
.controls-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.source-tabs,
.metric-tabs {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.source-tabs button,
.metric-tabs button {
  border: 1px solid var(--line);
  background: var(--soft);
  color: var(--muted);
  border-radius: 6px;
  padding: 5px 12px;
  font: inherit;
  font-size: 12.5px;
  cursor: pointer;
}
.source-tabs button[aria-pressed='true'],
.metric-tabs button[aria-pressed='true'] {
  color: var(--accent);
  border-color: var(--accent);
  background: var(--panel);
  font-weight: 600;
}
.metric-tabs button:disabled {
  opacity: 0.45;
  cursor: default;
}
.compare-loading {
  min-height: 180px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--muted);
}
.compare-alert {
  margin-bottom: 14px;
}
.compare-section {
  margin-top: 22px;
}
.section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.section-head h2 {
  margin: 0;
  font-size: 18px;
}
.heatmap-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(360px, 1fr));
  gap: 14px;
}
.heatmap-user-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.user-ident {
  display: flex;
  align-items: center;
  gap: 6px;
}
.solved-pill {
  font-size: 12px;
  color: var(--muted);
}
.heat-metrics {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 6px;
  padding: 8px 0;
  margin-bottom: 8px;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
  text-align: center;
}
.heat-metrics strong {
  display: block;
  font-size: 16px;
  color: var(--text);
}
.heat-metrics span {
  display: block;
  font-size: 11px;
  color: var(--muted);
}
.heatmap-wrap {
  overflow-x: auto;
}
.radar-layout {
  display: grid;
  grid-template-columns: minmax(280px, 440px) minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}
.radar-figure {
  margin: 0;
}
.radar-figure svg {
  display: block;
  width: 100%;
}
.radar-ring {
  fill: none;
  stroke: var(--line);
}
.radar-spoke {
  stroke: var(--line);
}
.axis-label {
  fill: var(--text);
  font-size: 12.5px;
}
.scale-label {
  fill: var(--muted);
  font-size: 10.5px;
}
.radar-area {
  stroke-width: 2;
}
.radar-path {
  fill: none;
  stroke-width: 2;
}
.radar-dot {
  stroke: var(--panel, #fff);
  stroke-width: 1.5;
}
.radar-legend {
  display: flex;
  gap: 14px;
  justify-content: center;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12.5px;
}
.radar-legend i {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  margin-right: 5px;
}
.radar-table-wrap {
  overflow-x: auto;
}
.compare-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}
.compare-table th,
.compare-table td {
  padding: 9px 8px;
  border-bottom: 1px solid var(--line);
  text-align: left;
  white-space: nowrap;
}
.compare-table td small {
  display: block;
  color: var(--muted);
  font-size: 11px;
}
.compare-table td.is-leader strong {
  color: var(--accent);
}
.rating-cards {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.rating-mini-card {
  flex: 1 1 200px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--soft);
}
.rating-vals {
  display: flex;
  gap: 14px;
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--muted);
}
.rating-vals b {
  color: var(--text);
}
.rating-svg {
  width: 100%;
  max-height: 250px;
  display: block;
}
.chart-grid {
  stroke: var(--line);
  stroke-dasharray: 3 3;
}
.chart-axis-text {
  fill: var(--muted);
  font-size: 11px;
}
.empty-block,
.ai-notice {
  padding: 18px 4px;
  color: var(--muted);
  font-size: 13px;
}
.ai-notice.is-warn {
  color: #c66c24;
}
.ai-controls {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.ai-controls .el-input {
  flex: 1 1 280px;
}
.ai-model-line {
  margin-top: 8px;
}
.ai-result {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--line);
}
@media (max-width: 960px) {
  .radar-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 600px) {
  .user-compare {
    padding: 16px 12px 36px;
  }
  .heatmap-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .heat-metrics {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
