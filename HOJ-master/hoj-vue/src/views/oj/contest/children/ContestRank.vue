<template>
  <div>
    <LearningReviewCard v-if="canReview" :key="reviewKey" kind="contest" :target-id="contest.id" />
    <component :is="currentView"></component>
  </div>
</template>

<script>
import { mapGetters } from 'vuex';
import { RULE_TYPE, CONTEST_STATUS } from '@/common/constants';
import LearningReviewCard from '@/components/oj/learning/LearningReviewCard';
const ACMContestRank = () => import('./ACMContestRank.vue');
const OIContestRank = () => import('./OIContestRank.vue');
const MixedContestRank = () => import('./MixedContestRank.vue');
const NullComponent = {
  name: 'null-component',
  template: '<div></div>',
};

export default {
  name: 'contest-rank',
  components: {
    LearningReviewCard,
    MixedContestRank,
    ACMContestRank,
    OIContestRank,
    NullComponent,
  },
  beforeCreate() {
    if (!this.$store.state.contest.contest.mixedPaperId && this.$store.state.contest.contestProblems.length === 0) {
      this.$store.dispatch('getContestProblems');
    }
  },
  computed: {
    ...mapGetters(['contestRuleType']),
    canReview() { return this.$store.getters.isAuthenticated && this.contest.id && !this.contest.mixedPaperId && this.$store.getters.contestStatus === CONTEST_STATUS.ENDED; },
    reviewKey() { return this.$store.getters.authEpoch + ':' + this.contest.id; },
    contest() { return this.$store.state.contest.contest; },
    currentView() {
      if (this.contest.mixedPaperId) return 'MixedContestRank';
      if (this.contestRuleType === null) {
        return 'NullComponent';
      }
      return this.contestRuleType === RULE_TYPE.ACM
        ? 'ACMContestRank'
        : 'OIContestRank';
    },
  },
  beforeRouteLeave(to, from, next) {
    this.$store.commit('changeContestItemVisible', { menu: true });
    next();
  },
};
</script>
<style></style>
