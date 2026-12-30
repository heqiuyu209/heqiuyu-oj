<template>
  <span
    v-if="title"
    class="honor-badge"
    :class="[sizeClass, typeClass, { clickable }]"
    :style="badgeStyle"
    :title="tooltipText"
    @click="onClick"
  >
    <i v-if="iconClass" :class="iconClass" class="honor-badge-icon" aria-hidden="true" />
    <span>{{ title }}</span>
  </span>
</template>

<script>
export default {
  name: 'UserTitleBadge',
  props: {
    badge: { type: Object, default: null },
    titleText: { type: String, default: '' },
    badgeType: { type: String, default: '' },
    badgeColor: { type: String, default: '' },
    size: { type: String, default: 'sm' },
    clickable: { type: Boolean, default: false },
  },
  computed: {
    title() {
      return (this.badge && this.badge.title) || this.titleText || '';
    },
    resolvedType() {
      return (this.badge && this.badge.badgeType) || this.badgeType || 'TIER';
    },
    resolvedColor() {
      const c = (this.badge && this.badge.badgeColor) || this.badgeColor || '#64748b';
      return /^#[0-9a-fA-F]{6}$/.test(c) ? c : '#64748b';
    },
    sizeClass() {
      return 'honor-badge--' + (this.size === 'xs' ? 'xs' : this.size === 'md' ? 'md' : 'sm');
    },
    typeClass() {
      return 'honor-badge--' + this.resolvedType.toLowerCase();
    },
    iconClass() {
      if (this.resolvedType === 'CHAMPION') return 'el-icon-trophy';
      if (this.resolvedType === 'WEEKLY') return 'el-icon-medal';
      return '';
    },
    tooltipText() {
      if (this.resolvedType === 'CHAMPION') return '方向榜首荣誉：' + this.title;
      if (this.resolvedType === 'WEEKLY') return '本周动态勋章：' + this.title;
      return '综合段位：' + this.title;
    },
    badgeStyle() {
      const hex = this.resolvedColor;
      const r = parseInt(hex.slice(1, 3), 16);
      const g = parseInt(hex.slice(3, 5), 16);
      const b = parseInt(hex.slice(5, 7), 16);
      if (this.resolvedType === 'CHAMPION') {
        return {
          color: hex,
          borderColor: `rgba(${r}, ${g}, ${b}, 0.45)`,
          backgroundColor: `rgba(${r}, ${g}, ${b}, 0.12)`,
        };
      }
      if (this.resolvedType === 'WEEKLY') {
        return {
          color: hex,
          borderColor: `rgba(${r}, ${g}, ${b}, 0.4)`,
          backgroundColor: `rgba(${r}, ${g}, ${b}, 0.1)`,
        };
      }
      return {
        color: hex,
        borderColor: `rgba(${r}, ${g}, ${b}, 0.35)`,
        backgroundColor: `rgba(${r}, ${g}, ${b}, 0.09)`,
      };
    },
  },
  methods: {
    onClick(event) {
      if (this.clickable) {
        event.stopPropagation();
        this.$emit('click', this.badge || {
          title: this.title,
          badgeType: this.resolvedType,
          badgeColor: this.resolvedColor,
        });
      }
    },
  },
};
</script>

<style scoped>
.honor-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: 1px solid transparent;
  border-radius: 999px;
  font-weight: 600;
  line-height: 1.25;
  white-space: nowrap;
  vertical-align: middle;
  margin-left: 5px;
  letter-spacing: 0.01em;
}
.honor-badge--xs {
  font-size: 11px;
  padding: 1px 6px;
}
.honor-badge--sm {
  font-size: 11.5px;
  padding: 2px 8px;
}
.honor-badge--md {
  font-size: 12.5px;
  padding: 3px 10px;
}
.honor-badge-icon {
  font-size: 11px;
}
.honor-badge.clickable {
  cursor: pointer;
}
.honor-badge.clickable:hover {
  filter: brightness(0.95);
}
</style>
