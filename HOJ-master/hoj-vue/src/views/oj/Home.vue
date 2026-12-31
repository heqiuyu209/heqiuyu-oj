<template>
  <div class="cdutetc-home collection-page">
    <header class="collection-heading home-welcome">
      <div class="home-glass-scene" aria-hidden="true" />
      <div class="home-glass-sheet" aria-hidden="true" />
      <div class="home-glass-lens" aria-hidden="true" />
      <div class="home-welcome-main">
        <div class="home-welcome-copy">
          <h1>欢迎来到 {{ websiteConfig.shortName }}</h1>
          <p>赛场上的每一次并肩，来自平日里的每一道练习。</p>
        </div>
        <div class="home-welcome-actions">
          <router-link to="/knowledge" class="home-cta-primary">从学习路线开始</router-link>
          <router-link to="/problem" class="home-cta-secondary">进入题库刷题</router-link>
        </div>
      </div>
      <nav v-if="isAuthenticated" class="home-welcome-dock" aria-label="快捷入口">
        <span class="home-dock-label">快捷进入</span>
        <div class="home-dock-links">
          <router-link to="/learning" class="home-dock-link"><i class="el-icon-reading" aria-hidden="true" /> 学习工作台</router-link>
          <router-link :to="{ name: 'Knowledge', query: { view: 'tree' } }" class="home-dock-link"><i class="el-icon-share" aria-hidden="true" /> 算法技能树</router-link>
          <router-link to="/user-home" class="home-dock-link"><i class="el-icon-pie-chart" aria-hidden="true" /> 能力雷达图</router-link>
        </div>
      </nav>
      <svg class="home-glass-defs" aria-hidden="true" width="0" height="0"><defs><filter id="cdutetc-home-refraction" x="-15%" y="-15%" width="130%" height="130%"><feTurbulence type="fractalNoise" baseFrequency="0.012" numOctaves="1" seed="3" result="texture" /><feDisplacementMap in="SourceGraphic" in2="texture" scale="9" xChannelSelector="R" yChannelSelector="G" /></filter></defs></svg>
    </header>
    <StudyResumeCard v-if="isAuthenticated" standalone hide-when-empty class="home-resume-card" />
    <div class="home-grid">
        <el-card v-if="carouselImgList.length" v-spotlight class="home-photo">
          <div
            slot="header"
            class="home-photo-heading"
          >
            <span class="panel-title home-title"><i class="el-icon-picture-outline" /> XCPC 参赛相册</span>
          </div>
          <el-carousel
            :interval="interval"
            height="288px"
            class="img-carousel"
            arrow="always"
            indicator-position="outside"
          >
            <el-carousel-item
              v-for="(item, index) in carouselImgList"
              :key="index"
            >
              <el-image
                :src="item.url"
                fit="contain"
              >
                <div
                  slot="error"
                  class="image-slot"
                >
                  <i class="el-icon-picture-outline"></i>
                </div>
              </el-image>
            </el-carousel-item>
          </el-carousel>
        </el-card>
        <el-card class="home-rank">
          <div
            slot="header"
            class="clearfix"
          >
            <span class="panel-title home-title">
              <i class="el-icon-s-data"></i> {{ $t('m.Recent_7_Days_AC_Rank')}}
            </span>
          </div>
          <vxe-table
            border="inner"
            stripe
            auto-resize
            align="center"
            :data="recentUserACRecord"
            max-height="316px"
            :loading="loading.recent7ACRankLoading"
          >
            <vxe-table-column
              type="seq"
              min-width="50"
            >
              <template v-slot="{ rowIndex }">
                <span :class="getRankTagClass(rowIndex)">{{ rowIndex + 1 }}
                </span>
                <span :class="'cite no' + rowIndex"></span>
              </template>
            </vxe-table-column>
            <vxe-table-column
              field="username"
              :title="$t('m.Username')"
              min-width="130"
              align="left"
            >
              <template v-slot="{ row }">
                <div class="home-rank-user">
                  <avatar
                    :username="displayUserName(row)"
                    :inline="true"
                    :size="25"
                    color="#FFF"
                    :src="row.avatar"
                    class="user-avatar"
                  ></avatar>
                  <div class="home-rank-user-meta">
                    <div class="home-rank-name-row">
                      <RatedUsername
                        :user="row"
                        :rating="row.rating"
                        :to="toUserHome(row)"
                        class="home-user-link"
                      />
                      <span
                        style="margin-left:2px"
                        v-if="row.titleName"
                      >
                        <el-tag
                          effect="dark"
                          size="small"
                          :color="row.titleColor"
                        >
                          {{ row.titleName }}
                        </el-tag>
                      </span>
                    </div>
                    <UserTitleBadge
                      v-if="honorMap[row.uid] || honorByUsername[row.username]"
                      :badge="honorMap[row.uid] || honorByUsername[row.username]"
                      size="xs"
                      class="home-rank-badge"
                    />
                  </div>
                </div>
              </template>
            </vxe-table-column>
            <vxe-table-column
              field="ac"
              :title="$t('m.AC')"
              min-width="50"
              align="left"
            >
            </vxe-table-column>
          </vxe-table>
        </el-card>
      <Announcements class="home-announcements" />
      <SubmissionStatistic class="home-statistics" />
      <el-card v-spotlight class="home-contests" v-loading="loading.recentContests">
        <div slot="header" class="home-panel-heading"><span class="panel-title home-title"><i class="el-icon-trophy" /> {{ $t('m.Recent_Contest') }}</span><router-link to="/contest">全部比赛</router-link></div>
        <el-empty v-if="!contests.length" :description="$t('m.No_contest')" :image-size="70" />
        <div v-for="contest in contests" :key="contest.id" class="home-contest-item">
          <div class="home-contest-heading"><button class="collection-text-link" @click="goContest(contest.id)">{{ contest.title }}</button><span class="contest-state" :style="{ '--contest-state': CONTEST_STATUS_REVERSE[contest.status].color }"><i />{{ $t('m.' + CONTEST_STATUS_REVERSE[contest.status].name) }}</span></div>
          <div class="collection-meta"><button class="collection-tag" @click="goContestList(contest.type)">{{ contest.type | parseContestType }}</button><el-tooltip :content="$t('m.' + CONTEST_TYPE_REVERSE[contest.auth].tips)"><span>{{ $t('m.' + CONTEST_TYPE_REVERSE[contest.auth].name) }}</span></el-tooltip><span v-if="contest.count != null">{{ contest.count }} 人参与</span></div>
          <p class="collection-hint">{{ contest.startTime | localtime('MM-DD HH:mm') }} · {{ getDuration(contest.startTime, contest.endTime) }}</p>
        </div>
      </el-card>
        <el-card class="home-latest">
          <div
            slot="header"
            class="clearfix home-qa-header"
          >
            <span class="panel-title home-title">
              <i class="el-icon-chat-dot-round"></i> 同学互助提问
            </span>
            <div class="home-qa-actions">
              <el-button type="primary" size="mini" plain @click="goAskQuestion">我要提问</el-button>
              <el-button type="text" size="mini" @click="goHelpList">全部求助</el-button>
            </div>
          </div>
          <vxe-table
            border="inner"
            highlight-hover-row
            stripe
            :loading="loading.recentUpdatedProblemsLoading"
            auto-resize
            :data="recentUpdatedProblems"
            @cell-click="goHelpDiscussion"
          >
            <vxe-table-column
              title="状态"
              width="82"
              align="center"
            >
              <template v-slot="{ row }">
                <el-tag size="mini" :type="row.resolved ? 'success' : 'warning'" effect="plain">
                  {{ row.resolved ? '已解决' : '待解决' }}
                </el-tag>
              </template>
            </vxe-table-column>
            <vxe-table-column
              field="title"
              title="问题"
              show-overflow
              min-width="170"
              align="left"
            >
              <template v-slot="{ row }">
                <span class="qa-row-title">{{ row.title }}</span>
                <el-tag v-if="row.pid" size="mini" type="info" style="margin-left: 6px;">{{ row.pid }}</el-tag>
              </template>
            </vxe-table-column>
            <vxe-table-column
              field="author"
              title="提问者"
              show-overflow
              width="95"
              align="center"
            />
            <vxe-table-column
              field="commentNum"
              title="回答"
              width="66"
              align="center"
            >
              <template v-slot="{ row }">
                <span>{{ row.commentNum || 0 }}</span>
              </template>
            </vxe-table-column>
            <vxe-table-column
              field="gmtCreate"
              title="发布时间"
              show-overflow
              width="92"
              align="center"
            >
              <template v-slot="{ row }">
                <el-tooltip
                  :content="row.gmtCreate | localtime"
                  placement="top"
                >
                  <span>{{ row.gmtCreate | fromNow }}</span>
                </el-tooltip>
              </template>
            </vxe-table-column>
          </vxe-table>
        </el-card>
        <el-card class="home-remote">
          <div
            slot="header"
            class="clearfix title"
          >
            <span class="home-title panel-title">
              <i class="el-icon-monitor"></i> {{ $t('m.Supported_Remote_Online_Judge') }}
            </span>
          </div>
          <el-row class="home-remote-grid">
            <el-col
              :md="8"
              :sm="24"
              v-for="(oj, index) in remoteJudgeList"
              :key="index"
            >
              <a
                :href="oj.url"
                target="_blank" rel="noopener noreferrer"
              >
                <el-tooltip
                  :content="oj.name"
                  placement="top"
                >
                  <el-image
                    :src="oj.logo"
                    fit="contain"
                    class="oj-logo"
                    :class="
                      oj.status ? 'oj-normal ' + oj.name : 'oj-error ' + oj.name
                    "
                  >
                    <div
                      slot="error"
                      class="image-slot"
                    >
                      <i class="el-icon-picture-outline"></i>
                    </div>
                  </el-image>
                </el-tooltip>
              </a>
            </el-col>
          </el-row>
        </el-card>
    </div>
  </div>
