<template>
  <router-link
    v-if="to"
    :to="to"
    class="rated-username is-link"
    :style="nameStyle"
    :title="tooltipText"
  >{{ displayText }}</router-link>
  <span
    v-else
    class="rated-username"
    :style="nameStyle"
    :title="tooltipText"
    @click="$emit('click', $event)"
  >{{ displayText }}</span>
</template>

<script>
import { appearanceRuntime } from '@/common/appearance';
import { publicDisplayName } from '@/common/displayName';
import { ratingColor, ratingTier } from '@/common/ratingColor';

export default {
  name: 'RatedUsername',
  props: {
    user: { type: [Object, String], default: null },
    rating: { type: [Number, String], default: null },
    to: { type: [Object, String], default: null },
    fallback: { type: String, default: '未知选手' },
    label: { type: String, default: '' },
    showTooltip: { type: Boolean, default: true },
  },
  computed: {
    displayText() {
      return this.label || publicDisplayName(this.user, this.fallback);
    },
    resolvedRating() {
      if (this.rating != null && this.rating !== '') return this.rating;
      if (this.user && typeof this.user === 'object') {
        if (this.user.contestRating != null) return this.user.contestRating;
        if (this.user.rating != null) return this.user.rating;
      }
      return null;
    },
    tier() {
      return ratingTier(this.resolvedRating);
    },
    nameStyle() {
      const color = ratingColor(this.resolvedRating, appearanceRuntime.dark);
      return {
        color,
        fontWeight: this.tier.key === 'unrated' ? 600 : 700,
      };
    },
    tooltipText() {
      if (!this.showTooltip) return this.displayText;
      if (this.tier.key === 'unrated') return this.displayText;
      return `${this.displayText} (${this.tier.name} · Rating ${this.resolvedRating})`;
    },
  },
};
</script>

<style scoped>
.rated-username {
  display: inline-block;
  vertical-align: middle;
  text-decoration: none;
  transition: opacity 160ms ease;
}
.rated-username.is-link:hover {
  text-decoration: underline;
  opacity: 0.88;
}
</style>
