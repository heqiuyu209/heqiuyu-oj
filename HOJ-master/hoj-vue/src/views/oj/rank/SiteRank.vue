<template>
  <section class="collection-page site-rank glass-collection-page">
    <div class="oj-ambient-bg" aria-hidden="true">
      <span class="oj-ambient-orb orb-1" />
      <span class="oj-ambient-orb orb-2" />
      <span class="oj-ambient-orb orb-3" />
    </div>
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

    <div class="rank-switch-bar">
      <nav class="training-sources segmented-sources filter-chips rank-segmented" aria-label="排行榜切换">
        <button type="button" class="filter-chip" :aria-pressed="String(activeTab === 'contest')" @click="selectTab('contest')">比赛 Rating</button>
        <button type="button" class="filter-chip" :aria-pressed="String(activeTab === 'ac')" @click="selectTab('ac')">刷题总榜 (AC)</button>
        <button type="button" class="filter-chip" :aria-pressed="String(activeTab === 'champions')" @click="selectTab('champions')">算法方向王者榜</button>
      </nav>
    </div>

    <div v-if="activeTab === 'contest' && contestTopThree.length" class="rank-podium-grid">
      <article v-for="(u, idx) in contestTopThree" :key="u.uid" class="collection-card rank-podium-card" :class="'is-rank-' + (u.rank || idx + 1)">
        <div class="rank-podium-top">
          <span class="rank-podium-medal">#{{ u.rank || idx + 1 }}</span>
          <span class="rank-podium-delta" :class="u.delta > 0 ? 'gain' : u.delta < 0 ? 'loss' : ''">{{ signed(u.delta) }}</span>
        </div>
        <div class="rank-podium-body">
          <avatar :username="displayName(u)" :size="44" :src="u.avatar" color="#FFF" :inline="true" class="rank-avatar" />
          <div class="rank-podium-meta">
            <RatedUsername :user="u" :rating="u.rating" :to="profileRoute(u)" class="rank-podium-name" />
            <UserTitleBadge v-if="honorMap[u.uid]" :badge="honorMap[u.uid]" size="xs" />
          </div>
        </div>
        <div class="rank-podium-kpi">
          <strong class="rating-number" :style="{ color: colorFor(u.rating) }">{{ u.rating }}</strong>
          <small>最高 {{ u.peak }} · {{ u.ratedCount }} 场</small>
        </div>
      </article>
    </div>

    <div v-if="activeTab === 'ac' && acTopThree.length" class="rank-podium-grid">
      <article v-for="(u, idx) in acTopThree" :key="u.uid" class="collection-card rank-podium-card" :class="'is-rank-' + (idx + 1)">
        <div class="rank-podium-top">
          <span class="rank-podium-medal">#{{ idx + 1 }}</span>
          <span class="rank-podium-rate">{{ acRate(u.ac, u.total) }}</span>
        </div>
        <div class="rank-podium-body">
          <avatar :username="displayName(u)" :size="44" :src="u.avatar" color="#FFF" :inline="true" class="rank-avatar" />
          <div class="rank-podium-meta">
            <RatedUsername :user="u" :rating="u.rating" :to="profileRoute(u)" class="rank-podium-name" />
            <UserTitleBadge v-if="honorMap[u.uid]" :badge="honorMap[u.uid]" size="xs" />
          </div>
        </div>
        <div class="rank-podium-kpi">
          <strong class="rating-number">{{ u.ac || 0 }} <span class="kpi-unit">AC</span></strong>
          <small>{{ u.total || 0 }} 次提交</small>
        </div>
      </article>
    </div>

    <div v-if="activeTab === 'contest' && isAuthenticated" class="collection-card my-rank-strip">
      <template v-if="myRank">
        <div class="my-rank-left">
          <span class="my-rank-label">我的排名</span>
          <strong class="my-rank-num">#{{ myRank.rank }}</strong>
          <avatar :username="displayName(myRank)" :size="28" :src="myRank.avatar" color="#FFF" :inline="true" class="rank-avatar" />
          <RatedUsername :user="myRank" :rating="myRank.rating" :to="profileRoute(myRank)" />
          <UserTitleBadge v-if="honorMap[myRank.uid]" :badge="honorMap[myRank.uid]" size="xs" />
        </div>
        <div class="my-rank-right">
          <strong :style="{ color: colorFor(myRank.rating) }">{{ myRank.rating }}</strong>
          <span :class="myRank.delta > 0 ? 'gain' : myRank.delta < 0 ? 'loss' : ''">{{ signed(myRank.delta) }}</span>
          <el-button type="text" size="small" @click="history(myRank)">变动记录</el-button>
        </div>
      </template>
      <template v-else>
        <div class="my-rank-left">
          <span class="my-rank-label">我的排名</span>
          <span class="my-rank-empty">暂未定级，完成首场正式计分赛结算后将自动上榜</span>
        </div>
      </template>
    </div>

    <el-card shadow="never" class="collection-filters rank-card">
      <template v-if="activeTab === 'contest'">
        <form class="rank-search" @submit.prevent="search">
          <el-input v-model="keyword" clearable size="small" maxlength="100" placeholder="搜索昵称或用户名" aria-label="搜索昵称或用户名" />
          <el-button native-type="submit" type="primary" size="small" :loading="loading">搜索</el-button>
        </form>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table key="contest-table" v-loading="loading" :data="rows" class="rating-table" empty-text="暂无已定级用户；参加正式计分赛并完成结算后会在此显示。">
          <el-table-column prop="rank" label="名次" width="70" align="center" />
          <el-table-column label="选手" min-width="260">
            <template slot-scope="{ row }">
              <div class="rank-user-cell">
                <avatar :username="displayName(row)" :size="30" :src="row.avatar" color="#FFF" :inline="true" class="rank-avatar" />
                <div class="rank-user-main">
                  <div class="rank-user-line">
                    <RatedUsername :user="row" :rating="row.rating" :to="profileRoute(row)" />
                    <UserTitleBadge v-if="honorMap[row.uid]" :badge="honorMap[row.uid]" size="xs" />
                  </div>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="Rating" min-width="100">
            <template slot-scope="{ row }"><strong class="rating-number" :style="{ color: colorFor(row.rating) }">{{ row.rating }}</strong></template>
          </el-table-column>
          <el-table-column label="最近变化" min-width="96">
            <template slot-scope="{ row }"><span :class="row.delta > 0 ? 'gain' : row.delta < 0 ? 'loss' : ''">{{ signed(row.delta) }}</span></template>
          </el-table-column>
          <el-table-column label="最高 Rating" min-width="110">
            <template slot-scope="{ row }"><span :style="{ color: colorFor(row.peak), fontWeight: 600 }">{{ row.peak }}</span></template>
          </el-table-column>
          <el-table-column prop="ratedCount" label="计分场次" min-width="90" />
          <el-table-column label="记录" width="80">
            <template slot-scope="{ row }"><el-button type="text" @click="history(row)">查看</el-button></template>
          </el-table-column>
        </el-table>
        <footer class="rank-footer"><small>{{ updatedAt ? '最近更新：' + date(updatedAt) : '等待首次结算' }}</small><el-pagination layout="prev, pager, next" :total="total" :current-page="page" :page-size="30" @current-change="changePage" /></footer>
      </template>

      <template v-else-if="activeTab === 'ac'">
        <form class="rank-search" @submit.prevent="searchAc">
          <el-input v-model="acKeyword" clearable size="small" maxlength="100" placeholder="搜索昵称或用户名" aria-label="搜索昵称或用户名" />
          <el-button native-type="submit" type="primary" size="small" :loading="acLoading">搜索</el-button>
        </form>
        <el-alert v-if="acError" :title="acError" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table key="ac-table" v-loading="acLoading" :data="acRows" class="rating-table" empty-text="暂无刷题排名数据。">
          <el-table-column label="名次" width="70" align="center">
            <template slot-scope="scope">{{ (acPage - 1) * 30 + scope.$index + 1 }}</template>
          </el-table-column>
          <el-table-column label="选手" min-width="260">
            <template slot-scope="{ row }">
              <div class="rank-user-cell">
                <avatar :username="displayName(row)" :size="30" :src="row.avatar" color="#FFF" :inline="true" class="rank-avatar" />
                <div class="rank-user-main">
                  <div class="rank-user-line">
                    <RatedUsername :user="row" :rating="row.rating" :to="profileRoute(row)" />
                    <UserTitleBadge v-if="honorMap[row.uid]" :badge="honorMap[row.uid]" size="xs" />
                    <el-tag v-if="row.titleName" effect="dark" size="mini" :color="row.titleColor">{{ row.titleName }}</el-tag>
                  </div>
                </div>
              </div>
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
              <RatedUsername :user="u" :to="profileRoute(u)" class="podium-user" />
              <UserTitleBadge v-if="u.title" :title-text="u.title" :badge-type="u.badgeType" :badge-color="u.badgeColor" size="xs" />
              <strong class="podium-solved">{{ u.solved }} 题</strong>
            </div>
          </div>
          <el-table
            key="champions-table"
            :data="(currentChampGroup && currentChampGroup.members) || []"
            class="rating-table"
            empty-text="暂无该方向通过记录。"
          >
            <el-table-column prop="rank" label="名次" width="70" align="center" />
            <el-table-column label="选手" min-width="260">
              <template slot-scope="{ row }">
                <div class="rank-user-cell">
                  <div class="rank-user-line">
                    <RatedUsername :user="row" :to="profileRoute(row)" />
                    <UserTitleBadge v-if="row.title" :title-text="row.title" :badge-type="row.badgeType" :badge-color="row.badgeColor" size="xs" />
                  </div>
                </div>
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
        <el-table-column prop="oldRating" label="原 Rating" width="95" />
        <el-table-column prop="rating" label="新 Rating" width="95" />
        <el-table-column label="变化" width="80"><template slot-scope="{ row }"><span :class="row.delta > 0 ? 'gain' : row.delta < 0 ? 'loss' : ''">{{ signed(row.delta) }}</span></template></el-table-column>
      </el-table>
    </el-dialog>
    <HonorRulesDialog :visible.sync="rulesVisible" />
  </section>
