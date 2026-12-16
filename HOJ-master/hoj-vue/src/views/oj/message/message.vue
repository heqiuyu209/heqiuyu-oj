<template>
  <section class="collection-page message-page">
    <header class="collection-heading">
      <div>
        <h1>{{ $t('m.Message_Center') }}</h1>
        <p>查看评论互动、回复提醒、点赞记录与站内系统通知。</p>
      </div>
    </header>

    <div class="message-layout">
      <nav class="message-nav" aria-label="消息分类">
        <button
          v-for="item in sections"
          :key="item.name"
          type="button"
          class="message-nav-item"
          :class="{ 'is-active': route_name === item.name }"
          :aria-current="route_name === item.name ? 'page' : null"
          @click="handleRouter(item.name)"
        >
          <span class="message-nav-icon"><i :class="item.icon" aria-hidden="true" /></span>
          <span class="message-nav-text">
            <strong>{{ item.label }}</strong>
            <small>{{ item.desc }}</small>
          </span>
          <span v-if="item.unread > 0" class="message-nav-badge">
            <MsgSvg :total="item.unread" />
          </span>
        </button>
      </nav>

      <el-card shadow="never" class="message-content-card">
        <transition name="fadeInUp" mode="out-in">
          <router-view :key="route_name" />
        </transition>
      </el-card>
    </div>
  </section>
</template>

<script>
import { mapGetters } from 'vuex';
import MsgSvg from '@/components/oj/msg/msgSvg';

const VALID_ROUTES = ['DiscussMsg', 'ReplyMsg', 'LikeMsg', 'SysMsg', 'MineMsg'];

export default {
  components: {
    MsgSvg,
  },
  data() {
    return {
      route_name: 'DiscussMsg',
    };
  },
  computed: {
    ...mapGetters(['unreadMessage']),
    sections() {
      const unread = this.unreadMessage || {};
      return [
        { name: 'DiscussMsg', icon: 'el-icon-chat-dot-round', label: this.$t('m.DiscussMsg'), desc: '帖子与题解下的新评论', unread: unread.comment || 0 },
        { name: 'ReplyMsg', icon: 'el-icon-chat-line-square', label: this.$t('m.ReplyMsg'), desc: '直接回复你的讨论内容', unread: unread.reply || 0 },
        { name: 'LikeMsg', icon: 'el-icon-thumb', label: this.$t('m.LikeMsg'), desc: '讨论与评论收到的赞', unread: unread.like || 0 },
        { name: 'SysMsg', icon: 'el-icon-bell', label: this.$t('m.SysMsg'), desc: '全站公告与系统通知', unread: unread.sys || 0 },
        { name: 'MineMsg', icon: 'el-icon-message', label: this.$t('m.MineMsg'), desc: '定向发送给你的消息', unread: unread.mine || 0 },
      ];
    },
  },
  watch: {
    '$route.name'(name) {
      if (VALID_ROUTES.includes(name)) {
        this.route_name = name;
      }
    },
  },
  mounted() {
    const name = this.$route.name;
    this.route_name = VALID_ROUTES.includes(name) ? name : 'DiscussMsg';
    if (name !== this.route_name) {
      this.$router.replace({ name: this.route_name }).catch(() => {});
    }
  },
  methods: {
    handleRouter(name) {
      if (name !== this.$route.name) {
        this.route_name = name;
        this.$router.push({ name }).catch(() => {});
      }
    },
  },
};
</script>

<style scoped>
.message-page {
  max-width: 1180px;
}
.message-layout {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}
.message-nav {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 14px;
  box-shadow: var(--shadow, none);
}
.message-nav-item {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 11px 12px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: transparent;
  color: var(--text, #233e4c);
  text-align: left;
  cursor: pointer;
  transition: background-color 180ms ease, border-color 180ms ease, color 180ms ease;
}
.message-nav-item:hover {
  background: var(--soft, #f4f8fa);
}
.message-nav-item.is-active {
  background: var(--primary-soft, rgba(33, 124, 158, 0.1));
  border-color: rgba(33, 124, 158, 0.28);
  color: var(--accent, #217c9e);
}
.message-nav-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--soft, #f4f8fa);
  color: var(--muted, #657c88);
  font-size: 16px;
  flex-shrink: 0;
  transition: background-color 180ms ease, color 180ms ease;
}
.message-nav-item.is-active .message-nav-icon {
  background: var(--primary, #217c9e);
  color: var(--on-primary, #ffffff);
}
.message-nav-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1 1 auto;
}
.message-nav-text strong {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.3;
}
.message-nav-text small {
  font-size: 12px;
  color: var(--muted, #657c88);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.message-nav-badge {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
}
.message-content-card {
  min-height: 480px;
  border-radius: 14px;
  border: 1px solid var(--line, #d8e5eb);
  background: var(--surface, #ffffff);
}
.message-content-card /deep/ .el-card__body {
  padding: 20px 22px;
}
@media (max-width: 860px) {
  .message-layout {
    grid-template-columns: 1fr;
    gap: 14px;
  }
  .message-nav {
    flex-direction: row;
    overflow-x: auto;
    padding: 8px;
  }
  .message-nav-item {
    width: auto;
    flex-shrink: 0;
    padding: 8px 12px;
  }
  .message-nav-text small {
    display: none;
  }
  .message-content-card /deep/ .el-card__body {
    padding: 14px;
  }
}
</style>
