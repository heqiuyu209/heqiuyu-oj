<template>
  <div class="user-home-page" v-loading="loading">
    <el-card shadow="never" class="profile-hero-card">
      <div class="profile-hero">
        <div class="profile-identity">
          <avatar
            :username="profile.username"
            :inline="true"
            :size="84"
            color="#FFF"
            :src="profile.avatar"
            class="profile-avatar"
          ></avatar>
          <div class="profile-meta">
            <div class="profile-name-row">
              <span class="emphasis">{{ profile.username }}</span>
              <span class="gender-badge male" v-if="profile.gender == 'male'">
                <i class="fa fa-mars"></i>
              </span>
              <span class="gender-badge female" v-else-if="profile.gender == 'female'">
                <i class="fa fa-venus"></i>
              </span>
              <el-tag v-if="profile.titleName" effect="dark" size="mini" :color="profile.titleColor">
                {{ profile.titleName }}
              </el-tag>
              <el-tag v-if="profile.nickname" effect="plain" size="mini" :type="nicknameColor(profile.nickname)">
                {{ profile.nickname }}
              </el-tag>
              <!-- 算法方向称号：仅在该用户有过 AC 后由后端返回数据，无 AC 时不渲染 -->
              <span v-if="algorithmTitle" class="algo-title-tag">{{ algorithmTitle }}</span>
            </div>
            <div class="profile-sub-row">
              <span class="default-info" v-if="profile.school">
                <i class="fa fa-graduation-cap" aria-hidden="true"></i>
                {{ profile.school }}
              </span>
              <a :href="profile.github" v-if="profile.github" class="profile-ext-link" target="_blank" rel="noopener">
                <i class="fa fa-github"></i> {{ $t('m.Github') }}
              </a>
              <a :href="profile.blog" v-if="profile.blog" class="profile-ext-link" target="_blank" rel="noopener">
                <i class="fa fa-share-alt-square"></i> {{ $t('m.Blog') }}
              </a>
            </div>
          </div>
        </div>
        <div class="profile-actions">
          <router-link v-if="isOwnProfile" to="/learning" class="action-link">
            <el-button size="small" type="primary" plain icon="el-icon-reading">学习工作台</el-button>
          </router-link>
          <router-link v-if="profile.username" :to="compareRoute" class="action-link">
            <el-button size="small" icon="el-icon-s-data">对比 TA</el-button>
          </router-link>
          <el-tooltip :content="profile.recentLoginTime | localtime" placement="top">
            <el-tag type="info" effect="plain" size="medium" class="login-time-tag">
              <i class="fa fa-circle login-dot"></i>
              {{ $t('m.Recent_login_time') }}{{ profile.recentLoginTime | fromNow }}
            </el-tag>
          </el-tooltip>
        </div>
      </div>

      <div class="kpi-grid">
        <div class="kpi-tile">
          <span class="kpi-label"><i class="fa fa-th" aria-hidden="true"></i> {{ $t('m.UserHome_Submissions') }}</span>
          <strong class="kpi-value">{{ profile.total || 0 }}</strong>
        </div>
        <div class="kpi-tile">
          <span class="kpi-label"><i class="fa fa-check-circle" aria-hidden="true"></i> {{ $t('m.UserHome_Solved') }}</span>
          <strong class="kpi-value">{{ profile.solvedList ? profile.solvedList.length : 0 }}</strong>
        </div>
        <div class="kpi-tile">
          <span class="kpi-label"><i class="fa fa-star" aria-hidden="true"></i> {{ $t('m.UserHome_Score') }}</span>
          <strong class="kpi-value">{{ getSumScore(profile.scoreList) || 0 }}</strong>
        </div>
        <div class="kpi-tile">
          <span class="kpi-label"><i class="fa fa-trophy" aria-hidden="true"></i> 比赛 Rating</span>
          <strong class="kpi-value">{{ contestRatingText }}</strong>
        </div>
      </div>
    </el-card>

    <div v-if="!loading && profile.uid" class="profile-section">
      <ExternalAccounts :uid="profile.uid" />
    </div>

    <div v-if="!loading && profile.uid" class="profile-section">
      <AbilityProfile :uid="profile.uid" />
    </div>

    <el-card shadow="never" class="profile-section" v-if="loadingCalendarHeatmap">
      <div class="card-title">
        <i class="el-icon-data-analysis title-icon"></i>
        {{ $t('m.Thermal_energy_table_submitted_in_the_last_year') }}
      </div>
      <calendar-heatmap
        :values="calendarHeatmapValue"
        :end-date="calendarHeatmapEndDate"
        :tooltipUnit="$t('m.Calendar_Tooltip_Uint')"
        :locale="calendarHeatLocale"
        :range-color="heatmapRangeColor"
      />
    </el-card>

    <el-card shadow="never" class="profile-section">
      <el-tabs>
        <el-tab-pane :label="$t('m.Personal_Profile')">
          <div class="signature-body">
            <Markdown
              v-if="profile.signature"
              :isAvoidXss="true"
              :content="profile.signature">
            </Markdown>
            <div class="markdown-body muted-empty" v-else>
              <p>{{ $t('m.Not_set_yet') }}</p>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane :label="$t('m.UserHome_Solved_Problems')">
          <div id="problems">
            <template v-if="profile.solvedList.length">
              <div class="solved-head">
                <span>{{ $t('m.List_Solved_Problems') }} ({{ profile.solvedList.length }})</span>
                <el-button
                  type="primary"
                  plain
                  icon="el-icon-refresh"
                  circle
                  size="mini"
                  @click="freshProblemDisplayID"
                ></el-button>
              </div>
              <div class="btns">
                <div
                  class="problem-btn"
                  v-for="problemID of profile.solvedList"
                  :key="problemID"
                >
                  <el-button round @click="goProblem(problemID)" size="small">{{
                    problemID
                  }}</el-button>
                </div>
              </div>
            </template>
            <template v-else>
              <p class="muted-empty">{{ $t('m.UserHome_Not_Data') }}</p>
            </template>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>
