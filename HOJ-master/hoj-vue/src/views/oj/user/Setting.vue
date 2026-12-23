<template>
  <section class="collection-page setting-page">
    <header class="collection-heading">
      <div>
        <h1>{{ $t('m.NavBar_Setting') || '个人设置' }}</h1>
        <p>管理账号安全、个人资料、跨平台账号关联、插件采集与快捷键。</p>
      </div>
    </header>

    <div class="setting-layout">
      <nav class="setting-nav" aria-label="设置分类">
        <div class="setting-nav-group-label">基础设置</div>
        <button
          v-for="item in basicSections"
          :key="item.key"
          type="button"
          class="setting-nav-item"
          :class="{ 'is-active': activeName === item.key }"
          :aria-current="activeName === item.key ? 'page' : null"
          @click="selectSection(item.key)"
        >
          <span class="setting-nav-icon"><i :class="item.icon" aria-hidden="true" /></span>
          <span class="setting-nav-text">
            <strong>{{ item.label }}</strong>
            <small>{{ item.desc }}</small>
          </span>
        </button>
        <div class="setting-nav-group-label is-advanced">进阶与外部工具</div>
        <button
          v-for="item in advancedSections"
          :key="item.key"
          type="button"
          class="setting-nav-item"
          :class="{ 'is-active': activeName === item.key }"
          :aria-current="activeName === item.key ? 'page' : null"
          @click="selectSection(item.key)"
        >
          <span class="setting-nav-icon"><i :class="item.icon" aria-hidden="true" /></span>
          <span class="setting-nav-text">
            <strong>{{ item.label }}</strong>
            <small>{{ item.desc }}</small>
          </span>
        </button>
      </nav>

      <el-card shadow="never" class="setting-content-card">
        <div slot="header" class="setting-panel-head">
          <h2>{{ currentSection.label }}</h2>
          <p>{{ currentSection.desc }}</p>
        </div>

        <component v-if="activeName === 'Account'" :is="Account" />
        <component v-else-if="activeName === 'UserInfo'" :is="UserInfo" />
        <div v-else-if="activeName === 'Shortcuts'" class="shortcut-settings">
          <div class="shortcut-item">
            <div class="shortcut-copy">
              <strong>草稿板画布缩放</strong>
              <small>鼠标位于绘图区时生效。</small>
            </div>
            <el-select v-model="canvasZoom" size="small" aria-label="画布缩放快捷键">
              <el-option v-for="option in canvasZoomOptions" :key="option.value" :label="option.label" :value="option.value" />
            </el-select>
          </div>
          <small v-if="!shortcutSaved" class="shortcut-error" role="status">当前浏览器无法保存快捷键。</small>
        </div>
        <ExternalAccounts v-else-if="activeName === 'Platforms' && currentUid" :uid="currentUid" />
        <CaptureConnection v-else-if="activeName === 'Capture' && currentUid" :key="currentUid + ':' + $store.getters.authEpoch" />
        <McpTokenManager v-else-if="activeName === 'Mcp' && currentUid" :key="'mcp:' + currentUid + ':' + $store.getters.authEpoch" />
      </el-card>
    </div>
  </section>
