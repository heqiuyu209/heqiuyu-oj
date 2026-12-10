<template>
  <div class="data-screen">
    <!-- 背景氛围层：径向光晕跟随 OJ 主题变量，浅色下克制、深色下微光 -->
    <div class="bg-ambient" aria-hidden="true"></div>

    <!-- 顶部标题栏 -->
    <header class="screen-header">
      <div class="header-side left">
        <span class="refresh-chip">
          <i class="el-icon-refresh dot" />每 {{ REFRESH_INTERVAL / 1000 }}s 自动刷新 · 下一轮 {{ countdown }}s
        </span>
      </div>
      <h1 class="header-title">OJ 成员做题数据大屏</h1>
      <div class="header-side right">
        <span class="clock">{{ now }}</span>
        <el-button class="back-btn" size="mini" type="text" icon="el-icon-back" @click="goBack">返回后台</el-button>
      </div>
    </header>

    <!-- 主体三列布局：Grid，窄屏自动降列 -->
    <main class="screen-body">
      <!-- 左列：总览指标 + 趋势 -->
      <section class="column">
        <div class="stat-grid">
          <div class="stat-card" v-for="card in statCards" :key="card.label">
            <div class="stat-value" :class="'tone-' + card.tone">{{ card.value }}</div>
            <div class="stat-label">{{ card.label }}</div>
          </div>
        </div>

        <div class="panel">
          <h3 class="panel-title">
            <span class="title-accent"></span>近 24 小时提交趋势
            <span class="title-badge" v-if="hourlyEmpty">今日暂无提交</span>
          </h3>
          <!-- 空数据时显示占位引导，不留大面积空白 -->
          <div v-if="hourlyEmpty" class="chart-empty">
            <i class="el-icon-time"></i>
            <p>今天还没有提交记录</p>
            <span>下方 7 天趋势展示了整体活跃度</span>
          </div>
          <ECharts v-else :options="hourlyOptions" :autoresize="true" class="chart"></ECharts>
        </div>

        <div class="panel">
          <h3 class="panel-title"><span class="title-accent"></span>近 7 天提交 / AC 趋势</h3>
          <ECharts :options="dailyOptions" :autoresize="true" class="chart"></ECharts>
        </div>
      </section>

      <!-- 中列：题目通过排行 + 算法方向王者榜 -->
      <section class="column">
        <div class="panel">
          <h3 class="panel-title"><span class="title-accent"></span>题目通过情况 · Top {{ problemRank.length }}</h3>
          <ECharts :options="problemOptions" :autoresize="true" class="chart chart-problem"></ECharts>
        </div>

        <div class="panel panel-center">
          <h3 class="panel-title"><span class="title-accent"></span>算法方向王者榜</h3>
          <!-- 方向筛选 tabs：切换查看不同算法分类的学员 -->
          <div class="group-tabs scroll-thin">
            <button v-for="group in groupRanks" :key="group.groupCode" type="button"
                    class="group-tab" :class="{ active: activeGroup === group.groupCode }"
                    @click="activeGroup = group.groupCode">
              {{ group.groupName }}
            </button>
          </div>
          <!-- 当前方向 Top3 称号 -->
          <div class="group-champions-row" v-if="currentGroup">
            <div class="champion" v-for="user in currentGroup.top" :key="user.uid" :class="'champion-' + user.rank">
              <span class="champion-medal">{{ user.rank }}</span>
              <a class="champion-name link" @click="goUserHome(user.uid)">{{ user.nickname || user.username }}</a>
              <span class="champion-solved">{{ user.solved }} 题</span>
              <span class="champion-title" v-if="user.title">{{ user.title }}</span>
            </div>
          </div>
          <!-- 该方向全部学员列表，点击进入个人主页 -->
          <div class="group-members scroll-thin" v-if="currentGroup">
            <div class="member-row" v-for="m in currentGroup.members" :key="m.uid" @click="goUserHome(m.uid)">
              <span class="member-rank">{{ m.rank }}</span>
              <img class="avatar" :src="m.avatar" onerror="this.style.display='none'" alt="">
              <span class="member-name">{{ m.nickname || m.username }}</span>
              <span class="member-username">{{ m.username }}</span>
              <span class="member-solved">{{ m.solved }} 题</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 右列：成员排行 + 最新提交 -->
      <section class="column">
        <div class="panel">
          <h3 class="panel-title"><span class="title-accent"></span>成员做题排行 · AC Top {{ userRank.length }}</h3>
          <div class="scroll-wrap scroll-thin">
            <table class="rank-table">
              <thead>
                <tr><th>#</th><th>成员</th><th>AC</th><th>提交</th><th>通过率</th></tr>
              </thead>
              <tbody>
                <tr v-for="(item, idx) in userRank" :key="item.uid" class="clickable" @click="goUserHome(item.uid)">
                  <td><span class="rank-medal" :class="'medal-' + (idx < 3 ? idx + 1 : 'other')">{{ idx + 1 }}</span></td>
                  <td class="user-cell">
                    <img class="avatar" :src="item.avatar" onerror="this.style.display='none'" alt="">
                    <div class="user-names">
                      <span class="nickname">{{ item.nickname || item.username }}</span>
                      <span class="username">{{ item.username }}</span>
                    </div>
                  </td>
                  <td class="ac-num">{{ item.acCount }}</td>
                  <td class="muted">{{ item.submitCount }}</td>
                  <td class="muted">{{ item.acRate }}%</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div class="panel">
          <h3 class="panel-title"><span class="title-accent"></span>最新提交</h3>
          <div class="scroll-wrap scroll-thin feed-wrap">
            <div class="scroll-inner" :class="{ scrolling: recentSubmissions.length > 8 }">
              <div class="submission-item" v-for="sub in recentSubmissions" :key="sub.submitId">
                <span class="sub-user">{{ sub.nickname || sub.username }}</span>
                <span class="sub-problem">{{ sub.displayPid }}</span>
                <span class="sub-status" :style="{ color: statusColor(sub.status) }">{{ statusName(sub.status) }}</span>
                <span class="sub-time">{{ sub.submitTime }}</span>
              </div>
            </div>
          </div>
        </div>
      </section>
    </main>
  </div>