<script>
import AbilityProfile from '@/components/oj/learning/AbilityProfile';
import ExternalAccounts from '@/components/oj/learning/ExternalAccounts';
import { appearanceRuntime } from '@/common/appearance';
import { mapActions } from 'vuex';
import api from '@/common/api';
import myMessage from '@/common/message';
import { addCodeBtn } from '@/common/codeblock';
import Avatar from 'vue-avatar';
import 'vue-calendar-heatmap/dist/vue-calendar-heatmap.css'
import { CalendarHeatmap } from 'vue-calendar-heatmap'
import { PROBLEM_LEVEL } from '@/common/constants';
import utils from '@/common/utils';
import Markdown from '@/components/oj/common/Markdown';
export default {
  components: {
    AbilityProfile,
    ExternalAccounts,
    Avatar,
    CalendarHeatmap,
    Markdown
  },
  data() {
    return {
      profile: {
        username: '',
        nickname: '',
        gender: '',
        avatar: '',
        school: '',
        signature: '',
        total: 0,
        rating: 0,
        score: 0,
        solvedList: [],
        solvedGroupByDifficulty:null,
      },
      calendarHeatLocale:null,
      calendarHeatmapValue:[],
      calendarHeatmapEndDate:'',
      loadingCalendarHeatmap:false,
      loading:false,
      profileRequest: 0,
      PROBLEM_LEVEL: {},
      algorithmTitle: '',
    };
  },
  computed: {
    compareRoute() {
      const mine = this.$store.getters.isAuthenticated && this.$store.getters.userInfo && this.$store.getters.userInfo.username;
      const target = this.profile && this.profile.username;
      const users = mine && target && mine !== target ? [mine, target] : target ? [target] : [];
      return { name: 'UserCompare', query: users.length ? { u: users.join(',') } : {} };
    },
    isOwnProfile() {
      const me = this.$store.getters.isAuthenticated && this.$store.getters.userInfo;
      return !!(me && this.profile && this.profile.uid && me.uid === this.profile.uid);
    },
    contestRatingText() {
      return Number.isFinite(this.profile.contestRating) ? this.profile.contestRating : '未定级';
    },
    heatmapRangeColor() {
      return appearanceRuntime.dark
        ? ['#223c4a', '#1f5468', '#24738f', '#3ea0bf', '#7acbe5']
        : ['#e6eff3', '#b8dce8', '#78bdd4', '#3896b7', '#1a6884'];
    },
  },
  created(){
    const uid = this.$route.query.uid;
    const username = this.$route.query.username;
    api.getUserCalendarHeatmap(uid, username).then((res) => {
      this.calendarHeatmapValue = res.data.data.dataList;
      this.calendarHeatmapEndDate = res.data.data.endDate;
      this.loadingCalendarHeatmap = true
    });
    this.PROBLEM_LEVEL = Object.assign({}, PROBLEM_LEVEL);
  },
  mounted() {
    this.calendarHeatLocale = {
          months: [
            this.$i18n.t('m.Jan'),
            this.$i18n.t('m.Feb'), 
            this.$i18n.t('m.Mar'),
            this.$i18n.t('m.Apr'),
            this.$i18n.t('m.May'),
            this.$i18n.t('m.Jun'),
            this.$i18n.t('m.Jul'),
            this.$i18n.t('m.Aug'),
            this.$i18n.t('m.Sep'),
            this.$i18n.t('m.Oct'),
            this.$i18n.t('m.Nov'),
            this.$i18n.t('m.Dec')
          ],
          days: [
            this.$i18n.t('m.Sun'),
            this.$i18n.t('m.Mon'),
            this.$i18n.t('m.Tue'),
            this.$i18n.t('m.Wed'),
            this.$i18n.t('m.Thu'),
            this.$i18n.t('m.Fri'),
            this.$i18n.t('m.Sat')
          ],
          on: this.$i18n.t('m.on'),
          less: this.$i18n.t('m.Less'),
          more: this.$i18n.t('m.More')
    }
    this.init();
  },
  beforeDestroy() { this.profileRequest++; },
  methods: {
    ...mapActions(['changeDomTitle']),
    init() {
      const request = ++this.profileRequest;
      const uid = this.$route.query.uid;
      const username = this.$route.query.username;
      this.loading = true;
      // 切换查看其他用户时先清掉上一位的称号，避免加载完成前残留
      this.algorithmTitle = '';
      api.getUserInfo(uid, username).then((res) => {
        if (request !== this.profileRequest) return;
        this.changeDomTitle({ title: res.data.data.username });
        this.profile = res.data.data;
        // 算法称号：仅当该用户有 AC 记录时后端才返回数据
        api.getUserAlgorithmTitle(this.profile.uid).then((res2) => {
          if (request !== this.profileRequest) return;
          this.algorithmTitle = (res2.data.data && res2.data.data.title) || '';
        }).catch(() => {});
        this.$nextTick((_) => {
          addCodeBtn();
        });
        this.loading = false;
      },(_)=>{
        if (request !== this.profileRequest) return;
        this.loading = false;
      });

    },
    goProblem(problemID) {
      this.$router.push({
        name: 'ProblemDetails',
        params: { problemID: problemID },
      });
    },
    freshProblemDisplayID() {
      this.init();
      myMessage.success(this.$i18n.t('m.Update_Successfully'));
    },
    getSumScore(scoreList) {
      if (scoreList) {
        var sum = 0;
        for (let i = 0; i < scoreList.length; i++) {
          sum += scoreList[i];
        }
        return sum;
      }
    },
    nicknameColor(nickname) {
      let typeArr = ['', 'success', 'info', 'danger', 'warning'];
      let index = nickname.length % 5;
      return typeArr[index];
    },
    getLevelColor(difficulty) {
      return utils.getLevelColor(difficulty);
    },
    getLevelName(difficulty) {
      return utils.getLevelName(difficulty);
    },
    getProblemListCount(list){
      if(!list){
        return 0;
      }else{
        return list.length;
      }
    }
  },
  watch: {
    $route(newVal, oldVal) {
      if (newVal !== oldVal) {
        this.init();
      }
    },
    "$store.state.language"(){
      this.calendarHeatLocale = {
          months: [
            this.$i18n.t('m.Jan'),
            this.$i18n.t('m.Feb'), 
            this.$i18n.t('m.Mar'),
            this.$i18n.t('m.Apr'),
            this.$i18n.t('m.May'),
            this.$i18n.t('m.Jun'),
            this.$i18n.t('m.Jul'),
            this.$i18n.t('m.Aug'),
            this.$i18n.t('m.Sep'),
            this.$i18n.t('m.Oct'),
            this.$i18n.t('m.Nov'),
            this.$i18n.t('m.Dec')
          ],
          days: [
            this.$i18n.t('m.Sun'),
            this.$i18n.t('m.Mon'),
            this.$i18n.t('m.Tue'),
            this.$i18n.t('m.Wed'),
            this.$i18n.t('m.Thu'),
            this.$i18n.t('m.Fri'),
            this.$i18n.t('m.Sat')
          ],
          on: this.$i18n.t('m.on'),
          less: this.$i18n.t('m.Less'),
          more: this.$i18n.t('m.More')
      }
    }
  },
};
</script>

