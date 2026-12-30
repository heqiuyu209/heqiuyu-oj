<template>
  <el-dialog
    :visible.sync="visible"
    width="min(460px, 92vw)"
    :show-close="true"
    append-to-body
    custom-class="weekly-honor-modal"
    @close="markSeen"
  >
    <div v-if="honor" class="weekly-honor-card">
      <div class="weekly-honor-hero" :style="heroStyle">
        <div class="weekly-honor-eyebrow">本周荣誉榜单已刷新</div>
        <div class="weekly-honor-main-badge">
          <UserTitleBadge
            :title-text="honor.title"
            :badge-type="honor.badgeType"
            :badge-color="honor.badgeColor"
            size="md"
          />
        </div>
        <div class="weekly-honor-kpis">
          <div class="kpi-item">
            <strong>{{ honor.score || 0 }}</strong>
            <span>综合分</span>
          </div>
          <div class="kpi-item">
            <strong>{{ honor.totalSolved || 0 }}</strong>
            <span>独立过题</span>
          </div>
          <div class="kpi-item">
            <strong>{{ honor.activeGroups || 0 }}</strong>
            <span>覆盖方向</span>
          </div>
        </div>
      </div>

      <div class="weekly-honor-body">
        <div v-if="highlightBadges.length" class="weekly-honor-section">
          <div class="section-label">当前拥有荣誉</div>
          <div class="highlight-list">
            <UserTitleBadge
              v-for="b in highlightBadges"
              :key="b.key"
              :title-text="b.title"
              :badge-type="b.badgeType"
              :badge-color="b.badgeColor"
              size="sm"
              class="highlight-chip"
            />
          </div>
        </div>

        <div v-if="honor.nextTierProgress" class="weekly-honor-section">
          <div class="progress-line">
            <span>
              距 <strong :style="{ color: honor.nextTierProgress.nextTierColor }">{{ honor.nextTierProgress.nextTierName }}</strong>
              还差 <strong>{{ honor.nextTierProgress.gap }}</strong> 分
            </span>
            <span class="progress-num">{{ honor.nextTierProgress.currentScore }} / {{ honor.nextTierProgress.targetScore }}</span>
          </div>
          <el-progress
            :percentage="honor.nextTierProgress.percent"
            :stroke-width="8"
            :color="honor.nextTierProgress.nextTierColor"
            :show-text="false"
          />
        </div>

        <div v-if="honor.closestDirectionChase" class="chase-box">
          <i class="el-icon-aim" aria-hidden="true" />
          <span>
            距 <strong>{{ honor.closestDirectionChase.groupName }}</strong> 第 1
            （{{ honor.closestDirectionChase.leaderNickname || honor.closestDirectionChase.leaderUsername }}）
            还差 <strong>{{ honor.closestDirectionChase.gap }}</strong> 题
          </span>
        </div>

        <div class="weekly-honor-footer">
          <el-checkbox v-model="muteFuture" class="mute-check">不再自动弹出</el-checkbox>
          <div class="footer-btns">
            <el-button size="small" plain @click="goManage">管理展示标签</el-button>
            <el-button size="small" type="primary" @click="closeModal">继续刷题</el-button>
          </div>
        </div>
      </div>
    </div>
  </el-dialog>
</template>

<script>
import { mapGetters } from 'vuex';
import api from '@/common/api';
import UserTitleBadge from './UserTitleBadge';

const SEEN_PREFIX = 'honor_weekly_seen:';
const MUTED_PREFIX = 'honor_weekly_muted:';

