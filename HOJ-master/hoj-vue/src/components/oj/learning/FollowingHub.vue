<template>
  <div class="following-hub" v-loading="loading">
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="hub-alert" />

    <div v-if="!loading && !followingList.length" class="hub-empty">
      <i class="el-icon-user" aria-hidden="true" />
      <p>你还没有关注任何同学</p>
      <span>打开任意同学的个人主页点击「关注」，即可在这里追踪 TA 的刷题活跃度与公开题 AC 动态。</span>
    </div>

    <div v-else class="hub-grid">
      <section class="hub-col">
        <div class="hub-head">
          <h3>关注的人（{{ followingList.length }}）</h3>
          <el-button size="mini" plain icon="el-icon-refresh" :loading="loading" @click="loadAll">刷新</el-button>
        </div>
        <div class="follow-cards">
          <article v-for="user in followingList" :key="user.uid" class="follow-card">
            <div class="follow-card-top">
              <router-link :to="{ name: 'UserHome', query: { uid: user.uid, username: user.username } }" class="follow-identity">
                <avatar :username="user.username" :inline="true" :size="36" color="#FFF" :src="user.avatar" />
                <div class="follow-names">
                  <strong>{{ user.nickname || user.username }}</strong>
                  <small>
                    {{ user.username }}
                    <template v-if="user.grade"> · {{ user.grade }}级</template>
                    <template v-if="user.algorithmTitle"> · {{ user.algorithmTitle }}</template>
                  </small>
                </div>
              </router-link>
              <div class="follow-card-actions">
                <router-link :to="compareRoute(user.username)" class="action-link">
                  <el-button size="mini" plain>对比 TA</el-button>
                </router-link>
                <el-button size="mini" type="text" @click="unfollow(user)">取关</el-button>
              </div>
            </div>
            <div class="follow-stats">
              <span>近 7 天 AC <strong>{{ user.recent7dAc || 0 }}</strong></span>
              <span>近 7 天提交 <strong>{{ user.recent7dSubmit || 0 }}</strong></span>
              <span>总 AC <strong>{{ user.totalAc || 0 }}</strong></span>
              <span>比赛 Rating <strong>{{ user.contestRating != null ? user.contestRating : '未定级' }}</strong></span>
              <span class="last-active">{{ user.lastActiveTime ? '最近活跃 ' + timeAgo(user.lastActiveTime) : '近期无提交' }}</span>
            </div>
          </article>
        </div>
      </section>

      <section class="hub-col">
        <div class="hub-head">
          <h3>公开题 AC 动态</h3>
          <small class="hub-hint">仅展示公开题库独立练习 AC，不含赛中或私密提交</small>
        </div>
        <p v-if="!feedList.length" class="feed-empty">关注的人近期还没有公开题 AC 动态。</p>
        <ul v-else class="feed-list">
          <li v-for="item in feedList" :key="item.submitId" class="feed-item">
            <router-link :to="{ name: 'UserHome', query: { uid: item.uid, username: item.username } }" class="feed-user">
              {{ item.nickname || item.username }}
            </router-link>
            <span class="feed-verb">通过了</span>
            <router-link :to="{ name: 'ProblemDetails', params: { problemID: item.displayPid } }" class="feed-problem">
              {{ item.displayPid }} {{ item.problemTitle }}
            </router-link>
            <span class="feed-meta">{{ item.language }} · {{ timeAgo(item.submitTime) }}</span>
          </li>
        </ul>
      </section>
    </div>
  </div>
</template>

<script>
import Avatar from 'vue-avatar';
import api from '@/common/api';
import myMessage from '@/common/message';

