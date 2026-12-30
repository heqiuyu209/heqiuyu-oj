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
              <UserTitleBadge
                v-if="honorInfo && honorInfo.title && !honorInfo.hidden"
                :title-text="honorInfo.title"
                :badge-type="honorInfo.badgeType"
                :badge-color="honorInfo.badgeColor"
                size="sm"
                clickable
                @click="honorRulesVisible = true"
              />
              <el-button
                v-if="isOwnProfile && honorInfo && honorInfo.earnedBadges && honorInfo.earnedBadges.length"
                size="mini"
                type="text"
                icon="el-icon-edit-outline"
                class="honor-pref-btn"
                @click="openHonorPrefDialog"
              >管理标签</el-button>
              <el-button
                size="mini"
                type="text"
                icon="el-icon-info"
                class="honor-pref-btn"
                @click="honorRulesVisible = true"
              >规则</el-button>
            </div>
            <div class="profile-sub-row">
              <span class="default-info" v-if="profile.school">
                <i class="fa fa-graduation-cap" aria-hidden="true"></i>
                {{ profile.school }}
              </span>
              <span class="default-info" v-if="profile.grade">
                <i class="el-icon-date" aria-hidden="true"></i>
                {{ profile.grade }}级
              </span>
              <span class="default-info" v-if="profile.uid">
                关注 {{ followState.followingCount }} · 粉丝 {{ followState.followerCount }}
              </span>
              <a :href="profile.github" v-if="profile.github" class="profile-ext-link" target="_blank" rel="noopener">
                <i class="fa fa-github"></i> {{ $t('m.Github') }}
              </a>
              <a :href="profile.blog" v-if="profile.blog" class="profile-ext-link" target="_blank" rel="noopener">
                <i class="fa fa-share-alt-square"></i> {{ $t('m.Blog') }}
              </a>
              <a
                v-for="acc in verifiedExternalAccounts"
                :key="acc.id || (acc.platform + ':' + acc.handle)"
                :href="externalProfileUrl(acc)"
                class="profile-platform-badge"
                target="_blank"
                rel="noopener noreferrer"
              >
                {{ externalPlatformShort(acc.platform) }} · {{ acc.handle }}
              </a>
              <router-link
                v-if="isOwnProfile"
                :to="{ name: 'Setting', query: { tab: 'Platforms' } }"
                class="profile-ext-link"
              >
                <i class="el-icon-connection"></i> 管理关联
              </router-link>
            </div>
          </div>
        </div>
        <div class="profile-actions">
          <el-button
            v-if="!isOwnProfile && profile.uid"
            size="small"
            :type="followState.following ? 'default' : 'primary'"
            :plain="!followState.following"
            :icon="followState.following ? 'el-icon-check' : 'el-icon-plus'"
            :loading="followLoading"
            @click="toggleFollow"
          >{{ followState.following ? '已关注' : '关注' }}</el-button>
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

      <div v-if="honorInfo && (honorInfo.nextTierProgress || honorInfo.closestDirectionChase)" class="honor-progress-strip">
        <div v-if="honorInfo.nextTierProgress" class="honor-strip-item">
          <span class="honor-strip-label">
            综合分 <strong>{{ honorInfo.score }}</strong> · 距
            <strong :style="{ color: honorInfo.nextTierProgress.nextTierColor }">{{ honorInfo.nextTierProgress.nextTierName }}</strong>
            差 <strong>{{ honorInfo.nextTierProgress.gap }}</strong> 分
          </span>
          <el-progress
            :percentage="honorInfo.nextTierProgress.percent"
            :stroke-width="6"
            :color="honorInfo.nextTierProgress.nextTierColor"
            :show-text="false"
            class="honor-strip-bar"
          />
        </div>
        <div v-if="honorInfo.closestDirectionChase" class="honor-strip-item chase-item">
          <span>
            <i class="el-icon-aim" aria-hidden="true" />
            追赶提示：距 <strong>{{ honorInfo.closestDirectionChase.groupName }}</strong> 第 1（{{ honorInfo.closestDirectionChase.leaderNickname || honorInfo.closestDirectionChase.leaderUsername }}，{{ honorInfo.closestDirectionChase.leaderSolved }} 题）还差
            <strong>{{ honorInfo.closestDirectionChase.gap }}</strong> 题
          </span>
        </div>
      </div>
    </el-card>

    <HonorRulesDialog
      :visible.sync="honorRulesVisible"
      :next-tier-progress="honorInfo ? honorInfo.nextTierProgress : null"
    />

    <el-dialog title="管理展示标签" :visible.sync="honorPrefVisible" width="min(460px, 92vw)" append-to-body>
      <el-radio-group v-model="honorPrefForm.displayMode" class="honor-pref-modes">
        <el-radio label="AUTO">自动推荐（榜首 &gt; 周榜 &gt; 段位）</el-radio>
        <el-radio label="SELECTED">指定展示一枚已获得标签</el-radio>
        <el-radio label="HIDDEN">隐藏全部荣誉标签</el-radio>
      </el-radio-group>
      <div v-if="honorPrefForm.displayMode === 'SELECTED'" class="honor-pref-list">
        <div
          v-for="b in (honorInfo ? honorInfo.earnedBadges : [])"
          :key="b.key"
          class="honor-pref-option"
          :class="{ active: honorPrefForm.selectedKey === b.key }"
          @click="honorPrefForm.selectedKey = b.key"
        >
          <UserTitleBadge :title-text="b.title" :badge-type="b.badgeType" :badge-color="b.badgeColor" size="sm" />
          <small>{{ b.detail }}</small>
        </div>
      </div>
      <span slot="footer">
        <el-button size="small" @click="honorPrefVisible = false">取消</el-button>
        <el-button type="primary" size="small" :loading="honorPrefSaving" @click="saveHonorPref">保存</el-button>
      </span>
    </el-dialog>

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
import { responseData } from '@/common/objective';
import { appearanceRuntime } from '@/common/appearance';
import { mapActions } from 'vuex';
import api from '@/common/api';
import myMessage from '@/common/message';
import { addCodeBtn } from '@/common/codeblock';
import Avatar from 'vue-avatar';
import 'vue-calendar-heatmap/dist/vue-calendar-heatmap.css'
import { CalendarHeatmap } from 'vue-calendar-heatmap'
import Markdown from '@/components/oj/common/Markdown';
import UserTitleBadge from '@/components/oj/common/UserTitleBadge';
import HonorRulesDialog from '@/components/oj/common/HonorRulesDialog';
import { invalidateHonorCache, setHonorCache } from '@/common/userHonorCache';
export default {
  components: {
    AbilityProfile,
    Avatar,
    CalendarHeatmap,
    Markdown,
    UserTitleBadge,
    HonorRulesDialog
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
      },
      calendarHeatLocale:null,
      calendarHeatmapValue:[],
      calendarHeatmapEndDate:'',
      loadingCalendarHeatmap:false,
      loading:false,
      profileRequest: 0,
      externalAccounts: [],
      algorithmTitle: '',
      honorInfo: null,
      honorRulesVisible: false,
      honorPrefVisible: false,
      honorPrefSaving: false,
      honorPrefForm: { displayMode: 'AUTO', selectedKey: '' },
      followState: { following: false, followerCount: 0, followingCount: 0 },
      followLoading: false,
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
    verifiedExternalAccounts() {
      return (this.externalAccounts || []).filter(acc => acc && acc.verified && acc.handle);
    },
    heatmapRangeColor() {
      return appearanceRuntime.dark
        ? ['#223c4a', '#1f5468', '#24738f', '#3ea0bf', '#7acbe5']
        : ['#e6eff3', '#b8dce8', '#78bdd4', '#3896b7', '#1a6884'];
    },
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
      this.loadingCalendarHeatmap = false;
      this.calendarHeatmapValue = [];
      this.externalAccounts = [];
      this.algorithmTitle = '';
      this.honorInfo = null;
      this.followState = { following: false, followerCount: 0, followingCount: 0 };
      api.getUserCalendarHeatmap(uid, username).then((res) => {
        if (request !== this.profileRequest) return;
        const heatmap = res && res.data && res.data.data;
        if (heatmap) {
          this.calendarHeatmapValue = heatmap.dataList || [];
          this.calendarHeatmapEndDate = heatmap.endDate || '';
          this.loadingCalendarHeatmap = true;
        }
      }).catch(() => {});
      api.getUserInfo(uid, username).then((res) => {
        if (request !== this.profileRequest) return;
        this.changeDomTitle({ title: res.data.data.username });
        this.profile = res.data.data;
        if (this.profile && this.profile.uid) {
          api.externalProfile(this.profile.uid).then((extRes) => {
            if (request !== this.profileRequest) return;
            const snap = responseData(extRes);
            this.externalAccounts = (snap && Array.isArray(snap.accounts)) ? snap.accounts : [];
          }).catch(() => {});
          api.getUserAlgorithmTitle(this.profile.uid).then((res2) => {
            if (request !== this.profileRequest) return;
            const info = res2.data && res2.data.data;
            this.honorInfo = info || null;
            this.algorithmTitle = (info && info.title) || '';
          }).catch(() => {});
          api.getFollowStatus(this.profile.uid).then((followRes) => {
            if (request !== this.profileRequest) return;
            const st = followRes && followRes.data && followRes.data.data;
            if (st) {
              this.followState = {
                following: !!st.following,
                followerCount: Number(st.followerCount) || 0,
                followingCount: Number(st.followingCount) || 0,
              };
            }
          }).catch(() => {});
        }
        this.$nextTick((_) => {
          addCodeBtn();
        });
        this.loading = false;
      },(_)=>{
        if (request !== this.profileRequest) return;
        this.loading = false;
      });
    },
    openHonorPrefDialog() {
      if (!this.honorInfo) return;
      this.honorPrefForm = {
        displayMode: this.honorInfo.displayMode || 'AUTO',
        selectedKey: this.honorInfo.selectedKey || (this.honorInfo.earnedBadges && this.honorInfo.earnedBadges[0] ? this.honorInfo.earnedBadges[0].key : ''),
      };
      this.honorPrefVisible = true;
    },
    async saveHonorPref() {
      if (!this.profile || !this.profile.uid) return;
      this.honorPrefSaving = true;
      try {
        const res = await api.updateUserHonorPreference(this.honorPrefForm);
        const updated = res && res.data && res.data.data;
        this.honorInfo = updated || this.honorInfo;
        this.algorithmTitle = (updated && updated.title) || '';
        invalidateHonorCache(this.profile.uid, this.profile.username);
        if (updated && !updated.hidden && updated.title) {
          setHonorCache(this.profile.uid, this.profile.username, {
            uid: this.profile.uid,
            username: this.profile.username,
            title: updated.title,
            badgeType: updated.badgeType,
            badgeColor: updated.badgeColor,
            school: updated.school,
          });
        }
        this.honorPrefVisible = false;
        myMessage.success('标签展示设置已更新');
      } catch (e) {
        myMessage.error((e && e.data && e.data.msg) || '保存标签设置失败');
      } finally {
        this.honorPrefSaving = false;
      }
    },
    toggleFollow() {
      if (!this.profile || !this.profile.uid || this.followLoading) return;
      if (!this.$store.getters.isAuthenticated) {
        this.$store.dispatch('changeModalStatus', { mode: 'Login', visible: true });
        return;
      }
      this.followLoading = true;
      const req = this.followState.following
        ? api.unfollowUser(this.profile.uid)
        : api.followUser(this.profile.uid);
      req.then((res) => {
        const st = res && res.data && res.data.data;
        if (st) {
          this.followState = {
            following: !!st.following,
            followerCount: Number(st.followerCount) || 0,
            followingCount: Number(st.followingCount) || 0,
          };
        }
        myMessage.success(this.followState.following ? '已关注' : '已取消关注');
      }).catch(() => {}).finally(() => {
        this.followLoading = false;
      });
    },
    externalPlatformShort(platform) {
      return ({ CODEFORCES: 'CF', ATCODER: 'AC', NOWCODER: '牛客' })[platform] || platform;
    },
    externalProfileUrl(account) {
      const h = encodeURIComponent(account.handle || '');
      if (account.platform === 'ATCODER') return 'https://atcoder.jp/users/' + h;
      if (account.platform === 'NOWCODER') return 'https://ac.nowcoder.com/acm/contest/profile/' + h;
      return 'https://codeforces.com/profile/' + h;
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
.profile-platform-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  color: var(--accent, #217c9e);
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  text-decoration: none;
}
.profile-platform-badge:hover {
  border-color: var(--accent, #217c9e);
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
.algo-title-tag {
  display: inline-flex;
  align-items: center;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  padding: 5px 11px;
  border-radius: 999px;
  color: var(--accent, #217c9e);
  background: var(--primary-soft, rgba(33, 124, 158, 0.12));
  border: 1px solid rgba(33, 124, 158, 0.3);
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
.honor-pref-btn {
  padding: 2px 6px;
  font-size: 12px;
}
.honor-progress-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 10px;
  background: var(--soft, rgba(33, 124, 158, 0.06));
  border: 1px solid var(--line, rgba(33, 124, 158, 0.14));
  font-size: 12.5px;
}
.honor-strip-item {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 240px;
  flex: 1;
}
.honor-strip-label {
  white-space: nowrap;
}
.honor-strip-bar {
  flex: 1;
  min-width: 80px;
}
.chase-item {
  justify-content: flex-end;
  color: var(--muted, #5c707d);
}
.honor-pref-modes {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.honor-pref-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 14px;
  max-height: 260px;
  overflow-y: auto;
}
.honor-pref-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  border-radius: 8px;
  border: 1px solid var(--line, #dcdfe6);
  cursor: pointer;
}
.honor-pref-option.active {
  border-color: var(--accent, #217c9e);
  background: var(--soft, rgba(33, 124, 158, 0.08));
}
.honor-pref-option small {
  color: var(--muted, #909399);
}
</style>
