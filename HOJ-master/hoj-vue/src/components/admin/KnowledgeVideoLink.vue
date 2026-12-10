<template>
  <section class="knowledge-source-panel video-link-import" aria-label="视频链接转讲义">
    <label>视频链接<el-input v-model="url" placeholder="https://www.bilibili.com/video/BV…" aria-label="B 站视频链接" :disabled="saving" maxlength="2048" /></label>
    <label>已有字幕（可选）<input type="file" accept=".srt,.vtt" :disabled="saving" @change="choose" /></label>
    <p class="knowledge-muted">读取当前分 P 的公开字幕，按时间整理为可编辑的讲义。也可以使用自己的 SRT 或 VTT 字幕。</p>
    <p v-if="error" class="knowledge-error" role="alert">{{ error }}</p>
    <div class="knowledge-actions"><el-button type="primary" :loading="saving" :disabled="!url.trim() || saving" @click="generate">生成讲义草稿</el-button><el-button type="text" :disabled="saving" @click="close">收起</el-button></div>
  </section>
</template>
<script>
import api from '@/common/api';
import authoringGuard, { confirmAuthoringDiscard } from '@/common/authoringGuard';
import { errorMessage, responseData } from '@/common/objective';
import { videoPageLink, readSubtitles, lectureDraft } from '@/common/knowledgeLecture';
export default {
  name: 'KnowledgeVideoLink', mixins: [authoringGuard], props: { title: { type: String, default: '' } },
  data: () => ({ url: '', file: null, saving: false, error: '' }),
  computed: { authoringState() { return { url: this.url, file: this.file && this.file.name }; } },
  mounted() { this.markAuthoringClean(); },
  methods: {
    choose(event) {
      const file = event.target.files[0]; this.error = ''; this.file = null;
      if (!file) return;
      if (!/\.(srt|vtt)$/i.test(file.name) || file.size > 2 * 1024 * 1024) {
        event.target.value = ''; this.error = '请选择 2 MiB 以内的 SRT 或 VTT 字幕。'; return;
      }
      this.file = file;
    },
    async close() { if (await confirmAuthoringDiscard(this)) this.$emit('close'); },
    async generate() {
      if (this.saving) return;
      this.saving = true; this.error = '';
      try {
        const link = videoPageLink(this.url);
        let source;
        if (this.file) {
          const text = new TextDecoder('utf-8', { fatal: true }).decode(await this.file.arrayBuffer());
          source = { url: link, title: this.title || this.file.name.replace(/\.(srt|vtt)$/i, ''), segments: readSubtitles(text) };
        } else {
          source = responseData(await api.knowledgeVideoLink(link));
        }
        if (!this._isDestroyed) this.$emit('draft', lectureDraft(this.title || source.title, source.url, source.segments));
      } catch (error) {
        if (!this._isDestroyed) this.error = error.data || error.response ? errorMessage(error) : (error.message || '无法读取视频字幕。');
      } finally { if (!this._isDestroyed) this.saving = false; }
    },
  },
};
</script>
<style scoped>
.video-link-import label { display: block; margin: 8px 0; }
.video-link-import input[type=file] { display: block; margin-top: 6px; max-width: 100%; }
</style>
