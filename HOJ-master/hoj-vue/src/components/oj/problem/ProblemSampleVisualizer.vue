<template>
  <section class="problem-sample-visualizer" aria-label="样例可视化">
    <div ref="mount" class="visualizer-mount"></div>
    <p v-if="!tests.length" class="visualizer-hint">当前题目暂无结构化样例，可点击上方 ✎ 按钮粘贴自定义输入进行绘制。</p>
  </section>
</template>

<script>
import { mountSampleVisualizer } from '@/common/sampleVisualizer';

function plainText(html) {
  return String(html || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
}

export default {
  name: 'ProblemSampleVisualizer',
  props: {
    problem: { type: Object, default: null },
    active: Boolean,
  },
  data: () => ({ ctl: null, observer: null }),
  computed: {
    tests() {
      const list = this.problem && Array.isArray(this.problem.examples) ? this.problem.examples : [];
      return list.map(ex => ({
        input: String((ex && ex.input) || '').trim(),
        expected: String((ex && ex.output) || '').trim(),
      }));
    },
    statementText() {
      if (!this.problem) return '';
      return plainText((this.problem.description || '') + '\n' + (this.problem.input || '')).slice(0, 20000);
    },
    problemLabel() {
      if (!this.problem) return '样例';
      return this.problem.problemId || this.problem.title || '样例';
    },
    signature() {
      const id = this.problem ? (this.problem.id || this.problem.problemId || '') : '';
      return id + ':' + JSON.stringify(this.tests);
    },
  },
  watch: {
    signature() {
      if (this.ctl) {
        this.ctl.setTests(this.tests, {
          problemLabel: this.problemLabel,
          statementText: this.statementText,
        });
      }
    },
    active(visible) {
      if (visible && this.ctl) {
        this.$nextTick(() => {
          if (this.ctl) this.ctl.repaint();
        });
      }
    },
  },
  mounted() {
    if (!this.$refs.mount) return;
    this.ctl = mountSampleVisualizer(this.$refs.mount, {
      tests: this.tests,
      statementText: this.statementText,
      problemLabel: this.problemLabel,
    });
    if (typeof ResizeObserver !== 'undefined') {
      this.observer = new ResizeObserver(entries => {
        const rect = entries[0] && entries[0].contentRect;
        if (rect && rect.width > 0 && rect.height > 0 && this.ctl) {
          this.ctl.repaint();
        }
      });
      this.observer.observe(this.$refs.mount);
    }
  },
  beforeDestroy() {
    if (this.observer) {
      this.observer.disconnect();
      this.observer = null;
    }
    if (this.ctl) {
      this.ctl.destroy();
      this.ctl = null;
    }
  },
};
</script>

<style scoped>
.problem-sample-visualizer {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 320px;
}
.visualizer-mount {
  flex: 1 1 auto;
  min-height: 300px;
  border: 1px solid var(--line, #dce3ec);
  border-radius: 8px;
  overflow: hidden;
  background: var(--panel, #fff);
}
.visualizer-hint {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--muted, #6b7280);
}
</style>
