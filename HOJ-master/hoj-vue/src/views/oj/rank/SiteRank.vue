<template>
  <section class="collection-page site-rank">
    <header class="collection-heading">
      <div>
        <h1>{{ $t('m.NavBar_Rank') }}</h1>
        <p>{{ activeTab === 'contest' ? '记录正式计分赛的表现与成长' : '按全站通过题数统计，反映日常训练积累' }}</p>
      </div>
      <div class="rank-actions">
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
      </el-tabs>

      <template v-if="activeTab === 'contest'">
        <form class="rank-search" @submit.prevent="search"><el-input v-model="keyword" clearable size="small" maxlength="100" placeholder="搜索用户名或昵称" aria-label="搜索用户名或昵称" /><el-button native-type="submit" type="primary" size="small" :loading="loading">搜索</el-button></form>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table v-loading="loading" :data="rows" class="rating-table" empty-text="暂无已定级用户；参加正式计分赛并完成结算后会在此显示。">
          <el-table-column prop="rank" label="名次" width="75" />
          <el-table-column label="用户" min-width="180"><template slot-scope="{ row }"><router-link :to="{name:'UserHome',query:{uid:row.uid}}">{{ row.username }}</router-link><small v-if="row.nickname">{{ row.nickname }}</small></template></el-table-column>
          <el-table-column label="Rating" min-width="100"><template slot-scope="{ row }"><strong class="rating-number">{{ row.rating }}</strong></template></el-table-column>
          <el-table-column label="最近变化" min-width="100"><template slot-scope="{ row }"><span :class="row.delta > 0 ? 'gain' : row.delta < 0 ? 'loss' : ''">{{ signed(row.delta) }}</span></template></el-table-column>
          <el-table-column prop="peak" label="最高 Rating" min-width="110" />
          <el-table-column prop="ratedCount" label="计分场次" min-width="95" />
          <el-table-column label="记录" width="85"><template slot-scope="{ row }"><el-button type="text" @click="history(row)">查看</el-button></template></el-table-column>
        </el-table>
        <footer class="rank-footer"><small>{{ updatedAt ? '最近更新：' + date(updatedAt) : '等待首次结算' }}</small><el-pagination layout="prev, pager, next" :total="total" :current-page="page" :page-size="30" @current-change="changePage" /></footer>
      </template>

      <template v-else>
        <form class="rank-search" @submit.prevent="searchAc"><el-input v-model="acKeyword" clearable size="small" maxlength="100" placeholder="搜索用户名或昵称" aria-label="搜索用户名或昵称" /><el-button native-type="submit" type="primary" size="small" :loading="acLoading">搜索</el-button></form>
        <el-alert v-if="acError" :title="acError" type="error" :closable="false" show-icon class="rank-alert" />
        <el-table v-loading="acLoading" :data="acRows" class="rating-table" empty-text="暂无刷题排名数据。">
          <el-table-column label="名次" width="75">
            <template slot-scope="scope">{{ (acPage - 1) * 30 + scope.$index + 1 }}</template>
          </el-table-column>
          <el-table-column label="用户" min-width="200">
            <template slot-scope="{ row }">
              <router-link :to="{name:'UserHome',query:{uid:row.uid,username:row.username}}">{{ row.username }}</router-link>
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
  </section>
</template>
<script>
import api from '@/common/api';
import { RULE_TYPE } from '@/common/constants';
import { responseData, errorMessage } from '@/common/objective';
export default {
  name: 'SiteRank',
  data: () => ({
    activeTab: 'contest',
    rows: [], total: 0, page: 1, keyword: '', initialRating: 1400, loading: false, error: '', updatedAt: null, request: 0,
    acRows: [], acTotal: 0, acPage: 1, acKeyword: '', acLoading: false, acError: '', acLoaded: false, acRequest: 0,
    historyRequest: 0, dialog: false, historyTitle: '', historyRows: [], historyError: '', historyLoading: false,
  }),
  created() {
    if (this.$route.query.tab === 'ac') {
      this.activeTab = 'ac';
      this.loadAc();
    } else {
      this.load();
    }
  },
  beforeDestroy() { this.request++; this.acRequest++; this.historyRequest++; },
  methods: {
    signed(value) { return value > 0 ? '+' + value : String(value); },
    date(value) { return new Date(value).toLocaleString(); },
    acRate(ac, total) { return total ? ((ac / total) * 100).toFixed(1) + '%' : '0.0%'; },
    onTabChange() {
      const query = this.activeTab === 'ac' ? { tab: 'ac' } : {};
      if ((this.$route.query.tab || 'contest') !== this.activeTab) {
        this.$router.replace({ name: 'SiteRank', query }).catch(() => {});
      }
      if (this.activeTab === 'ac' && !this.acLoaded) this.loadAc();
      if (this.activeTab === 'contest' && !this.rows.length && !this.loading) this.load();
    },
    search() { this.page = 1; this.load(); }, changePage(page) { this.page = page; this.load(); },
    searchAc() { this.acPage = 1; this.loadAc(); }, changeAcPage(page) { this.acPage = page; this.loadAc(); },
    async load() { const request = ++this.request; this.loading = true; this.error = ''; this.rows = []; try { const data = responseData(await api.getSiteRatingRank({ type: 'contest', currentPage: this.page, searchUser: this.keyword, limit: 30 })); if (request === this.request) { this.rows = data.records; this.total = data.total; this.updatedAt = data.updatedAt; if (data.initialRating != null) this.initialRating = Number(data.initialRating); } } catch (e) { if (request === this.request) this.error = errorMessage(e); } finally { if (request === this.request) this.loading = false; } },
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
        }
      } catch (e) {
        if (request === this.acRequest) this.acError = errorMessage(e);
      } finally {
        if (request === this.acRequest) this.acLoading = false;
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
a:focus-visible { outline: 2px solid var(--accent); outline-offset: 4px; }
@media(max-width:600px) { .rank-actions a { white-space: nowrap; font-size: 13px; } .rank-footer { justify-content: center; } }
</style>
