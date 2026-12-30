<template>
  <div v-if="detail && detail.available && detail.source" class="remote-language-switch">
    <div class="remote-language-actions">
      <el-radio-group v-if="detail.translation"
        :value="language" size="small" aria-label="题面语言" @input="select">
        <el-radio-button label="en">English</el-radio-button>
        <el-radio-button label="zh">中文</el-radio-button>
      </el-radio-group>
      <a v-if="showSourceLink" :href="detail.sourceUrl" target="_blank" rel="noopener noreferrer">{{ detail.platform === 'QOJ' ? 'QOJ 原题' : detail.platform === 'NOWCODER' ? '牛客原题' : detail.platform === 'ATCODER' ? 'AtCoder' : 'Codeforces' }} <i class="el-icon-top-right" /></a>
    </div>
    <p v-if="language">{{ language === sourceCode ? (detail.source.origin === 'SOURCE' ? '源站原文' : '管理员录入的原文') : '管理员核对的译文' }} · 原文版本 {{ detail.source.contentHash.slice(0, 10) }}</p>
    <p v-if="detail.translationStale && sourceCode !== 'zh'">原文已更新，译文核对中，当前显示英文原文。</p>
  </div>
</template>
<script>
import api from '@/common/api';
export default {
  name: 'RemoteLanguageSwitch',
  props: { pid: { type: Number, required: true }, showSourceLink: { type: Boolean, default: true } },
  data: () => ({ detail: null, language: '', epoch: 0, disposed: false }),
  computed: {
    sourceCode() { return this.detail && this.detail.sourceLanguage === 'zh-CN' ? 'zh' : 'en'; },
    translationCode() { return this.sourceCode === 'zh' ? 'en' : 'zh'; },
  },
  watch: { pid: { immediate: true, handler() { this.load(); } } },
  beforeDestroy() { this.disposed = true; this.epoch++; },
  methods: {
    async load() {
      const epoch = ++this.epoch;
      const pid = this.pid;
      this.detail = null;
      this.language = '';
      try {
        const res = await api.publicRemoteStatement(pid);
        if (!this.disposed && epoch === this.epoch && pid === this.pid) {
          this.detail = res.data.data;
          if (this.detail && this.detail.available && this.detail.source) {
            const hasValidZh = (this.sourceCode === 'zh') || (this.detail.translation && !this.detail.translationStale);
            this.select(hasValidZh ? 'zh' : this.sourceCode);
          }
        }
      } catch (_) {}
    },
    select(language) {
      if (!this.detail) return;
      const allowed = [this.sourceCode, ...(this.detail.translation ? [this.translationCode] : [])];
      if (!allowed.includes(language)) return;
      this.language = language;
      const version = language === this.sourceCode ? this.detail.source : this.detail.translation;
      this.$emit('change', { pid: this.pid, language, content: version ? version.content : null });
    },
  },
};
</script>
<style scoped>
.remote-language-switch { padding: 16px 0; border-top: 1px solid var(--line); border-bottom: 1px solid var(--line); margin: 18px 0; }.remote-language-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px 16px; }.remote-language-switch a { color: var(--accent); font-size: 12px; }.remote-language-switch p { color: var(--muted); font-size: 11px; line-height: 1.8; margin: 10px 0 0; }.remote-language-switch a:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
</style>
