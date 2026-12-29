<template>
  <div v-if="active" class="proctor-banner" :class="bannerClass">
    <div class="proctor-banner-left">
      <i :class="statusIcon" aria-hidden="true" />
      <span>
        <strong>{{ proctorMode === 2 ? 'L2 插件监考' : 'L1 监考模式' }}</strong>
        · {{ statusMessage }}
      </span>
    </div>
    <div class="proctor-banner-actions">
      <el-button
        v-if="proctorMode === 2 && !extConnected"
        size="mini"
        type="primary"
        plain
        :loading="binding"
        @click="initSession(true)"
      >
        连接 CDUTETC Kit 插件
      </el-button>
    </div>
  </div>
</template>

<script>
import api from '@/common/api';
import { responseData } from '@/common/objective';

const PROCTOR_CHANNEL = 'hoj-proctor-v1';

export default {
  name: 'ContestProctorGuard',
  props: {
    cid: { type: [Number, String], required: true },
    proctorMode: { type: Number, default: 0 },
    allowLocalIde: { type: Boolean, default: false },
    active: { type: Boolean, default: false },
    displayId: { type: String, default: '' },
  },
  data() {
    return {
      binding: false,
      extConnected: false,
      extError: '',
      blurStartedAt: 0,
      eventQueue: [],
      flushTimer: null,
      pollTimer: null,
      pendingNonce: '',
    };
  },
  computed: {
    bannerClass() {
      if (this.proctorMode === 2) {
        return this.extConnected ? 'is-ok' : 'is-warn';
      }
      return 'is-info';
    },
    statusIcon() {
      if (this.proctorMode === 2) {
        return this.extConnected ? 'el-icon-circle-check' : 'el-icon-warning';
      }
      return 'el-icon-view';
    },
    statusMessage() {
      if (this.proctorMode === 2) {
        if (this.extConnected) {
          return 'CDUTETC Kit 监考心跳正常（全程保持插件开启，切勿中途关闭）';
        }
        return this.extError || '本场要求开启 CDUTETC Kit 浏览器插件监考，未连接前无法看题或交题';
      }
      return this.allowLocalIde
        ? '已开启防作弊审计（允许本地 IDE 编码）'
        : '已开启网页行为取证（请勿切屏或大段粘贴外部代码）';
    },
  },
  watch: {
    active: {
      immediate: true,
      handler(val) {
        if (val) {
          this.start();
        } else {
          this.stop();
        }
      },
    },
    cid() {
      if (this.active) {
        this.stop();
        this.start();
      }
    },
  },
  beforeDestroy() {
    this.stop();
  },
  methods: {
    start() {
      this.stop();
      if (!this.active || !this.cid || !this.proctorMode) return;
      window.addEventListener('message', this.onWindowMessage);
      if (!this.allowLocalIde) {
        document.addEventListener('visibilitychange', this.onVisibilityChange);
        window.addEventListener('blur', this.onBlur);
        window.addEventListener('focus', this.onFocus);
      }
      this.flushTimer = setInterval(() => this.flushEvents(), 5000);
      this.initSession(false);
      if (this.proctorMode === 2) {
        this.pollTimer = setInterval(() => this.checkHeartbeatStatus(), 18000);
      }
    },
    stop() {
      this.flushEvents();
      window.removeEventListener('message', this.onWindowMessage);
      document.removeEventListener('visibilitychange', this.onVisibilityChange);
      window.removeEventListener('blur', this.onBlur);
      window.removeEventListener('focus', this.onFocus);
      if (this.flushTimer) { clearInterval(this.flushTimer); this.flushTimer = null; }
      if (this.pollTimer) { clearInterval(this.pollTimer); this.pollTimer = null; }
    },
    async initSession(manual) {
      if (!this.active || !this.cid) return;
      this.binding = true;
      this.extError = '';
      try {
        const data = responseData(await api.contestProctorSession({ cid: Number(this.cid) }));
        this.extConnected = !!data.heartbeatAlive;
        if (this.proctorMode === 2 && data.claimToken) {
          this.sendBindToExtension(data.claimToken, data.aiDomains || [], data.searchDomains || []);
        } else if (manual && this.proctorMode === 2 && !this.extConnected) {
          this.extError = '未能建立监考绑定，请确认已安装并启用 CDUTETC Kit 插件';
        }
      } catch (e) {
        if (manual) this.extError = '初始化监考会话失败，请稍后重试';
      } finally {
        this.binding = false;
      }
    },
    async checkHeartbeatStatus() {
      if (!this.active || this.proctorMode !== 2) return;
      try {
        const data = responseData(await api.contestProctorSession({ cid: Number(this.cid) }));
        this.extConnected = !!data.heartbeatAlive;
        if (!this.extConnected && data.claimToken) {
          this.sendBindToExtension(data.claimToken, data.aiDomains || [], data.searchDomains || []);
        }
      } catch (_) {}
    },
    sendBindToExtension(claimToken, aiDomains, searchDomains) {
      const nonce = Array.from({ length: 16 }, () => Math.floor(Math.random() * 16).toString(16)).join('');
      this.pendingNonce = nonce;
      window.postMessage({
        channel: PROCTOR_CHANNEL,
        direction: 'page',
        action: 'bind',
        nonce,
        cid: Number(this.cid),
        claimToken,
        aiDomains,
        searchDomains,
      }, window.location.origin);
    },
    onWindowMessage(event) {
      if (event.source !== window || event.origin !== window.location.origin) return;
      const msg = event.data;
      if (!msg || msg.channel !== PROCTOR_CHANNEL || msg.direction !== 'extension') return;
      if (msg.action === 'bind-result') {
        if (this.pendingNonce && msg.nonce !== this.pendingNonce) return;
        if (msg.ok) {
          this.extConnected = true;
          this.extError = '';
        } else {
          this.extConnected = false;
          this.extError = msg.error || 'CDUTETC Kit 插件绑定监考失败，请检查插件连接设置';
        }
      } else if (msg.action === 'heartbeat-status') {
        this.extConnected = !!msg.ok;
        if (!msg.ok && msg.error) this.extError = msg.error;
      }
    },
    onVisibilityChange() {
      if (document.hidden) {
        this.markBlurStart();
      } else {
        this.markBlurEnd();
      }
    },
    onBlur() {
      this.markBlurStart();
    },
    onFocus() {
      this.markBlurEnd();
    },
    markBlurStart() {
      if (!this.blurStartedAt) {
        this.blurStartedAt = Date.now();
      }
    },
    markBlurEnd() {
      if (!this.blurStartedAt) return;
      const sec = Math.max(1, Math.round((Date.now() - this.blurStartedAt) / 1000));
      this.blurStartedAt = 0;
      if (sec >= 2) {
        this.enqueueEvent({
          displayId: this.displayId || '',
          eventType: 'BLUR',
          durationSec: sec,
        });
      }
    },
    reportPaste(charCount, originType) {
      if (!this.active || this.allowLocalIde) return;
      const len = Number(charCount) || 0;
      if (len < 60) return;
      this.enqueueEvent({
        displayId: this.displayId || '',
        eventType: originType === 'FILE_IMPORT' ? 'FILE_IMPORT' : 'PASTE',
        charCount: len,
      });
    },
    async reportSnapshot({ displayId, language, triggerType, deltaChars, codeText }) {
      if (!this.active || !this.cid || !displayId || typeof codeText !== 'string') return;
      if (this.allowLocalIde && triggerType !== 'SUBMIT') return;
      try {
        await api.contestProctorSnapshot({
          cid: Number(this.cid),
          displayId: String(displayId),
          language: language || '',
          triggerType: triggerType || 'TIMER',
          deltaChars: Number(deltaChars) || 0,
          codeText,
        });
      } catch (_) {}
    },
    enqueueEvent(item) {
      this.eventQueue.push(item);
      if (this.eventQueue.length >= 6) {
        this.flushEvents();
      }
    },
    async flushEvents() {
      if (!this.eventQueue.length || !this.cid) return;
      const batch = this.eventQueue.splice(0, 30);
      try {
        await api.contestProctorEvents({ cid: Number(this.cid), events: batch });
      } catch (_) {}
    },
  },
};
</script>

<style scoped>
.proctor-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 9px 14px;
  margin: 8px 0 12px;
  border-radius: 10px;
  border: 1px solid var(--line, #d8e5eb);
  font-size: 13px;
}
.proctor-banner-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.proctor-banner.is-ok {
  background: rgba(43, 138, 91, .1);
  border-color: rgba(43, 138, 91, .35);
  color: #1f6e47;
}
.proctor-banner.is-warn {
  background: rgba(207, 82, 78, .1);
  border-color: rgba(207, 82, 78, .4);
  color: #b64141;
}
.proctor-banner.is-info {
  background: var(--soft, #f4f8fa);
  color: var(--text, #233e4c);
}
:root[data-theme='dark'] .proctor-banner.is-ok {
  color: #6ee2a8;
}
:root[data-theme='dark'] .proctor-banner.is-warn {
  color: #f49592;
}
</style>