</template>

<script>
import api from '@/common/api'
import { JUDGE_STATUS } from '@/common/constants'

export default {
  name: 'DataScreen',
  data() {
    return {
      REFRESH_INTERVAL: 20000,
      loading: true,
      countdown: 20,
      now: '',
      timer: null,
      clockTimer: null,
      overview: {},
      dailyTrend: [],
      hourlyTrend: [],
      problemRank: [],
      userRank: [],
      recentSubmissions: [],
      groupRanks: [],
      activeGroup: ''
    }
  },
  computed: {
    statCards() {
      const o = this.overview || {}
      return [
        { label: '总提交数', value: this.fmt(o.totalSubmit), tone: 'indigo' },
        { label: '总 AC 数', value: this.fmt(o.totalAc), tone: 'cyan' },
        { label: '总通过率', value: (o.acRate || 0) + '%', tone: 'indigo' },
        { label: '今日提交', value: this.fmt(o.todaySubmit), tone: 'cyan' },
        { label: '今日 AC', value: this.fmt(o.todayAc), tone: 'indigo' },
        { label: '活跃成员', value: this.fmt(o.activeUser), tone: 'cyan' }
      ]
    },
    hourlyEmpty() { return !(this.hourlyTrend && this.hourlyTrend.length) },
    currentGroup() {
      if (!this.groupRanks.length) return null;
      return this.groupRanks.find(g => g.groupCode === this.activeGroup) || this.groupRanks[0];
    },
    // 当前 OJ 主题是否为深色，ECharts 配色随之切换（appearance.js 写入 html[data-theme]）
    isDark() { return document.documentElement.dataset.theme === 'dark' },
    // 主题派生的图表公共色
    chartInk() { return this.isDark ? '#a5bdc9' : '#657c88' },
    chartLine() { return this.isDark ? 'rgba(122, 203, 229, .18)' : 'rgba(33, 124, 158, .12)' },
    // 高亮主色：靛紫 → 青绿 渐变（与 OJ 的青色 accent 相邻，不突兀）
    colors() {
      return {
        indigo: '#6366f1',
        cyan: '#06b6d4',
        violet: '#8b5cf6',
        ok: '#0ea5e9',
        warn: '#f59e0b',
        bad: '#fb7185'
      }
    },
    hourlyOptions() {
      const list = this.hourlyTrend || []
      const c = this.colors, ink = this.chartInk, line = this.chartLine
      return {
        tooltip: { trigger: 'axis', backgroundColor: 'rgba(16, 32, 44, .92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 36, right: 12, top: 34, bottom: 22 },
        legend: { data: ['提交', 'AC'], textStyle: { color: ink, fontSize: 11 }, top: 0, itemWidth: 14, itemHeight: 8, icon: 'roundRect' },
        xAxis: {
          type: 'category', data: list.map(i => i.hour + ':00'), boundaryGap: false,
          axisLine: { show: false }, axisTick: { show: false },
          axisLabel: { color: ink, fontSize: 10, interval: 3 }
        },
        yAxis: { type: 'value', splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10 } },
        series: [
          {
            name: '提交', type: 'line', smooth: true, symbol: 'circle', symbolSize: 5, showSymbol: false,
            data: list.map(i => i.total),
            lineStyle: { width: 2.5, color: c.indigo },
            itemStyle: { color: c.indigo },
            areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
              { offset: 0, color: 'rgba(99, 102, 241, .28)' }, { offset: 1, color: 'rgba(99, 102, 241, 0)' } ] } }
          },
          {
            name: 'AC', type: 'line', smooth: true, symbol: 'circle', symbolSize: 5, showSymbol: false,
            data: list.map(i => i.ac),
            lineStyle: { width: 2.5, color: c.cyan },
            itemStyle: { color: c.cyan },
            areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
              { offset: 0, color: 'rgba(6, 182, 212, .24)' }, { offset: 1, color: 'rgba(6, 182, 212, 0)' } ] } }
          }
        ]
      }
    },
    dailyOptions() {
      const list = this.dailyTrend || []
      const c = this.colors, ink = this.chartInk, line = this.chartLine
      return {
        tooltip: { trigger: 'axis', backgroundColor: 'rgba(16, 32, 44, .92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 36, right: 12, top: 34, bottom: 22 },
        legend: { data: ['提交', 'AC'], textStyle: { color: ink, fontSize: 11 }, top: 0, itemWidth: 14, itemHeight: 8, icon: 'roundRect' },
        xAxis: {
          type: 'category', data: list.map(i => i.date),
          axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: ink, fontSize: 10 }
        },
        yAxis: { type: 'value', splitLine: { lineStyle: { color: line } }, axisLabel: { color: ink, fontSize: 10 } },
        series: [
          { name: '提交', type: 'bar', barMaxWidth: 14, itemStyle: { borderRadius: [7, 7, 0, 0], color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
            { offset: 0, color: c.indigo }, { offset: 1, color: 'rgba(99, 102, 241, .35)' } ] } }, data: list.map(i => i.total) },
          { name: 'AC', type: 'bar', barMaxWidth: 14, itemStyle: { borderRadius: [7, 7, 0, 0], color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
            { offset: 0, color: c.cyan }, { offset: 1, color: 'rgba(6, 182, 212, .35)' } ] } }, data: list.map(i => i.ac) }
        ]
      }
    },
    problemOptions() {
      const list = (this.problemRank || []).slice().reverse()
      const c = this.colors, ink = this.chartInk
      return {
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, backgroundColor: 'rgba(16, 32, 44, .92)', borderWidth: 0, textStyle: { color: '#deedf4', fontSize: 12 } },
        grid: { left: 52, right: 20, top: 8, bottom: 18 },
        xAxis: { type: 'value', splitLine: { show: false }, axisLabel: { show: false }, axisLine: { show: false } },
        yAxis: {
          type: 'category', data: list.map(i => i.displayPid),
          axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: ink, fontSize: 11 }
        },
        series: [
          {
            name: 'AC 数', type: 'bar', stack: 'total', barMaxWidth: 10,
            data: list.map(i => i.acCount),
            itemStyle: { borderRadius: [0, 5, 5, 0], color: { type: 'linear', x: 0, y: 0, x2: 1, y2: 0, colorStops: [
              { offset: 0, color: c.indigo }, { offset: 1, color: c.cyan } ] } }
          },
          {
            name: '未通过', type: 'bar', stack: 'total', barMaxWidth: 10,
            data: list.map(i => Math.max(i.submitCount - i.acCount, 0)),
            itemStyle: { borderRadius: [0, 5, 5, 0], color: this.isDark ? 'rgba(165, 189, 201, .22)' : 'rgba(101, 124, 136, .18)' }
          }
        ]
      }
    }
  },
  mounted() {
    this.fetchData()
    this.clockTimer = setInterval(() => {
      this.now = new Date().toLocaleString('zh-CN', { hour12: false })
    }, 1000)
  },
  beforeDestroy() {
    clearInterval(this.timer)
    clearInterval(this.clockTimer)
  },
  methods: {
    fmt(num) {
      return num == null ? '-' : Number(num).toLocaleString()
    },
    statusName(status) {
      return (JUDGE_STATUS[status] || {}).name || 'Unknown'
    },
    statusColor(status) {
      const color = (JUDGE_STATUS[status] || {}).color
      // 摒弃纯红纯绿：把状态色映射到柔和的现代色板
      const map = { green: '#0ea5e9', red: '#fb7185', yellow: '#f59e0b', purple: '#8b5cf6', blue: '#6366f1', gray: '#94a3b8' }
      return map[color] || '#94a3b8'
    },
    goBack() {
      this.$router.push('/admin/dashboard')
    },
    // 跳转到学员个人主页（user-home 路由以 query.uid 定位）
    goUserHome(uid) {
      this.$router.push({ path: '/user-home', query: { uid } })
    },
    fetchData() {
      api.admin_getDataScreenInfo().then(res => {
        const data = res.data.data || {}
        this.overview = data.overview || {}
        this.dailyTrend = data.dailyTrend || []
        this.hourlyTrend = data.hourlyTrend || []
        this.problemRank = data.problemRank || []
        this.userRank = data.userRank || []
        this.recentSubmissions = data.recentSubmissions || []
        this.groupRanks = data.groupRanks || []
        if (!this.activeGroup && this.groupRanks.length) this.activeGroup = this.groupRanks[0].groupCode
        this.loading = false
        this.countdown = this.REFRESH_INTERVAL / 1000
        clearInterval(this.timer)
        this.timer = setInterval(() => {
          this.countdown--
          if (this.countdown <= 0) this.fetchData()
        }, 1000)
      }).catch(() => {
        this.loading = false
      })
    }
  }
}
</script>