</template>
<script>
import ExternalAccounts from '@/components/oj/learning/ExternalAccounts';
import CaptureConnection from '@/components/oj/setting/CaptureConnection';
import McpTokenManager from '@/components/oj/setting/McpTokenManager';
import { canvasZoomOptions, learningShortcuts, setCanvasZoomShortcut } from '@/common/learningShortcuts';
const Account = () => import('@/components/oj/setting/Account');
const UserInfo = () => import('@/components/oj/setting/UserInfo');
const VALID_KEYS = ['Account', 'UserInfo', 'Platforms', 'Capture', 'Mcp', 'Shortcuts'];
export default {
  components: {
    CaptureConnection,
    McpTokenManager,
    ExternalAccounts,
    Account,
    UserInfo,
  },
  computed: {
    basicSections() {
      return this.sections.filter(item => ['Account', 'UserInfo', 'Shortcuts'].includes(item.key));
    },
    advancedSections() {
      return this.sections.filter(item => ['Platforms', 'Capture', 'Mcp'].includes(item.key));
    },
    sections() {
      return [
        { key: 'Account', icon: 'el-icon-lock', label: this.$t('m.Account_Setting'), desc: '修改密码与绑定邮箱' },
        { key: 'UserInfo', icon: 'el-icon-user', label: this.$t('m.UserInfo_Setting'), desc: '头像、昵称与个人简介' },
        { key: 'Platforms', icon: 'el-icon-connection', label: '跨平台账号关联', desc: 'CF / AtCoder / 牛客同步' },
        { key: 'Capture', icon: 'el-icon-collection', label: '浏览器题面采集', desc: 'HOJKit 插件连接与授权' },
        { key: 'Mcp', icon: 'el-icon-cpu', label: 'MCP / 外部 Agent', desc: 'Codex 与 DeepSeek Harness 令牌' },
        { key: 'Shortcuts', icon: 'el-icon-key', label: '快捷键设置', desc: '草稿画板与操作习惯' },
      ];
    },
    currentSection() {
      return this.sections.find(item => item.key === this.activeName) || this.sections[0];
    },
    canvasZoom: {
      get() { return learningShortcuts.canvasZoom; },
      set(value) { this.shortcutSaved = setCanvasZoomShortcut(value); },
    },
    currentUid() {
      return this.$store.getters.isAuthenticated ? this.$store.getters.userInfo.uid || '' : '';
    },
  },
  data() {
    return {
      Account: 'Account',
      UserInfo: 'UserInfo',
      activeName: 'Account',
      canvasZoomOptions,
      shortcutSaved: true,
    };
  },
  created() {
    const tab = this.$route.query.tab;
    if (tab && VALID_KEYS.includes(tab)) {
      this.activeName = tab;
    }
  },
  watch: {
    '$route.query.tab'(tab) {
      if (tab && VALID_KEYS.includes(tab) && this.activeName !== tab) {
        this.activeName = tab;
      }
    },
  },
  methods: {
    selectSection(key) {
      this.activeName = key;
      if (this.$route.query.tab !== key) {
        this.$router.replace({ query: { ...this.$route.query, tab: key } }).catch(() => {});
      }
    },
  },
};
</script>
<style scoped>
.setting-page {
  max-width: 1180px;
}
.setting-layout {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}
.setting-nav-group-label {
  font-size: 11px;
  font-weight: 600;
  color: var(--muted, #657c88);
  padding: 6px 12px 2px;
  letter-spacing: 0.04em;
}
.setting-nav-group-label.is-advanced {
  margin-top: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line, #e5edf1);
}
.setting-nav {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px;
  background: var(--surface, #ffffff);
  border: 1px solid var(--line, #d8e5eb);
  border-radius: 14px;
  box-shadow: var(--shadow, none);
}
.setting-nav-item {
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
.setting-nav-item:hover {
  background: var(--soft, #f4f8fa);
}
.setting-nav-item.is-active {
  background: var(--primary-soft, rgba(33, 124, 158, .1));
  border-color: rgba(33, 124, 158, .28);
  color: var(--accent, #217c9e);
}
.setting-nav-icon {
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
.setting-nav-item.is-active .setting-nav-icon {
  background: var(--primary, #217c9e);
  color: var(--on-primary, #ffffff);
}
.setting-nav-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.setting-nav-text strong {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.3;
}
.setting-nav-text small {
  font-size: 12px;
  color: var(--muted, #657c88);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.setting-panel-head h2 {
  margin: 0 0 4px;
  font-size: 18px;
  font-weight: 600;
  color: var(--text, #233e4c);
}
.setting-panel-head p {
  margin: 0;
  font-size: 13px;
  color: var(--muted, #657c88);
}
.shortcut-settings {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.shortcut-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 10px;
  background: var(--soft, #f4f8fa);
  border: 1px solid var(--line, #d8e5eb);
}
.shortcut-copy {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.shortcut-copy strong {
  font-size: 14px;
  color: var(--text, #233e4c);
}
.shortcut-copy small {
  font-size: 12px;
  color: var(--muted, #657c88);
}
.shortcut-item .el-select {
  width: 168px;
}
.shortcut-error {
  color: #cf524e;
  font-size: 12.5px;
}
@media (max-width: 860px) {
  .setting-layout {
    grid-template-columns: 1fr;
    gap: 14px;
  }
  .setting-nav-group-label {
  font-size: 11px;
  font-weight: 600;
  color: var(--muted, #657c88);
  padding: 6px 12px 2px;
  letter-spacing: 0.04em;
}
.setting-nav-group-label.is-advanced {
  margin-top: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line, #e5edf1);
}
.setting-nav {
    flex-direction: row;
    overflow-x: auto;
    padding: 8px;
  }
  .setting-nav-item {
    width: auto;
    flex-shrink: 0;
    padding: 8px 12px;
  }
  .setting-nav-text small {
    display: none;
  }
}
</style>
