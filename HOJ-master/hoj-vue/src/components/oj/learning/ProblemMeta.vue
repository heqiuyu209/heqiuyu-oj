<template>
  <div class="problem-origin" aria-label="题目来源与分数">
    <a v-if="url" :href="url" target="_blank" rel="noopener noreferrer" @click.stop>{{ source }} <i class="el-icon-top-right" /></a>
    <span v-else>{{ source }}</span>
    <span v-if="detail && !hideSpoilers" class="problem-meta-chip meta-trigger rating-trigger" tabindex="0">
      <span class="rating-name">Rating</span>
      <span class="rating-value">{{ ratingValue }}</span>
    </span>
    <span v-else-if="!hideSpoilers" :title="ratingTitle" class="rating-chip problem-meta-chip">{{ ratingLabel }}</span>
    <el-popover
      v-if="detail && !hideSpoilers && tags.length"
      v-model="tagsOpen"
      placement="bottom-start"
      trigger="hover"
      :visible-arrow="false"
      popper-class="problem-tags-popover"
    >
      <ul class="problem-tags-list">
        <li v-for="tag in tags" :key="tag.id || tag.name" class="problem-meta-chip">{{ algorithmTagLabel(tag.name, $i18n.locale) }}</li>
      </ul>
      <button slot="reference" type="button" class="problem-meta-chip meta-trigger problem-tags-trigger"
        :aria-expanded="String(tagsOpen)" @focus="tagsOpen = true" @blur="tagsOpen = false"
        @click="tagsOpen = true">{{ $t('m.Tags') }}</button>
    </el-popover>
    <slot />
  </div>
</template>
<script>
import { problemSource, taskRating, safeSourceUrl } from '@/common/learning';
import { algorithmTagLabel } from '@/i18n/algorithmTags';
export default {
  props: {
    problem: { type: Object, default: () => ({}) },
    detail: Boolean,
    sourceUrl: String,
    hideSpoilers: Boolean,
    tags: { type: Array, default: () => [] },
  },
  data: () => ({ tagsOpen: false }),
  methods: { algorithmTagLabel },
  computed: {
    source() { return problemSource(this.problem); },
    score() { return taskRating(this.problem); },
    url() {
      return this.hideSpoilers ? '' : safeSourceUrl(this.sourceUrl || this.problem.sourceUrl || this.problem.link);
    },
    ratingValue() { return this.score === null ? '未评级' : this.score; },
    ratingLabel() { return `Rating ${this.ratingValue}`; },
    ratingTitle() { return this.problem.rating != null ? '站内题目评级' : '保留来源评级；未评级题目不按原有难度换算'; },
  },
};
</script>
<style scoped>
.problem-origin { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 12px; color: var(--muted); margin: 7px 0; line-height: 1.6; }
.problem-meta-chip { background: var(--soft); color: var(--accent); border: 1px solid var(--line); border-radius: 5px; padding: 2px 7px; white-space: nowrap; }
.meta-trigger { font: inherit; }
.meta-trigger:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.rating-trigger { display: inline-grid; text-align: center; cursor: default; }
.rating-trigger > span { grid-area: 1 / 1; }
.rating-value { visibility: hidden; font-variant-numeric: tabular-nums; }
.rating-trigger:hover .rating-name, .rating-trigger:focus-visible .rating-name { visibility: hidden; }
.rating-trigger:hover .rating-value, .rating-trigger:focus-visible .rating-value { visibility: visible; }
.problem-tags-trigger { cursor: pointer; }
.problem-tags-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.problem-tags-list li { white-space: normal; overflow-wrap: anywhere; }
</style>
<style>
.el-popover.problem-tags-popover {
  min-width: 0;
  max-width: min(320px, calc(100vw - 24px));
  padding: 8px;
  border-radius: 8px;
}
</style>
