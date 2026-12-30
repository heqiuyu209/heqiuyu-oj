<template>
  <section class="collection-page site-rank">
    <header class="collection-heading">
      <div>
        <h1>{{ $t('m.NavBar_Rank') }}</h1>
        <p>{{ subtitleText }}</p>
      </div>
      <div class="rank-actions">
        <el-button size="small" plain icon="el-icon-medal" @click="rulesVisible = true">段位规则</el-button>
        <el-popover v-if="activeTab === 'contest'" placement="bottom-end" width="340" trigger="click">
          <div class="rank-rule-tip">
            <p>正式计分赛结束并完成判题后，根据对手实力和实际名次更新。表现超出预期则上升，低于预期则下降。</p>
            <small>站内独立评分，与 Codeforces 账号分数无关。初始基准 {{ initialRating }}，至少两名有效参赛者才计分；并列使用平均名次。约每分钟更新。</small>
          </div>
          <el-button slot="reference" size="small" plain icon="el-icon-info">计分说明</el-button>
        </el-popover>
        <router-link to="/compare" class="rank-link">多人对比</router-link>
      </div>
    </header>
    <el-card shadow="never" class="rank-card">
      <el-tabs v-model="activeTab" class="rank-tabs" @tab-click="onTabChange">
        <el-tab-pane label="比赛 Rating" name="contest" />
        <el-tab-pane label="刷题总榜 (AC)" name="ac" />
        <el-tab-pane label="算法方向王者榜" name="champions" />
      </el-tabs>

      <template v-if="activeTab === 'contest'">
        <form class="rank-search" @submit.prevent="search"><el-input v-model="keyword" clearable size="small" maxlength="100" placeholder="搜索用户名或昵称" aria-label="搜索用户名或昵称" /><el-button native-type="submit" type="primary" size="small" :loading="loading">搜索</el-button></form>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table v-loading="loading" :data="rows" class="rating-table" empty-text="暂无已定级用户；参加正式计分赛并完成结算后会在此显示。">
          <el-table-column prop="rank" label="名次" width="75" />
          <el-table-column label="用户" min-width="210"><template slot-scope="{ row }"><router-link :to="{name:'UserHome',query:{uid:row.uid}}">{{ row.username }}</router-link><UserTitleBadge v-if="honorMap[row.uid]" :badge="honorMap[row.uid]" size="xs" /><small v-if="row.nickname">{{ row.nickname }}</small></template></el-table-column>
          <el-table-column label="Rating" min-width="100"><template slot-scope="{ row }"><strong class="rating-number">{{ row.rating }}</strong></template></el-table-column>
          <el-table-column label="最近变化" min-width="100"><template slot-scope="{ row }"><span :class="row.delta > 0 ? 'gain' : row.delta < 0 ? 'loss' : ''">{{ signed(row.delta) }}</span></template></el-table-column>
          <el-table-column prop="peak" label="最高 Rating" min-width="110" />
          <el-table-column prop="ratedCount" label="计分场次" min-width="95" />
          <el-table-column label="记录" width="85"><template slot-scope="{ row }"><el-button type="text" @click="history(row)">查看</el-button></template></el-table-column>
        </el-table>
        <footer class="rank-footer"><small>{{ updatedAt ? '最近更新：' + date(updatedAt) : '等待首次结算' }}</small><el-pagination layout="prev, pager, next" :total="total" :current-page="page" :page-size="30" @current-change="changePage" /></footer>
      </template>

      <template v-else-if="activeTab === 'ac'">
        <form class="rank-search" @submit.prevent="searchAc"><el-input v-model="acKeyword" clearable size="small" maxlength="100" placeholder="搜索用户名或昵称" aria-label="搜索用户名或昵称" /><el-button native-type="submit" type="primary" size="small" :loading="acLoading">搜索</el-button></form>
        <el-alert v-if="acError" :title="acError" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table v-loading="acLoading" :data="acRows" class="rating-table" empty-text="暂无刷题排名数据。">
          <el-table-column label="名次" width="75">
            <template slot-scope="scope">{{ (acPage - 1) * 30 + scope.$index + 1 }}</template>
          </el-table-column>
          <el-table-column label="用户" min-width="200">
            <template slot-scope="{ row }">
              <router-link :to="{name:'UserHome',query:{uid:row.uid,username:row.username}}">{{ row.username }}</router-link>
              <UserTitleBadge v-if="honorMap[row.uid]" :badge="honorMap[row.uid]" size="xs" />
              <el-tag v-if="row.titleName" effect="dark" size="mini" :color="row.titleColor" style="margin-left:6px">{{ row.titleName }}</el-tag>
              <small v-if="row.nickname">{{ row.nickname }}</small>
            </template>
          </el-table-column>
          <el-table-column label="通过数 (AC)" min-width="110">
            <template slot-scope="{ row }"><strong class="rating-number">{{ row.ac || 0 }}</strong></template>
          </el-table-column>
          <el-table-column prop="total" label="总提交" min-width="100" />
          <el-table-column label="通过率" min-width="100">
            <template slot-scope="{ row }">{{ acRate(row.ac, row.total) }}</template>
          </el-table-column>
        </el-table>
        <footer class="rank-footer"><small>共 {{ acTotal }} 位用户</small><el-pagination layout="prev, pager, next" :total="acTotal" :current-page="acPage" :page-size="30" @current-change="changeAcPage" /></footer>
      </template>

      <template v-else>
        <div class="champion-toolbar">
          <div class="champion-groups">
            <button
              v-for="group in champGroups"
              :key="group.groupCode"
              type="button"
              class="champion-group-pill"
              :class="{ active: champActiveGroup === group.groupCode }"
              @click="champActiveGroup = group.groupCode"
            >
              {{ group.groupName }}
            </button>
          </div>
          <el-select
            v-if="champAvailableGrades.length"
            v-model="champGrade"
            size="small"
            clearable
            placeholder="全部年级"
            class="champion-grade-select"
            @change="loadChampions"
          >
            <el-option v-for="g in champAvailableGrades" :key="g" :label="g + '级'" :value="g" />
          </el-select>
        </div>
        <el-alert v-if="champError" :title="champError" type="error" :closable="false" show-icon class="rank-alert" />
        <div v-loading="champLoading">
          <div v-if="currentChampGroup && currentChampGroup.top && currentChampGroup.top.length" class="champion-podium">
            <div v-for="u in currentChampGroup.top" :key="u.uid" class="podium-card" :class="'podium-' + u.rank">
              <span class="podium-rank">#{{ u.rank }}</span>
              <router-link :to="{ name: 'UserHome', query: { uid: u.uid } }" class="podium-user">{{ u.nickname || u.username }}</router-link>
              <UserTitleBadge v-if="u.title" :title-text="u.title" :badge-type="u.badgeType" :badge-color="u.badgeColor" size="xs" />
              <strong class="podium-solved">{{ u.solved }} 题</strong>
            </div>
          </div>
          <el-table
            :data="(currentChampGroup && currentChampGroup.members) || []"
            class="rating-table"
            empty-text="暂无该方向通过记录。"
          >
            <el-table-column prop="rank" label="名次" width="75" />
            <el-table-column label="用户" min-width="200">
              <template slot-scope="{ row }">
                <router-link :to="{ name: 'UserHome', query: { uid: row.uid, username: row.username } }">{{ row.username }}</router-link>
                <UserTitleBadge v-if="row.title" :title-text="row.title" :badge-type="row.badgeType" :badge-color="row.badgeColor" size="xs" />
                <small v-if="row.nickname">{{ row.nickname }}</small>
              </template>
            </el-table-column>
            <el-table-column label="方向解题数" min-width="120">
              <template slot-scope="{ row }"><strong class="rating-number">{{ row.solved || 0 }}</strong></template>
            </el-table-column>
          </el-table>
        </div>
      </template>
    </el-card>
    <el-dialog :title="historyTitle + ' · Rating 记录'" :visible.sync="dialog" width="min(850px, 94vw)" append-to-body>
      <el-alert v-if="historyError" :title="historyError" type="error" :closable="false" />
      <el-table v-loading="historyLoading" :data="historyRows" empty-text="暂无计分记录，最多显示最近100条记录">
        <el-table-column label="时间" min-width="160"><template slot-scope="{ row }">{{ date(row.occurredAt) }}</template></el-table-column>
        <el-table-column prop="title" label="比赛" min-width="180" />
        <el-table-column prop="oldRating" label="原 Rating" width="95" /><el-table-column prop="rating" label="新 Rating" width="95" />
        <el-table-column label="变化" width="80"><template slot-scope="{ row }">{{ signed(row.delta) }}</template></el-table-column>
      </el-table>
    </el-dialog>
    <HonorRulesDialog :visible.sync="rulesVisible" />
  </section>
