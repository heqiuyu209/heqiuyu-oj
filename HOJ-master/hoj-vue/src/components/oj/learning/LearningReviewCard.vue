<template>
  <section class="learning-review">
    <el-button size="small" :disabled="busy" @click="load">{{ kind === 'contest' ? '复盘我的比赛' : '复盘这份计划' }}</el-button>
    <template v-if="review">
      <dl><template v-for="(value, metric) in metrics"><dt :key="metric">{{ metric }}</dt><dd :key="metric + '-value'">{{ value }}</dd></template></dl>
      <p v-if="model.configured">本次解释会把上表指标发送到 {{ model.model }} · {{ model.baseUrl }}。</p>
      <el-button v-if="model.configured" size="small" :disabled="busy" @click="explain">同意发送并解释指标</el-button>
      <p v-if="answer" class="answer">{{ answer }}</p>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
  </section>
</template>
<script>
import api from '@/common/api';
import { responseData, errorMessage } from '@/common/objective';
export default {
  props: { kind: String, targetId: [Number, String] },
  data: () => ({ review: null, model: {}, answer: '', busy: false, error: '' }),
  computed: { metrics() { const result = { ...this.review.material }; delete result.kind; return result; } },
  methods: {
    async load() {
      this.busy = true; this.review = null; this.answer = ''; this.error = '';
      try {
        const [r, m] = await Promise.all([api.learningReview(this.kind, this.targetId), api.aiSettings().then(responseData).catch(() => ({}))]);
        this.review = responseData(r); this.model = m;
      } catch (e) { this.error = errorMessage(e); } finally { this.busy = false; }
    },
    async explain() {
      this.busy = true; this.error = ''; this.answer = '';
      try {
        this.answer = responseData(await api.explainLearningReview(this.kind, this.targetId, {
          allowReview: true, materialFingerprint: this.review.materialFingerprint, modelFingerprint: this.model.fingerprint,
        })).content;
      } catch (e) { this.error = errorMessage(e); this.review = null; } finally { this.busy = false; }
    },
  },
};
</script>
<style scoped>
.learning-review { margin: 12px 0; }
dl { display: grid; grid-template-columns: max-content auto; gap: 6px 20px; }
dd { margin: 0; font-variant-numeric: tabular-nums; }
.answer { white-space: pre-wrap; }
</style>