export default {
  name: 'WeeklyHonorModal',
  components: { UserTitleBadge },
  data() {
    return {
      visible: false,
      honor: null,
      muteFuture: false,
      checkedUid: '',
    };
  },
  computed: {
    ...mapGetters(['isAuthenticated', 'userInfo']),
    accentHex() {
      const c = this.honor && this.honor.badgeColor;
      return c && /^#[0-9a-fA-F]{6}$/.test(c) ? c : '#2563eb';
    },
    heroStyle() {
      const hex = this.accentHex;
      const r = parseInt(hex.slice(1, 3), 16);
      const g = parseInt(hex.slice(3, 5), 16);
      const b = parseInt(hex.slice(5, 7), 16);
      return {
        background: `linear-gradient(135deg, rgba(${r}, ${g}, ${b}, 0.16) 0%, rgba(${r}, ${g}, ${b}, 0.05) 100%)`,
        borderBottom: `1px solid rgba(${r}, ${g}, ${b}, 0.18)`,
      };
    },
    highlightBadges() {
      const list = (this.honor && this.honor.earnedBadges) || [];
      return list.filter((b) => b && b.badgeType !== 'TIER' || list.length === 1).slice(0, 6);
    },
  },
  watch: {
    isAuthenticated: {
      immediate: true,
      handler() {
        this.maybeCheck();
      },
    },
    'userInfo.uid'() {
      this.maybeCheck();
    },
    '$route.path'() {
      this.maybeCheck();
    },
  },
  methods: {
    isBlockedRoute() {
      const path = (this.$route && this.$route.path) || '';
      return path.startsWith('/contest') || path.startsWith('/admin');
    },
    async maybeCheck() {
      if (!this.isAuthenticated || !this.userInfo || !this.userInfo.uid) {
        this.checkedUid = '';
        this.visible = false;
        return;
      }
      if (this.isBlockedRoute()) {
        return;
      }
      const uid = this.userInfo.uid;
      if (this.checkedUid === uid) {
        return;
      }
      if (window.localStorage.getItem(MUTED_PREFIX + uid) === '1') {
        this.checkedUid = uid;
        return;
      }
      this.checkedUid = uid;
      try {
        const res = await api.getUserAlgorithmTitle(uid);
        const info = res && res.data && res.data.data;
        if (!info || !info.title || info.hidden || !info.snapshotVersion) {
          return;
        }
        const seenVersion = window.localStorage.getItem(SEEN_PREFIX + uid);
        if (seenVersion === String(info.snapshotVersion)) {
          return;
        }
        if (this.isBlockedRoute()) {
          this.checkedUid = '';
          return;
        }
        this.honor = info;
        this.muteFuture = false;
        this.visible = true;
      } catch (e) {
        console.warn('Failed to check weekly honor snapshot', e);
      }
    },
    markSeen() {
      if (!this.honor || !this.userInfo || !this.userInfo.uid) {
        return;
      }
      const uid = this.userInfo.uid;
      if (this.honor.snapshotVersion) {
        window.localStorage.setItem(SEEN_PREFIX + uid, String(this.honor.snapshotVersion));
      }
      if (this.muteFuture) {
        window.localStorage.setItem(MUTED_PREFIX + uid, '1');
      }
    },
    closeModal() {
      this.markSeen();
      this.visible = false;
    },
    goManage() {
      this.markSeen();
      this.visible = false;
      this.$router.push('/user-home').catch(() => {});
    },
  },
};
</script>

<style scoped>
.weekly-honor-card {
  border-radius: 12px;
  overflow: hidden;
  color: var(--text, #1f2937);
}
.weekly-honor-hero {
  padding: 28px 22px 18px;
  text-align: center;
}
.weekly-honor-eyebrow {
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--muted, #4b5563);
  margin-bottom: 12px;
}
.weekly-honor-main-badge {
  margin-bottom: 16px;
}
.weekly-honor-main-badge /deep/ .honor-badge {
  margin-left: 0;
  font-size: 15px;
  padding: 5px 16px;
}
.weekly-honor-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.kpi-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 6px;
  border-radius: 8px;
  background: var(--surface, rgba(255, 255, 255, 0.72));
  border: 1px solid var(--line, rgba(0, 0, 0, 0.06));
}
.kpi-item strong {
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}
.kpi-item span {
  font-size: 11.5px;
  color: var(--muted, #6b7280);
}
.weekly-honor-body {
  padding: 16px 20px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.section-label {
  font-size: 12px;
  color: var(--muted, #6b7280);
  margin-bottom: 8px;
}
.highlight-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.highlight-chip {
  margin-left: 0 !important;
}
.progress-line {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12.5px;
  margin-bottom: 6px;
}
.progress-num {
  color: var(--muted, #6b7280);
  font-variant-numeric: tabular-nums;
}
.chase-box {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--soft, rgba(33, 124, 158, 0.07));
  border: 1px solid var(--line, rgba(33, 124, 158, 0.16));
  font-size: 12.5px;
}
.weekly-honor-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--line, #e5e7eb);
  flex-wrap: wrap;
}
.footer-btns {
  display: flex;
  gap: 8px;
}
</style>

<style>
.weekly-honor-modal {
  border-radius: 14px;
  overflow: hidden;
}
.weekly-honor-modal .el-dialog__header {
  padding: 0;
}
.weekly-honor-modal .el-dialog__headerbtn {
  top: 12px;
  right: 14px;
  z-index: 2;
}
.weekly-honor-modal .el-dialog__body {
  padding: 0;
}
</style>