</template>

<script>
import Avatar from 'vue-avatar';
import { mapGetters } from 'vuex';
import api from '@/common/api';
import { RULE_TYPE } from '@/common/constants';
import { appearanceRuntime } from '@/common/appearance';
import { publicDisplayName, userHomeRoute } from '@/common/displayName';
import { ratingColor } from '@/common/ratingColor';
import { responseData, errorMessage } from '@/common/objective';
import UserTitleBadge from '@/components/oj/common/UserTitleBadge';
import RatedUsername from '@/components/oj/common/RatedUsername';
import HonorRulesDialog from '@/components/oj/common/HonorRulesDialog';
import { fetchUserHonors } from '@/common/userHonorCache';
import '@/styles/collection-glass.css';

export default {
  name: 'SiteRank',
  components: { Avatar, UserTitleBadge, RatedUsername, HonorRulesDialog },
  data: () => ({
    rulesVisible: false,
    honorMap: {},
    activeTab: 'contest',
    rows: [], total: 0, page: 1, keyword: '', initialRating: 1400, myRank: null, loading: false, error: '', updatedAt: null, request: 0,
    acRows: [], acTotal: 0, acPage: 1, acKeyword: '', acLoading: false, acError: '', acLoaded: false, acRequest: 0,
    champGroups: [], champActiveGroup: '', champAvailableGrades: [], champGrade: null, champLoading: false, champError: '', champLoaded: false, champRequest: 0,
    historyRequest: 0, dialog: false, historyTitle: '', historyRows: [], historyError: '', historyLoading: false,
  }),
  computed: {
    ...mapGetters(['isAuthenticated']),
    subtitleText() {
      if (this.activeTab === 'contest') return '记录正式计分赛的表现与成长';
      if (this.activeTab === 'champions') return '按算法方向统计公开题独立通过数，展示各方向领跑者';
      return '按全站通过题数统计，反映日常训练积累';
    },
    currentChampGroup() {
      if (!this.champGroups.length) return null;
      return this.champGroups.find(g => g.groupCode === this.champActiveGroup) || this.champGroups[0];
    },
    contestTopThree() {
      if (this.page !== 1 || this.keyword) return [];
      return (this.rows || []).slice(0, 3);
    },
    acTopThree() {
      if (this.acPage !== 1 || this.acKeyword) return [];
      return (this.acRows || []).slice(0, 3);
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
    displayName(user) { return publicDisplayName(user); },
    profileRoute(user) { return userHomeRoute(user); },
    colorFor(rating) { return ratingColor(rating, appearanceRuntime.dark); },
    signed(value) { return value > 0 ? '+' + value : String(value); },
    date(value) { return new Date(value).toLocaleString(); },
    acRate(ac, total) { return total ? ((ac / total) * 100).toFixed(1) + '%' : '0.0%'; },
    selectTab(tab) {
      if (this.activeTab === tab) return;
      this.activeTab = tab;
      this.onTabChange();
    },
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
    async load() {
      const request = ++this.request;
      this.loading = true;
      this.error = '';
      this.rows = [];
      try {
        const data = responseData(await api.getSiteRatingRank({ type: 'contest', currentPage: this.page, searchUser: this.keyword, limit: 30 }));
        if (request === this.request) {
          this.rows = data.records || [];
          this.total = data.total || 0;
          this.updatedAt = data.updatedAt;
          this.myRank = data.myRank || null;
          if (data.initialRating != null) this.initialRating = Number(data.initialRating);
          this.loadHonorsFor(this.myRank ? this.rows.concat([this.myRank]) : this.rows);
        }
      } catch (e) {
        if (request === this.request) this.error = errorMessage(e);
      } finally {
        if (request === this.request) this.loading = false;
      }
    },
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
    async history(row) {
      const request = ++this.historyRequest;
      this.dialog = true;
      this.historyTitle = publicDisplayName(row);
      this.historyRows = [];
      this.historyError = '';
      this.historyLoading = true;
      try {
        const data = responseData(await api.getSiteRatingProfile(row.uid, 'contest'));
        if (request === this.historyRequest) this.historyRows = data.history || [];
      } catch (e) {
        if (request === this.historyRequest) this.historyError = errorMessage(e);
      } finally {
        if (request === this.historyRequest) this.historyLoading = false;
      }
    },
  },
};
</script>

<style scoped>
.site-rank { color: var(--text); }
.rank-switch-bar { margin-bottom: 16px; }
.rank-segmented { margin-bottom: 0 !important; }
.rank-card { border-radius: 16px; }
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
.kpi-unit { font-size: 12px; font-weight: 500; color: var(--muted); }
.gain { color: #1b8a5a; font-weight: 600; }
.loss { color: #cf524e; font-weight: 600; }
:root[data-theme='dark'] .gain { color: #5bd198; }
:root[data-theme='dark'] .loss { color: #f08582; }
.rank-footer { margin-top: 18px; flex-wrap: wrap; background: transparent !important; color: var(--muted); }
.rank-footer small { color: var(--muted); }
.rank-footer /deep/ .el-pagination,
.rank-footer /deep/ .el-pagination button,
.rank-footer /deep/ .el-pager li { background: transparent; color: var(--text); }
.rank-footer /deep/ .el-pager li.active { background: var(--accent); color: #ffffff; border-radius: 6px; }
.rank-podium-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; margin-bottom: 16px; }
.rank-podium-card { display: flex; flex-direction: column; gap: 12px; padding: 16px 18px; border-radius: 16px; min-height: 0 !important; }
.rank-podium-card.is-rank-1 { border-color: rgba(217, 119, 6, 0.34); background-image: radial-gradient(ellipse 90% 55% at 50% 0%, rgba(245, 158, 11, 0.12), transparent 72%); }
.rank-podium-card.is-rank-2 { border-color: rgba(100, 116, 139, 0.32); background-image: radial-gradient(ellipse 90% 55% at 50% 0%, rgba(148, 163, 184, 0.12), transparent 72%); }
.rank-podium-card.is-rank-3 { border-color: rgba(180, 83, 9, 0.28); background-image: radial-gradient(ellipse 90% 55% at 50% 0%, rgba(217, 119, 6, 0.08), transparent 72%); }
.rank-podium-top { display: flex; align-items: center; justify-content: space-between; }
.rank-podium-medal { font-weight: 800; font-size: 16px; color: var(--accent); font-variant-numeric: tabular-nums; }
.rank-podium-rate { font-size: 12.5px; color: var(--muted); }
.rank-podium-body { display: flex; align-items: center; gap: 12px; min-width: 0; }
.rank-podium-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; min-width: 0; }
.rank-podium-name { font-size: 15px; }
.rank-podium-kpi { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.rank-podium-kpi small { color: var(--muted); font-size: 12px; }
.rank-avatar { flex-shrink: 0; }
.my-rank-strip { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px 16px; padding: 12px 18px; margin-bottom: 16px; border-radius: 14px; border-color: rgba(14, 111, 141, 0.26); min-height: 0 !important; }
.my-rank-left, .my-rank-right { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.my-rank-label { font-size: 12.5px; font-weight: 600; color: var(--muted); }
.my-rank-num { font-size: 16px; color: var(--accent); font-variant-numeric: tabular-nums; }
.my-rank-empty { font-size: 13px; color: var(--muted); }
.rank-user-cell { display: flex; align-items: center; gap: 10px; min-width: 0; }
.rank-user-main { min-width: 0; flex: 1; }
.rank-user-line { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 6px; overflow: visible; }
.rating-table /deep/ .el-table__cell .cell { overflow: visible; white-space: normal; }
.rating-table /deep/ .honor-badge { margin-left: 0; }
.champion-toolbar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.champion-groups { display: flex; flex-wrap: wrap; gap: 8px; }
.champion-group-pill { padding: 5px 13px; border-radius: 999px; border: 1px solid var(--line); background: var(--soft); color: var(--muted); font: inherit; font-size: 13px; cursor: pointer; }
.champion-group-pill:hover { color: var(--accent); border-color: rgba(33, 124, 158, 0.35); }
.champion-group-pill.active { background: var(--primary, #217c9e); color: var(--on-primary, #fff); border-color: transparent; font-weight: 600; }
.champion-grade-select { width: 120px; }
.champion-podium { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.podium-card { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 12px 14px; border-radius: 10px; background: var(--soft); border: 1px solid var(--line); }
.podium-rank { font-weight: 700; color: var(--accent); }
.podium-user { font-weight: 600; text-decoration: none; }
.podium-solved { margin-left: auto; color: var(--accent); font-variant-numeric: tabular-nums; }
@media (max-width: 860px) { .rank-podium-grid, .champion-podium { grid-template-columns: 1fr; } }
a:focus-visible { outline: 2px solid var(--accent); outline-offset: 4px; }
@media(max-width:600px) { .rank-actions a { white-space: nowrap; font-size: 13px; } .rank-footer { justify-content: center; } }
</style>
