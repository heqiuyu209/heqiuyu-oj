<template>
  <nav class="problem-navigation" aria-label="题目类型">
    <router-link to="/problem" :class="{ selected: !objective && !paper }" :aria-current="!objective && !paper ? 'page' : null">
      <i class="el-icon-edit-outline" aria-hidden="true" />
      <strong>编程题</strong><span>代码与算法实践</span>
    </router-link>
    <router-link v-if="showObjective" to="/objective" :class="{ selected: objective }" :aria-current="objective ? 'page' : null">
      <i class="el-icon-circle-check" aria-hidden="true" />
      <strong>客观题</strong><span>选择、判断与填空练习</span>
    </router-link>
    <router-link v-if="showPapers" to="/papers" :class="{ selected: paper }" :aria-current="paper ? 'page' : null">
      <i class="el-icon-document" aria-hidden="true" /><strong>套卷</strong><span>多种题型，完整作答</span>
    </router-link>
  </nav>
</template>
<script>
import api from '@/common/api';
import { responseData } from '@/common/objective';

export default {
  name: 'ProblemNavigation',
  data: () => ({ hasObjectives: false, hasPapers: false }),
  computed: {
    objective() { return this.$route.path.split('/')[1] === 'objective'; },
    paper() { return this.$route.path.split('/')[1] === 'papers'; },
    isAdmin() {
      const roles = (this.$store.getters.userInfo && this.$store.getters.userInfo.roleList) || [];
      return roles.some(r => r === 'root' || r === 'admin');
    },
    showObjective() { return this.objective || this.isAdmin || this.hasObjectives; },
    showPapers() { return this.paper || this.isAdmin || this.hasPapers; },
  },
  mounted() {
    if (this.$store.getters.isAuthenticated) {
      this.probeBanks();
    }
  },
  methods: {
    async probeBanks() {
      try {
        const res = responseData(await api.objectiveQuestions({ page: 1, limit: 1 }, { hojInlineError: true }));
        const total = res && (res.total != null ? Number(res.total) : (Array.isArray(res.records || res.items) ? (res.records || res.items).length : 0));
        this.hasObjectives = total > 0;
      } catch (_) {
        this.hasObjectives = false;
      }
      try {
        const res = responseData(await api.papers({ page: 1, limit: 1 }, { hojInlineError: true }));
        const total = res && (res.total != null ? Number(res.total) : (Array.isArray(res.records || res.items) ? (res.records || res.items).length : 0));
        this.hasPapers = total > 0;
      } catch (_) {
        this.hasPapers = false;
      }
    },
  },
};
</script>
<style scoped>
.problem-navigation { display: flex; gap: 8px; border-bottom: 1px solid var(--line); margin-bottom: 22px; }
.problem-navigation a { display: flex; align-items: center; gap: 10px; min-height: 58px; padding: 8px 22px; border-bottom: 3px solid transparent; color: var(--muted); text-decoration: none; }
.problem-navigation i { font-size: 22px; }
.problem-navigation strong { font-size: 18px; white-space: nowrap; }
.problem-navigation span { font-size: 13px; }
@media (max-width: 1050px) { .problem-navigation span { display: none; } }
.problem-navigation a:hover { color: var(--accent); background: var(--soft); }
.problem-navigation a.selected { border-bottom-color: var(--accent); color: var(--accent); background: var(--primary-soft); }
.problem-navigation a:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
@media (max-width: 700px) {
  .problem-navigation { gap: 0; margin-bottom: 16px; }
  .problem-navigation a { flex: 1; justify-content: center; gap: 8px; padding: 8px 10px; min-height: 52px; }
  .problem-navigation span { display: none; }
  .problem-navigation strong { font-size: 16px; }
}
</style>