export default {
  name: 'FollowingHub',
  components: { Avatar },
  data() {
    return {
      loading: false,
      error: '',
      followingList: [],
      feedList: [],
    };
  },
  mounted() {
    this.loadAll();
  },
  methods: {
    async loadAll() {
      this.loading = true;
      this.error = '';
      try {
        const [fRes, feedRes] = await Promise.all([
          api.getFollowingActivity(),
          api.getFollowingFeed(30),
        ]);
        this.followingList = (fRes && fRes.data && Array.isArray(fRes.data.data)) ? fRes.data.data : [];
        this.feedList = (feedRes && feedRes.data && Array.isArray(feedRes.data.data)) ? feedRes.data.data : [];
      } catch (e) {
        this.error = (e && e.data && e.data.msg) || '加载关注动态失败';
      } finally {
        this.loading = false;
      }
    },
    compareRoute(targetUsername) {
      const mine = this.$store.getters.userInfo && this.$store.getters.userInfo.username;
      const users = mine && targetUsername && mine !== targetUsername ? [mine, targetUsername] : [targetUsername];
      return { name: 'UserCompare', query: { u: users.filter(Boolean).join(',') } };
    },
    async unfollow(user) {
      try {
        await api.unfollowUser(user.uid);
        myMessage.success('已取消关注');
        this.followingList = this.followingList.filter(item => item.uid !== user.uid);
        this.feedList = this.feedList.filter(item => item.uid !== user.uid);
      } catch (e) {
        this.error = (e && e.data && e.data.msg) || '取消关注失败';
      }
    },
    timeAgo(value) {
      if (!value) return '';
      const time = new Date(value).getTime();
      if (!Number.isFinite(time)) return String(value).replace('T', ' ').slice(0, 16);
      const diffSec = Math.max(0, Math.floor((Date.now() - time) / 1000));
      if (diffSec < 60) return '刚刚';
      if (diffSec < 3600) return Math.floor(diffSec / 60) + ' 分钟前';
      if (diffSec < 86400) return Math.floor(diffSec / 3600) + ' 小时前';
      if (diffSec < 86400 * 30) return Math.floor(diffSec / 86400) + ' 天前';
      return new Date(time).toLocaleDateString();
    },
  },
};
</script>

<style scoped>
.following-hub {
  min-height: 160px;
}
.hub-alert {
  margin-bottom: 12px;
}
.hub-empty {
  padding: 36px 16px;
  text-align: center;
  color: var(--muted, #657c88);
}
.hub-empty i {
  font-size: 32px;
  color: var(--accent, #217c9e);
  opacity: 0.5;
}
.hub-empty p {
  margin: 8px 0 4px;
  font-size: 14px;
  color: var(--text, #233e4c);
  font-weight: 600;
}
.hub-empty span {
  font-size: 12.5px;
}
.hub-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.85fr);
  gap: 18px;
  align-items: start;
}
.hub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}
.hub-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--text, #233e4c);
}
.hub-hint {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.follow-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.follow-card {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.follow-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.follow-identity {
  display: flex;
  align-items: center;
  gap: 10px;
  text-decoration: none;
  min-width: 0;
}
.follow-names {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.follow-names strong {
  font-size: 14px;
  color: var(--text, #233e4c);
}
.follow-names small {
  font-size: 12px;
  color: var(--muted, #657c88);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.follow-card-actions {
  display: flex;
  align-items: center;
  gap: 6px;
}
.action-link {
  text-decoration: none;
}
.follow-stats {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--line, #d8e5eb);
  font-size: 12.5px;
  color: var(--muted, #657c88);
}
.follow-stats strong {
  color: var(--accent, #217c9e);
  font-variant-numeric: tabular-nums;
}
.last-active {
  margin-left: auto;
  font-size: 12px;
}
.feed-empty {
  color: var(--muted, #657c88);
  font-size: 13px;
}
.feed-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.feed-item {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
  font-size: 13px;
}
.feed-user {
  font-weight: 600;
  color: var(--text, #233e4c);
  text-decoration: none;
}
.feed-user:hover {
  color: var(--accent, #217c9e);
}
.feed-verb {
  color: var(--muted, #657c88);
}
.feed-problem {
  color: var(--accent, #217c9e);
  font-weight: 500;
  text-decoration: none;
}
.feed-problem:hover {
  text-decoration: underline;
}
.feed-meta {
  margin-left: auto;
  font-size: 12px;
  color: var(--muted, #657c88);
}
@media (max-width: 900px) {
  .hub-grid {
    grid-template-columns: 1fr;
  }
}
</style>
