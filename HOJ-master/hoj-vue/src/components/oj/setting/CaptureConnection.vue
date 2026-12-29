<template>
  <div v-loading="busy">
    <div class="capture-bridge-status" role="status" aria-live="polite">
      <div class="capture-bridge-head">
        <el-tag v-if="ext" size="small" :type="bridgeTagType">{{ bridgeTitle }}</el-tag>
        <el-tag v-else size="small" type="info">正在检测 CDUTETC Kit…</el-tag>
        <el-button size="mini" :loading="probing" @click="checkExtension">重新检测 CDUTETC Kit</el-button>
      </div>
      <p v-if="bridgeDetail" class="capture-bridge-detail">{{ bridgeDetail }}</p>
      <p class="capture-bridge-langs">支持 CF 远程提交语言：C++ 17/20/23、Python 3、PyPy 3、Java</p>
    </div>
    <p>生成采集密钥后，将完整密钥粘贴到 CDUTETC Kit 扩展的「设置 → 连接 CDUTETC OJ」，扩展会识别本站地址。</p>
    <p v-if="expiresAt">密钥有效期至 {{ new Date(expiresAt).toLocaleString() }}</p>
    <p v-if="error" role="alert" class="capture-connection-error">{{ error }}</p>
    <el-input v-if="key" :value="key" readonly aria-label="CDUTETC OJ 题面采集密钥">
      <el-button slot="append" @click="copy">复制</el-button>
    </el-input>
    <div class="capture-connection-actions">
      <el-button type="primary" size="small" :disabled="busy" @click="issue">{{ expiresAt ? '更换采集密钥' : '生成采集密钥' }}</el-button>
      <el-button v-if="expiresAt" size="small" :disabled="busy" @click="revoke">撤销采集密钥</el-button>
    </div>
  </div>
</template>

<script>
import axios from 'axios';
import { errorMessage, responseData } from '@/common/objective';
import { probeHojkitStatus } from '@/common/hojkitBridge';

const endpoint = '/api/remote-captures/credential';
const options = { hojInlineError: true };

function connectionKey(secret) {
  const origin = btoa(window.location.origin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `HOJ1.${origin}.${secret}`;
}

export default {
  name: 'CaptureConnection',
  data: () => ({ busy: false, probing: false, ext: null, key: '', expiresAt: null, error: '' }),
  computed: {
    bridgeTagType() {
      if (!this.ext) return 'info';
      return {
        READY: 'success',
        ORIGIN_NOT_CONNECTED: 'warning',
        HTTP_ORIGIN_UNSUPPORTED: 'danger',
        UNREACHABLE: 'warning',
      }[this.ext.state] || 'info';
    },
    bridgeTitle() {
      if (!this.ext) return '检测中';
      if (this.ext.state === 'READY') return `CDUTETC Kit v${this.ext.version} 已在线 · 本站桥接就绪`;
      if (this.ext.state === 'ORIGIN_NOT_CONNECTED') return `CDUTETC Kit v${this.ext.version} 已在线 · 尚未连接本站`;
      if (this.ext.state === 'HTTP_ORIGIN_UNSUPPORTED') return '当前 HTTP 地址不支持扩展桥接';
      return '未收到 CDUTETC Kit 桥接响应';
    },
    bridgeDetail() {
      if (!this.ext) return '';
      if (this.ext.state === 'READY') {
        return this.ext.isHttps
          ? 'HTTPS 站点桥接权限已授予，可在题目页、比赛页和 VP 中使用远程提交。'
          : '本地桥接正常，可在题目页、比赛页和 VP 中使用远程提交。';
      }
      if (this.ext.state === 'ORIGIN_NOT_CONNECTED') {
        return '请在下方生成并复制采集密钥，粘贴到 CDUTETC Kit 设置「连接 CDUTETC OJ」后刷新本页。';
      }
      if (this.ext.state === 'HTTP_ORIGIN_UNSUPPORTED') {
        return `当前为非本地 HTTP 地址（${this.ext.origin}），浏览器扩展仅支持 HTTPS 域名或 localhost / 127.0.0.1 桥接。`;
      }
      if (this.ext.isHttps) {
        return '请确认已安装并启用 CDUTETC Kit，在扩展设置中粘贴密钥后点击「Enable Codeforces bridge」授予当前 HTTPS 域名权限，再刷新本页。';
      }
      return '请确认已在浏览器安装并启用 CDUTETC Kit 扩展，加载完成后刷新本页。';
    },
  },
  mounted() {
    this.run(() => axios.get(endpoint, options));
    this.checkExtension();
  },
  methods: {
    async checkExtension() {
      if (this.probing) return;
      this.probing = true;
      try {
        this.ext = await probeHojkitStatus();
      } finally {
        this.probing = false;
      }
    },
    async run(action) {
      this.busy = true;
      this.error = '';
      try {
        const data = responseData(await action());
        this.key = data.key ? connectionKey(data.key) : '';
        this.expiresAt = data.expiresAt;
      } catch (error) {
        this.error = errorMessage(error);
      } finally {
        this.busy = false;
      }
    },
    issue() { this.run(() => axios.post(endpoint, null, options)); },
    revoke() { this.run(() => axios.delete(endpoint, options)); },
    async copy() {
      try {
        await navigator.clipboard.writeText(this.key);
        this.$message.success('采集密钥已复制');
      } catch (_) {
        this.error = '请选中密钥后手动复制';
      }
    },
  },
};
</script>

<style scoped>
.capture-bridge-status { margin-bottom: 14px; padding: 10px 12px; border: 1px solid var(--line, #dce5eb); border-radius: 6px; background: var(--soft, #f4f9fb); }
.capture-bridge-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.capture-bridge-detail, .capture-bridge-langs { margin: 8px 0 0; font-size: 12px; line-height: 1.6; color: var(--muted, #5c7582); }
.capture-connection-actions { display: flex; gap: 8px; margin-top: 12px; }
.capture-connection-error { color: var(--danger, #c93737); }
</style>