<style scoped>
/* ========== 基础画布：跟随 OJ 主题变量，浅/深色自动切换 ========== */
.data-screen {
  min-height: 100vh;
  background: var(--page);
  color: var(--text);
  padding: 18px 22px 22px;
  box-sizing: border-box;
  font-family: 'Microsoft YaHei', sans-serif;
  position: relative;
}
/* 氛围光：仅用主题 accent 的低透明径向光晕，浅色克制、深色微光 */
.bg-ambient {
  position: fixed; inset: 0; pointer-events: none; z-index: 0;
  background:
    radial-gradient(ellipse 40% 30% at 88% -4%, rgba(99, 102, 241, .10), transparent 65%),
    radial-gradient(ellipse 45% 32% at 4% 108%, rgba(6, 182, 212, .10), transparent 65%);
}
:root[data-theme='dark'] .bg-ambient,
html[data-theme='dark'] .data-screen .bg-ambient {
  background:
    radial-gradient(ellipse 40% 30% at 88% -4%, rgba(99, 102, 241, .18), transparent 65%),
    radial-gradient(ellipse 45% 32% at 4% 108%, rgba(6, 182, 212, .16), transparent 65%);
}

/* ========== 顶栏 ========== */
.screen-header {
  position: relative; z-index: 1;
  display: flex; align-items: center; justify-content: space-between;
  padding-bottom: 14px;
}
.header-title {
  margin: 0; font-size: 24px; font-weight: 300; letter-spacing: 8px;
  background: linear-gradient(105deg, var(--text) 20%, #6366f1 55%, #06b6d4 90%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.header-side { display: flex; align-items: center; gap: 14px; min-width: 220px; }
.header-side.right { justify-content: flex-end; }
.refresh-chip {
  font-size: 12px; color: var(--muted);
  padding: 4px 12px; border-radius: 999px;
  background: var(--soft); border: 1px solid var(--line);
}
.refresh-chip .dot { color: #06b6d4; margin-right: 2px; animation: pulse 2s ease infinite; }
@keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: .35; } }
.clock { color: var(--muted); font-size: 13px; font-variant-numeric: tabular-nums; }
.back-btn { color: var(--accent); }

/* ========== 主体三列 Grid：窄屏自动降列 ========== */
.screen-body {
  position: relative; z-index: 1;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr) minmax(0, 1fr);
  gap: 16px;
  margin-top: 16px;
  align-items: start;
}
.column { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
@media (max-width: 1280px) {
  .screen-body { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .column:nth-child(3) { grid-column: span 2; }
}
@media (max-width: 860px) {
  .screen-body { grid-template-columns: minmax(0, 1fr); }
  .column:nth-child(3) { grid-column: auto; }
}

/* ========== 玻璃拟态卡片：毛玻璃 + 微阴影悬浮 ========== */
.panel, .stat-card {
  background: var(--glass);
  backdrop-filter: blur(14px) saturate(1.15);
  -webkit-backdrop-filter: blur(14px) saturate(1.15);
  border: 1px solid var(--line);
  border-radius: 14px;
  box-shadow: var(--shadow), 0 1px 2px rgba(16, 32, 44, .04);
  transition: box-shadow .25s ease, transform .25s ease;
}
.panel:hover, .stat-card:hover {
  box-shadow: 0 10px 32px rgba(40, 77, 96, .12), 0 2px 6px rgba(16, 32, 44, .05);
  transform: translateY(-1px);
}
html[data-theme='dark'] .panel, html[data-theme='dark'] .stat-card {
  box-shadow: none;
  background: var(--glass);
}
.panel {
  padding: 16px 16px 14px;
  display: flex; flex-direction: column; min-height: 0; min-width: 0;
}
.panel-center { flex: 1; }

/* 标题：细竖条点缀 + 弱化字号 */
.panel-title {
  margin: 0 0 12px; font-size: 14px; font-weight: 600; color: var(--text);
  display: flex; align-items: center; gap: 8px;
}
.title-accent {
  width: 3px; height: 14px; border-radius: 2px;
  background: linear-gradient(180deg, #6366f1, #06b6d4);
  flex-shrink: 0;
}
.title-badge {
  margin-left: auto; font-size: 11px; font-weight: 400; color: var(--muted);
  padding: 2px 10px; border-radius: 999px; background: var(--soft); border: 1px dashed var(--line);
}

/* ========== 统计卡 ========== */
.stat-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.stat-card { padding: 14px 8px 12px; text-align: center; }
.stat-value {
  font-size: 26px; font-weight: 600; font-family: 'Segoe UI', Consolas, monospace;
  letter-spacing: .5px; font-variant-numeric: tabular-nums;
}
.stat-value.tone-indigo { color: #6366f1; }
.stat-value.tone-cyan { color: #06b6d4; }
.stat-label { margin-top: 4px; font-size: 12px; color: var(--muted); }

/* ========== 图表 ========== */
.chart { width: 100%; height: 225px; }
.chart-problem { height: 300px; }
/* 24h 空数据占位：轻量引导，不留空白 */
.chart-empty {
  height: 225px; display: flex; flex-direction: column; align-items: center; justify-content: center;
  color: var(--muted); gap: 6px;
}
.chart-empty i { font-size: 34px; color: var(--accent); opacity: .5; }
.chart-empty p { margin: 0; font-size: 13px; color: var(--text); }
.chart-empty span { font-size: 11px; }

/* ========== 王者榜：方向 tabs + Top3 称号 + 学员列表 ========== */
.group-tabs { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 10px; }
.group-tab {
  font: inherit; font-size: 12px; padding: 4px 12px;
  border-radius: 999px; cursor: pointer;
  color: var(--muted); background: var(--soft); border: 1px solid var(--line);
  transition: color .2s, background .2s, border-color .2s;
}
.group-tab:hover { color: var(--accent); }
.group-tab.active {
  color: #fff; background: linear-gradient(105deg, #6366f1, #06b6d4);
  border-color: transparent; font-weight: 600;
}
.group-champions-row { display: flex; flex-direction: column; gap: 4px; margin-bottom: 10px; }
.champion { display: flex; align-items: center; gap: 7px; font-size: 12px; min-width: 0; }
.champion-medal {
  width: 16px; height: 16px; border-radius: 50%;
  display: flex; align-items: center; justify-content: center;
  font-weight: 700; font-size: 10px; flex-shrink: 0;
  background: var(--line); color: var(--muted);
}
.champion-1 .champion-medal { background: linear-gradient(135deg, #fbbf24, #d97706); color: #fff; }
.champion-2 .champion-medal { background: linear-gradient(135deg, #cbd5e1, #94a3b8); color: #fff; }
.champion-3 .champion-medal { background: linear-gradient(135deg, #f59e0b, #b45309); color: #fff; }
.champion-name { color: var(--text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 84px; }
.champion-name.link { cursor: pointer; }
.champion-name.link:hover { color: var(--accent); text-decoration: underline; }
.champion-solved { color: var(--muted); font-size: 11px; flex-shrink: 0; }
/* 称号：小号发光胶囊，深色下有微光晕 */
.champion-title {
  margin-left: auto;
  font-size: 10px; line-height: 1; padding: 4px 9px;
  border-radius: 999px; white-space: nowrap; flex-shrink: 0;
  color: #0ea5e9;
  background: rgba(14, 165, 233, .10);
  border: 1px solid rgba(14, 165, 233, .25);
}
.champion-1 .champion-title {
  color: #fff;
  background: linear-gradient(105deg, #6366f1, #06b6d4);
  border-color: transparent;
  box-shadow: 0 0 10px rgba(99, 102, 241, .45);
}
/* 学员列表：整行可点，进入个人主页 */
.group-members { max-height: 240px; overflow-y: auto; }
.member-row {
  display: flex; align-items: center; gap: 8px;
  padding: 6px 8px; font-size: 12px;
  border-radius: 8px; cursor: pointer;
  border-bottom: 1px solid var(--line);
  transition: background .15s;
}
.member-row:hover { background: var(--soft); }
.member-row:last-child { border-bottom: 0; }
.member-rank { width: 20px; color: var(--muted); font-weight: 600; flex-shrink: 0; font-size: 11px; }
.member-row .avatar { width: 22px; height: 22px; border-radius: 50%; object-fit: cover; flex-shrink: 0; }
.member-name { color: var(--text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 90px; }
.member-username { color: var(--muted); font-size: 11px; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.member-solved { color: #0ea5e9; font-weight: 600; flex-shrink: 0; font-variant-numeric: tabular-nums; }

/* ========== 成员排行表 ========== */
.scroll-wrap { overflow-y: auto; flex: 1; min-height: 0; max-height: 300px; padding-right: 4px; }
.feed-wrap { max-height: 210px; }
.rank-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.rank-table th { color: var(--muted); text-align: left; padding: 4px 6px 8px; border-bottom: 1px solid var(--line); font-weight: 500; font-size: 12px; }
.rank-table td { padding: 7px 6px; border-bottom: 1px solid var(--line); }
.rank-table tr:last-child td { border-bottom: 0; }
.rank-medal { font-weight: 700; font-size: 12px; }
.medal-1 { color: #d97706; }
.medal-2 { color: #64748b; }
.medal-3 { color: #b45309; }
.medal-other { color: var(--muted); }
.user-cell { display: flex; align-items: center; gap: 8px; }
.avatar { width: 26px; height: 26px; border-radius: 50%; object-fit: cover; }
.user-names { display: flex; flex-direction: column; line-height: 1.25; min-width: 0; }
.nickname { color: var(--text); font-size: 13px; }
.username { color: var(--muted); font-size: 11px; }
.ac-num { color: #0ea5e9; font-weight: 700; font-variant-numeric: tabular-nums; }
.rank-table tbody tr.clickable { cursor: pointer; }
.rank-table tbody tr.clickable:hover td { background: var(--soft); }
.muted { color: var(--muted); font-variant-numeric: tabular-nums; }

/* ========== 最新提交滚动 ========== */
.submission-item {
  display: flex; align-items: center; gap: 8px;
  padding: 7px 4px; font-size: 12px;
  border-bottom: 1px dashed var(--line);
}
.submission-item:last-child { border-bottom: 0; }
.sub-user { width: 96px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--text); }
.sub-problem { color: var(--accent); flex-shrink: 0; }
.sub-status { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sub-time { color: var(--muted); font-size: 11px; flex-shrink: 0; }
.scroll-inner.scrolling { animation: scroll-up 24s linear infinite; }
.scroll-inner.scrolling:hover { animation-play-state: paused; }
@keyframes scroll-up { 0% { transform: translateY(0); } 100% { transform: translateY(-50%); } }

/* ========== 自定义细滚动条：细且半透明 ========== */
.scroll-thin { scrollbar-width: thin; scrollbar-color: rgba(101, 124, 136, .35) transparent; }
.scroll-thin::-webkit-scrollbar { width: 4px; height: 4px; }
.scroll-thin::-webkit-scrollbar-track { background: transparent; }
.scroll-thin::-webkit-scrollbar-thumb {
  background: rgba(101, 124, 136, .30);
  border-radius: 999px;
}
.scroll-thin::-webkit-scrollbar-thumb:hover { background: rgba(101, 124, 136, .55); }
html[data-theme='dark'] .scroll-thin { scrollbar-color: rgba(165, 189, 201, .30) transparent; }
html[data-theme='dark'] .scroll-thin::-webkit-scrollbar-thumb { background: rgba(165, 189, 201, .26); }
</style>