</template>
<script>
import api from '@/common/api';
import { RULE_TYPE } from '@/common/constants';
import { responseData, errorMessage } from '@/common/objective';
import UserTitleBadge from '@/components/oj/common/UserTitleBadge';
import HonorRulesDialog from '@/components/oj/common/HonorRulesDialog';
import { fetchUserHonors } from '@/common/userHonorCache';
export default {
  name: 'SiteRank',
  components: { UserTitleBadge, HonorRulesDialog },
  data: () => ({
    rulesVisible: false,
    honorMap: {},
    activeTab: 'contest',
    rows: [], total: 0, page: 1, keyword: '', initialRating: 1400, loading: false, error: '', updatedAt: null, request: 0,
    acRows: [], acTotal: 0, acPage: 1, acKeyword: '', acLoading: false, acError: '', acLoaded: false, acRequest: 0,
    champGroups: [], champActiveGroup: '', champAvailableGrades: [], champGrade: null, champLoading: false, champError: '', champLoaded: false, champRequest: 0,
    historyRequest: 0, dialog: false, historyTitle: '', historyRows: [], historyError: '', historyLoading: false,
  }),
  computed: {
    subtitleText() {
      if (this.activeTab === 'contest') return '记录正式计分赛的表现与成长';
      if (this.activeTab === 'champions') return '按算法方向统计公开题独立通过数，展示各方向领跑者';
      return '按全站通过题数统计，反映日常训练积累';
    },
    currentChampGroup() {
      if (!this.champGroups.length) return null;
      return this.champGroups.find(g => g.groupCode === this.champActiveGroup) || this.champGroups[0];
    },
  },
  created() {
    if (this.$route.query.tab === 'ac') {
      this.activeTab = 'ac';
      this.loadAc();
    } else if (this.$route.query.tab === 'champions') {
      this.activeTab = 'champions';
      this.loadChampions();
    } else {
      this.load();
    }
  },
  beforeDestroy() { this.request++; this.acRequest++; this.champRequest++; this.historyRequest++; },
  methods: {
    signed(value) { return value > 0 ? '+' + value : String(value); },
    date(value) { return new Date(value).toLocaleString(); },
    acRate(ac, total) { return total ? ((ac / total) * 100).toFixed(1) + '%' : '0.0%'; },
    onTabChange() {
      const query = this.activeTab === 'contest' ? {} : { tab: this.activeTab };
      if ((this.$route.query.tab || 'contest') !== this.activeTab) {
        this.$router.replace({ name: 'SiteRank', query }).catch(() => {});
      }
      if (this.activeTab === 'ac' && !this.acLoaded) this.loadAc();
      if (this.activeTab === 'champions' && !this.champLoaded) this.loadChampions();
      if (this.activeTab === 'contest' && !this.rows.length && !this.loading) this.load();
    },
    search() { this.page = 1; this.load(); }, changePage(page) { this.page = page; this.load(); },
    searchAc() { this.acPage = 1; this.loadAc(); }, changeAcPage(page) { this.acPage = page; this.loadAc(); },
    async loadHonorsFor(list) {
      const uids = (list || []).map(r => r && r.uid).filter(Boolean);
      if (!uids.length) return;
      const { byUid } = await fetchUserHonors({ uids });
      this.honorMap = Object.assign({}, this.honorMap, byUid);
    },
    async load() { const request = ++this.request; this.loading = true; this.error = ''; this.rows = []; try { const data = responseData(await api.getSiteRatingRank({ type: 'contest', currentPage: this.page, searchUser: this.keyword, limit: 30 })); if (request === this.request) { this.rows = data.records; this.total = data.total; this.updatedAt = data.updatedAt; if (data.initialRating != null) this.initialRating = Number(data.initialRating); this.loadHonorsFor(this.rows); } } catch (e) { if (request === this.request) this.error = errorMessage(e); } finally { if (request === this.request) this.loading = false; } },
    async loadAc() {
      const request = ++this.acRequest;
      this.acLoading = true;
      this.acError = '';
      try {
        const res = await api.getUserRank(this.acPage, 30, RULE_TYPE.ACM, this.acKeyword);
        const data = (res && res.data && res.data.data) || {};
        if (request === this.acRequest) {
          this.acRows = Array.isArray(data.records) ? data.records : [];
          this.acTotal = Number(data.total) || 0;
          this.acLoaded = true;
          this.loadHonorsFor(this.acRows);
        }
      } catch (e) {
        if (request === this.acRequest) this.acError = errorMessage(e);
      } finally {
        if (request === this.acRequest) this.acLoading = false;
      }
    },
    async loadChampions() {
      const request = ++this.champRequest;
      this.champLoading = true;
      this.champError = '';
      try {
        const params = this.champGrade != null && this.champGrade !== '' ? { grade: this.champGrade } : {};
        const res = await api.getAlgorithmLeaderboards(params);
        const data = (res && res.data && res.data.data) || {};
        if (request === this.champRequest) {
          this.champGroups = Array.isArray(data.groups) ? data.groups : [];
          this.champAvailableGrades = Array.isArray(data.availableGrades) ? data.availableGrades : [];
          if (!this.champGroups.some(g => g.groupCode === this.champActiveGroup)) {
            this.champActiveGroup = this.champGroups.length ? this.champGroups[0].groupCode : '';
          }
          this.champLoaded = true;
        }
      } catch (e) {
        if (request === this.champRequest) this.champError = errorMessage(e);
      } finally {
        if (request === this.champRequest) this.champLoading = false;
      }
    },
    async history(row) { const request = ++this.historyRequest; this.dialog = true; this.historyTitle = row.username; this.historyRows = []; this.historyError = ''; this.historyLoading = true; try { const data = responseData(await api.getSiteRatingProfile(row.uid, 'contest')); if (request === this.historyRequest) this.historyRows = data.history; } catch (e) { if (request === this.historyRequest) this.historyError = errorMessage(e); } finally { if (request === this.historyRequest) this.historyLoading = false; } },
  },
};
</script>
<style scoped>
.site-rank { color: var(--text); }
.rank-tabs { margin-bottom: 12px; }
.rank-search, .rank-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.rank-actions { display: flex; align-items: center; gap: 12px; white-space: nowrap; }
.rank-link { color: var(--accent); font-size: 13.5px; text-decoration: none; }
.rank-link:hover { text-decoration: underline; }
.rank-rule-tip { line-height: 1.7; font-size: 13px; color: var(--text); }
.rank-rule-tip p { margin: 0 0 8px; }
.rank-rule-tip small { color: var(--muted); display: block; }
.rank-search { justify-content: flex-start; margin-bottom: 16px; }
.rank-search .el-input { max-width: 340px; }
.rank-alert { margin-bottom: 14px; }
.rating-number { color: var(--accent); font-size: 18px; font-variant-numeric: tabular-nums; }
.rating-table small { display: block; margin-top: 4px; color: var(--muted); }
.gain { color: #1b8a5a; font-weight: 600; }
.loss { color: #cf524e; font-weight: 600; }
:root[data-theme='dark'] .gain { color: #5bd198; }
:root[data-theme='dark'] .loss { color: #f08582; }
.rank-footer { margin-top: 18px; flex-wrap: wrap; }
.rank-footer small { color: var(--muted); }
.champion-toolbar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.champion-groups { display: flex; flex-wrap: wrap; gap: 8px; }
.champion-group-pill { padding: 5px 13px; border-radius: 999px; border: 1px solid var(--line); background: var(--soft); color: var(--muted); font: inherit; font-size: 13px; cursor: pointer; }
.champion-group-pill:hover { color: var(--accent); border-color: rgba(33, 124, 158, 0.35); }
.champion-group-pill.active { background: var(--primary, #217c9e); color: var(--on-primary, #fff); border-color: transparent; font-weight: 600; }
.champion-grade-select { width: 120px; }
.champion-podium { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.podium-card { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 12px 14px; border-radius: 10px; background: var(--soft); border: 1px solid var(--line); }
.podium-rank { font-weight: 700; color: var(--accent); }
.podium-user { font-weight: 600; color: var(--text); text-decoration: none; }
.podium-user:hover { color: var(--accent); text-decoration: underline; }
.podium-title { font-size: 11px; padding: 3px 8px; border-radius: 999px; color: var(--accent); background: var(--primary-soft, rgba(33, 124, 158, 0.1)); border: 1px solid rgba(33, 124, 158, 0.25); }
.podium-solved { margin-left: auto; color: var(--accent); font-variant-numeric: tabular-nums; }
@media (max-width: 760px) { .champion-podium { grid-template-columns: 1fr; } }
a:focus-visible { outline: 2px solid var(--accent); outline-offset: 4px; }
@media(max-width:600px) { .rank-actions a { white-space: nowrap; font-size: 13px; } .rank-footer { justify-content: center; } }
</style>