<style scoped>
.user-home-page {
  max-width: 1180px;
  margin: 0 auto;
  padding: 12px 16px 40px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.profile-hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 16px;
  padding-bottom: 18px;
  border-bottom: 1px solid var(--line, #d8e5eb);
}
.profile-identity {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}
.profile-avatar {
  flex-shrink: 0;
  box-shadow: 0 4px 14px rgba(15, 39, 53, .1);
}
.profile-meta {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.profile-name-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.emphasis {
  font-size: 22px;
  font-weight: 650;
  color: var(--text, #233e4c);
}
.profile-sub-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 13px;
  color: var(--muted, #657c88);
}
.profile-ext-link {
  color: var(--accent, #217c9e);
  text-decoration: none;
}
.profile-ext-link:hover {
  text-decoration: underline;
}
.profile-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.action-link {
  text-decoration: none;
}
.login-time-tag {
  border-color: var(--line, #d8e5eb);
}
.login-dot {
  color: #2b8a5b;
  font-size: 10px;
  margin-right: 4px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 16px;
}
.kpi-tile {
  padding: 14px 16px;
  border-radius: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.kpi-label {
  font-size: 12.5px;
  color: var(--muted, #657c88);
}
.kpi-label i {
  color: var(--accent, #217c9e);
  margin-right: 4px;
}
.kpi-value {
  font-size: 22px;
  font-weight: 650;
  color: var(--text, #233e4c);
  font-variant-numeric: tabular-nums;
}
.profile-section {
  width: 100%;
}
.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--text, #233e4c);
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 12px;
}
.title-icon {
  color: var(--accent, #217c9e);
}
/* 算法方向称号：靛紫→青绿渐变胶囊，跟随 OJ 主题变量 */
.algo-title-tag {
  display: inline-flex;
  align-items: center;
  font-size: 12px;
  line-height: 1;
  padding: 5px 12px;
  border-radius: 999px;
  color: #fff;
  background: linear-gradient(105deg, #6366f1, #06b6d4);
  box-shadow: 0 0 8px rgba(99, 102, 241, .35);
}
.signature-body {
  background: transparent;
  overflow: hidden;
  width: 100%;
  padding: 8px 4px;
  text-align: left;
  font-size: 14px;
  line-height: 1.6;
  color: var(--text, #233e4c);
}
.muted-empty {
  color: var(--muted, #657c88);
  font-size: 13.5px;
}
#problems {
  padding: 4px 0;
}
.solved-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 500;
  color: var(--text, #233e4c);
  margin-bottom: 12px;
}
.btns {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.problem-btn {
  display: inline-block;
}
.gender-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 999px;
  font-size: 12px;
}
.gender-badge.male {
  background: rgba(33, 124, 158, .14);
  color: var(--accent, #217c9e);
}
.gender-badge.female {
  background: rgba(214, 108, 134, .16);
  color: #c95b77;
}
@media (max-width: 768px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
/deep/.vch__day__square {
  cursor: pointer !important;
  transition: all .2s ease-in-out !important;
}
/deep/.vch__day__square:hover {
  height: 11px !important;
  width: 11px !important;
}
/deep/svg.vch__wrapper rect.vch__day__square:hover {
  stroke: var(--accent, #217c9e) !important;
}
/deep/svg.vch__wrapper .vch__months__labels__wrapper text.vch__month__label,
/deep/svg.vch__wrapper .vch__days__labels__wrapper text.vch__day__label,
/deep/svg.vch__wrapper .vch__legend__wrapper text {
  font-size: 0.5rem !important;
  font-weight: 600 !important;
  fill: var(--muted, #657c88);
}
/deep/rect {
  rx: 2;
  ry: 2;
}
</style>