</template>
<script>
import time from "@/common/time";
import api from "@/common/api";
import {
  CONTEST_STATUS_REVERSE,
  CONTEST_TYPE_REVERSE,
} from "@/common/constants";
import { mapState, mapGetters } from "vuex";
import Avatar from "vue-avatar";
import myMessage from "@/common/message";
import UserTitleBadge from "@/components/oj/common/UserTitleBadge";
import RatedUsername from "@/components/oj/common/RatedUsername";
import { publicDisplayName, userHomeRoute } from "@/common/displayName";
import { fetchUserHonors } from "@/common/userHonorCache";
const Announcements = () => import("@/components/oj/common/Announcements.vue");
const SubmissionStatistic = () =>
  import("@/components/oj/home/SubmissionStatistic.vue");
const StudyResumeCard = () =>
  import("@/components/oj/learning/StudyResumeCard.vue");
export default {
  name: "home",
  components: {
    Announcements,
    SubmissionStatistic,
    StudyResumeCard,
    Avatar,
    UserTitleBadge,
    RatedUsername,
  },
  data() {
    return {
      interval: 5000,
      recentUpdatedProblems: [],
      recentUserACRecord: [],
      honorMap: {},
      honorByUsername: {},
      CONTEST_STATUS_REVERSE: {},
      CONTEST_TYPE_REVERSE: {},
      contests: [],
      loading: {
        recent7ACRankLoading: false,
        recentUpdatedProblemsLoading: false,
        recentContests: false,
      },
      carouselImgList: [],
      remoteJudgeList: [
        {
          url: "http://acm.hdu.edu.cn",
          name: "HDU",
          logo: require("@/assets/hdu-logo.png"),
          status: true,
        },
        {
          url: "http://poj.org",
          name: "POJ",
          logo: require("@/assets/poj-logo.png"),
          status: true,
        },
        {
          url: "https://codeforces.com",
          name: "Codeforces",
          logo: require("@/assets/codeforces-logo.png"),
          status: true,
        },
        {
          url: "https://codeforces.com/gyms",
          name: "GYM",
          logo: require("@/assets/gym-logo.png"),
          status: true,
        },
        {
          url: "https://atcoder.jp",
          name: "AtCoder",
          logo: require("@/assets/atcoder-logo.png"),
          status: true,
        },
        {
          url: "https://www.spoj.com",
          name: "SPOJ",
          logo: require("@/assets/spoj-logo.png"),
          status: true,
        },
        {
          url: "https://loj.ac/",
          name: "LibreOJ",
          logo: require("@/assets/libre-logo.png"),
          status: true,
        },
      ],
    };
  },
  mounted() {
    this.CONTEST_STATUS_REVERSE = Object.assign({}, CONTEST_STATUS_REVERSE);
    this.CONTEST_TYPE_REVERSE = Object.assign({}, CONTEST_TYPE_REVERSE);
    this.getHomeCarousel();
    this.getRecentContests();
    this.getRecent7ACRank();
    this.getRecentUpdatedProblemList();
  },
  methods: {
    getHomeCarousel() {
      api.getHomeCarousel().then((res) => {
        if (res.data.data != null && res.data.data.length > 0) {
          this.carouselImgList = res.data.data;
        }
      });
    },

    getRecentContests() {
      this.loading.recentContests = true;
      api.getRecentContests().then(
        (res) => {
          this.contests = res.data.data;
          this.loading.recentContests = false;
        },
        (err) => {
          this.loading.recentContests = false;
        }
      );
    },
    getRecentUpdatedProblemList() {
      this.loading.recentUpdatedProblemsLoading = true;
      api.getDiscussionList(10, { currentPage: 1, cid: 3 }).then(
        (res) => {
          const page = res.data && res.data.data;
          this.recentUpdatedProblems = page && page.records ? page.records : [];
          this.loading.recentUpdatedProblemsLoading = false;
        },
        () => {
          this.loading.recentUpdatedProblemsLoading = false;
        }
      );
    },
    getRecent7ACRank() {
      this.loading.recent7ACRankLoading = true;
      api.getRecent7ACRank().then(
        (res) => {
          this.recentUserACRecord = res.data.data || [];
          this.loading.recent7ACRankLoading = false;
          const uids = this.recentUserACRecord.map((r) => r && r.uid).filter(Boolean);
          const usernames = this.recentUserACRecord
            .filter((r) => r && !r.uid && r.username)
            .map((r) => r.username);
          if (uids.length || usernames.length) {
            fetchUserHonors({ uids, usernames }).then(({ byUid, byUsername }) => {
              this.honorMap = Object.assign({}, this.honorMap, byUid);
              this.honorByUsername = Object.assign({}, this.honorByUsername, byUsername);
            });
          }
        },
        (err) => {
          this.loading.recent7ACRankLoading = false;
        }
      );
    },
    goContest(cid) {
      if (!this.isAuthenticated) {
        myMessage.warning(this.$i18n.t("m.Please_login_first"));
        this.$store.dispatch("changeModalStatus", { visible: true });
      } else {
        this.$router.push({
          name: "ContestDetails",
          params: { contestID: cid },
        });
      }
    },
    goContestList(type) {
      this.$router.push({
        name: "ContestList",
        query: {
          type,
        },
      });
    },
    goHelpDiscussion(event) {
      if (!event || !event.row || !event.row.id) return;
      this.$router.push({
        name: "DiscussionDetails",
        params: { discussionID: event.row.id },
      });
    },
    goHelpList() {
      this.$router.push({
        name: "AllDiscussion",
        query: { cid: 3 },
      });
    },
    goAskQuestion() {
      if (!this.isAuthenticated) {
        myMessage.warning(this.$i18n.t("m.Please_login_first"));
        this.$store.dispatch("changeModalStatus", { visible: true });
        return;
      }
      this.$router.push({
        name: "AllDiscussion",
        query: { cid: 3 },
      });
    },
    goProblem(event) {
      this.$router.push({
        name: "ProblemDetails",
        params: {
          problemID: event.row.problemId,
        },
      });
    },
    displayUserName(row) {
      return publicDisplayName(row);
    },
    toUserHome(row) {
      return userHomeRoute(row);
    },
    goUserHome(username, uid) {
      this.$router.push(userHomeRoute({ uid, username }));
    },
    getDuration(startTime, endTime) {
      return time.formatSpecificDuration(startTime, endTime);
    },
    getRankTagClass(rowIndex) {
      return "rank-tag no" + (rowIndex + 1);
    },
  },
  computed: {
    ...mapState(["websiteConfig"]),
    ...mapGetters(["isAuthenticated"]),
  },
};
</script>
<style>
.contest-card-running {
  border-color: rgb(25, 190, 107);
}
.contest-card-schedule {
  border-color: #f90;
}
</style>
<style scoped>
/deep/.el-card__header {
  padding: 0.6rem 1.25rem !important;
}
.home-welcome-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
}
.home-welcome-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.home-cta-primary,
.home-cta-secondary {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 40px;
  padding: 0 20px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
  text-decoration: none;
  transition: background-color 0.2s, border-color 0.2s, color 0.2s, transform 0.2s, box-shadow 0.2s;
}
.home-cta-primary {
  background: var(--primary);
  color: var(--on-primary);
  border: 1px solid transparent;
  box-shadow: 0 4px 14px rgba(33, 124, 158, 0.22);
}
.home-cta-primary:hover {
  background: var(--primary-hover);
  color: var(--on-primary);
  transform: translateY(-1px);
}
.home-cta-secondary {
  background: var(--nav-glass);
  color: var(--nav-ink);
  border: 1px solid var(--nav-edge);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  box-shadow: 0 2px 8px rgba(33, 94, 122, 0.06);
}
.home-cta-secondary:hover {
  background: var(--nav-glass-hover);
  border-color: var(--accent);
  color: var(--accent);
  transform: translateY(-1px);
}
.home-welcome-dock {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 14px;
  padding-top: 14px;
  border-top: 1px solid rgba(33, 124, 158, 0.14);
}
.home-dock-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--muted);
}
.home-dock-links {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.home-dock-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 8px;
  background: var(--nav-glass);
  border: 1px solid var(--nav-edge);
  color: var(--nav-ink);
  font-size: 13px;
  font-weight: 500;
  text-decoration: none;
  transition: background-color 0.2s, border-color 0.2s, color 0.2s;
}
.home-dock-link:hover {
  background: var(--nav-glass-hover);
  border-color: var(--accent);
  color: var(--accent);
}
.home-resume-card {
  margin: 0 0 20px !important;
}
@media (max-width: 767px) {
  .home-welcome-main {
    align-items: flex-start;
    gap: 14px;
  }
  .home-cta-primary,
  .home-cta-secondary {
    height: 38px;
    padding: 0 16px;
    font-size: 13px;
  }
}
.card-top {
  margin-top: 20px;
}
.home-qa-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.home-qa-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}
.qa-row-title {
  cursor: pointer;
  font-weight: 500;
}
.home-contest {
  text-align: left;
  font-size: 21px;
  font-weight: 500;
  line-height: 30px;
}
.home-user-link {
  color: var(--accent, #217c9e);
  cursor: pointer;
}
.oj-logo {
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 6px;
  margin-bottom: 1rem;
  padding: 0.5rem 1rem;
  background: var(--surface, #ffffff);
  min-height: 47px;
}
.oj-normal {
  border-color: var(--accent, #217c9e);
}
.oj-error {
  border-color: #e65c47;
}

.el-carousel__item h3 {
  color: #475669;
  font-size: 14px;
  opacity: 0.75;
  line-height: 200px;
  margin: 0;
}

.contest-card {
  margin-bottom: 20px;
}
.contest-title {
  font-size: 1.15rem;
  font-weight: 600;
}
.contest-type-auth {
  text-align: center;
  margin-top: -10px;
  margin-bottom: 5px;
}
ul,
li {
  padding: 0;
  margin: 0;
  list-style: none;
}
.contest-info {
  text-align: center;
}
.contest-info li {
  display: inline-block;
  padding-right: 10px;
}

/deep/.contest-card-running .el-card__header {
  border-color: rgb(25, 190, 107);
  background-color: rgba(94, 185, 94, 0.15);
}
.contest-card-running .contest-title {
  color: #5eb95e;
}

/deep/.contest-card-schedule .el-card__header {
  border-color: #f90;
  background-color: rgba(243, 123, 29, 0.15);
}

.contest-card-schedule .contest-title {
  color: #f37b1d;
}

.content-center {
  text-align: center;
}
.clearfix:before,
.clearfix:after {
  display: table;
  content: "";
}
.clearfix:after {
  clear: both;
}
.welcome-title {
  font-weight: 600;
  font-size: 25px;
  font-family: "Raleway";
}
.contest-status {
  float: right;
}
.img-carousel {
  height: 490px;
}

@media screen and (max-width: 768px) {
  .contest-status {
    text-align: center;
    float: none;
    margin-top: 5px;
  }
  .contest-header {
    text-align: center;
  }
  .img-carousel {
    height: 220px;
    overflow: hidden;
  }
  .phone-margin {
    margin-top: 20px;
  }
}
.title .el-link {
  font-size: 21px;
  font-weight: 500;
  color: #444;
}
.clearfix h2 {
  color: #409eff;
}
.el-link.el-link--default:hover {
  color: #409eff;
  transition: all 0.28s ease;
}
.contest .content-info {
  padding: 0 70px 40px 70px;
}
.contest .contest-description {
  margin-top: 25px;
}
span.rank-tag.no1 {
  line-height: 24px;
  background: #bf2c24;
}

span.rank-tag.no2 {
  line-height: 24px;
  background: #e67225;
}

span.rank-tag.no3 {
  line-height: 24px;
  background: #e6bf25;
}

span.rank-tag {
  font: 16px/22px FZZCYSK;
  min-width: 14px;
  height: 22px;
  padding: 0 4px;
  text-align: center;
  color: #fff;
  background: #000;
  background: rgba(0, 0, 0, 0.6);
}
.user-avatar {
  margin-right: 5px !important;
  vertical-align: middle;
}
.cite {
  display: block;
  width: 14px;
  height: 0;
  margin: 0 auto;
  margin-top: -3px;
  border-right: 11px solid transparent;
  border-bottom: 0 none;
  border-left: 11px solid transparent;
}
.cite.no0 {
  border-top: 5px solid #bf2c24;
}
.cite.no1 {
  border-top: 5px solid #e67225;
}
.cite.no2 {
  border-top: 5px solid #e6bf25;
}

/deep/.el-image {
  height: 100%;
  width: 100%;
}
.home-rank-user {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.home-rank-user .user-avatar {
  flex-shrink: 0;
  margin-right: 0 !important;
}
.home-rank-user-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  min-width: 0;
  gap: 2px;
}
.home-rank-name-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
  max-width: 100%;
}
.home-rank-badge {
  margin-left: 0 !important;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
