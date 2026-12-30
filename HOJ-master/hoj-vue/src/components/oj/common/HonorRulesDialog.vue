<template>
  <el-dialog
    title="段位与荣誉称号规则"
    :visible.sync="dialogVisible"
    width="min(760px, 94vw)"
    append-to-body
    custom-class="honor-rules-dialog"
  >
    <div v-loading="loading" class="rules-body">
      <div v-if="nextTierProgress" class="progress-banner">
        <div class="progress-top">
          <span>
            当前综合分 <strong>{{ nextTierProgress.currentScore }}</strong>，距离下一段位
            <span class="tier-inline" :style="{ color: nextTierProgress.nextTierColor }">{{ nextTierProgress.nextTierName }}</span>
            还差 <strong>{{ nextTierProgress.gap }}</strong> 分
          </span>
          <span class="progress-target">{{ nextTierProgress.currentScore }} / {{ nextTierProgress.targetScore }}</span>
        </div>
        <el-progress :percentage="nextTierProgress.percent" :stroke-width="8" :color="nextTierProgress.nextTierColor" :show-text="false" />
      </div>

      <section class="rules-section">
        <h4>综合段位阶梯</h4>
        <p class="rules-note">{{ rules.formula || '综合分 = 独立过题数 × 15 + max(0, 比赛 Rating - 1400) + 覆盖方向数 × 25' }}</p>
        <div class="tier-list">
          <div v-for="tier in (rules.tiers || [])" :key="tier.code" class="tier-row">
            <UserTitleBadge :title-text="tier.name" badge-type="TIER" :badge-color="tier.color" size="md" />
            <span class="tier-threshold">综合分 &ge; {{ tier.minScore }}</span>
          </div>
        </div>
      </section>

      <section class="rules-section">
        <h4>方向榜首与多冠收敛</h4>
        <ul class="rules-ul">
          <li v-for="(item, idx) in (rules.convergence || [])" :key="idx">{{ item }}</li>
        </ul>
        <p class="rules-note">{{ rules.tieBreak }}</p>
      </section>

      <section class="rules-section" v-if="rules.weeklyBadgesEnabled !== false">
        <h4>每周动态勋章</h4>
        <div class="weekly-list">
          <div v-for="wb in (rules.weeklyBadges || [])" :key="wb.key" class="weekly-row">
            <UserTitleBadge :title-text="wb.name" badge-type="WEEKLY" :badge-color="wb.color" size="sm" />
            <span>{{ wb.rule }}</span>
          </div>
        </div>
      </section>

      <section class="rules-section">
        <h4>学校简称映射</h4>
        <div class="school-chips">
          <span v-for="s in (rules.schools || [])" :key="s.name" class="school-chip">
            {{ s.name }} &rarr; <strong>{{ s.alias }}</strong>
          </span>
          <span class="school-chip muted">其他/未填写 &rarr; <strong>{{ rules.defaultSchoolAlias || '本站' }}</strong></span>
        </div>
      </section>

      <p class="rules-footer-note">
        {{ rules.rebuildCycle || '每周一 02:00（Asia/Shanghai）全量重算' }}。可在个人主页自主选择展示哪枚已获得标签，或设置为隐藏。
      </p>
    </div>
  </el-dialog>
</template>

<script>
import api from '@/common/api';
import UserTitleBadge from './UserTitleBadge';

export default {
  name: 'HonorRulesDialog',
  components: { UserTitleBadge },
  props: {
    visible: { type: Boolean, default: false },
    nextTierProgress: { type: Object, default: null },
  },
  data() {
    return {
      loading: false,
      loaded: false,
      rules: {},
    };
  },
  computed: {
    dialogVisible: {
      get() {
        return this.visible;
      },
      set(val) {
        this.$emit('update:visible', val);
      },
    },
  },
  watch: {
    visible(val) {
      if (val && !this.loaded) {
        this.loadRules();
      }
    },
  },
  methods: {
    async loadRules() {
      this.loading = true;
      try {
        const res = await api.getHonorRules();
        this.rules = (res && res.data && res.data.data) || {};
        this.loaded = true;
      } catch (e) {
        this.$message.error('加载荣誉规则失败');
      } finally {
        this.loading = false;
      }
    },
  },
};
</script>

<style scoped>
.rules-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
  color: var(--text);
}
.progress-banner {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--soft);
  border: 1px solid var(--line);
}
.progress-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
  font-size: 13px;
}
.progress-target {
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
.tier-inline {
  font-weight: 700;
}
.rules-section h4 {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 700;
}
.rules-note {
  margin: 0 0 10px;
  font-size: 12.5px;
  color: var(--muted);
  line-height: 1.6;
}
.tier-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 8px;
}
.tier-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--soft);
  border: 1px solid var(--line);
}
.tier-threshold {
  font-size: 12.5px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
.rules-ul {
  margin: 0 0 8px;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.8;
}
.weekly-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.weekly-row {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}
.school-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.school-chip {
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--soft);
  border: 1px solid var(--line);
  font-size: 12.5px;
}
.school-chip.muted {
  color: var(--muted);
}
.rules-footer-note {
  margin: 0;
  font-size: 12px;
  color: var(--muted);
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
</style>
