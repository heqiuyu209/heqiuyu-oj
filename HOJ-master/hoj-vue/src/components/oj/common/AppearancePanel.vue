<template>
  <div class="appearance-panel">
    <div class="ap-header">
      <h3>主题与布局</h3>
      <span v-if="runtime.minimal" class="ap-badge">简洁</span>
    </div>

    <div class="ap-group">
      <div class="ap-label">外观主题</div>
      <div class="ap-segmented" role="radiogroup" aria-label="主题" @click.capture="rememberOrigin" @keydown.capture="rememberOrigin">
        <button
          v-for="opt in themeOptions"
          :key="opt.value"
          type="button"
          class="ap-seg-btn"
          :class="{ active: settings.theme === opt.value }"
          role="radio"
          :aria-checked="String(settings.theme === opt.value)"
          @click="set('theme', opt.value)"
        >
          <i :class="opt.icon" aria-hidden="true" />
          <span>{{ opt.label }}</span>
        </button>
      </div>
    </div>

    <template v-if="!themeOnly">
      <div class="ap-group">
        <div class="ap-label">显示模式</div>
        <div class="ap-segmented" role="radiogroup" aria-label="显示模式">
          <button
            v-for="opt in experienceOptions"
            :key="opt.value"
            type="button"
            class="ap-seg-btn"
            :class="{ active: settings.experience === opt.value }"
            role="radio"
            :aria-checked="String(settings.experience === opt.value)"
            @click="set('experience', opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
        <p v-if="runtime.contest && settings.autoContest" class="ap-hint is-accent">已为当前比赛自动简化，离赛后恢复原设置。</p>
      </div>

      <div class="ap-group" :class="{ 'is-disabled': runtime.minimal }">
        <div class="ap-label">导航栏样式</div>
        <div class="ap-segmented" role="radiogroup" aria-label="导航栏">
          <button
            v-for="opt in navOptions"
            :key="opt.value"
            type="button"
            class="ap-seg-btn"
            :class="{ active: settings.navigation === opt.value }"
            :disabled="runtime.minimal"
            role="radio"
            :aria-checked="String(settings.navigation === opt.value)"
            @click="set('navigation', opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div class="ap-card">
        <label class="ap-row">
          <span>比赛中自动简化</span>
          <button type="button" class="ap-switch" :class="{ checked: settings.autoContest }" role="switch"
            :aria-checked="String(settings.autoContest)" aria-label="比赛中自动简化" @click="set('autoContest', !settings.autoContest)">
            <span class="ap-switch-thumb" />
          </button>
        </label>
        <label class="ap-row" :class="{ 'is-disabled': runtime.minimal }">
          <span>卡片柔光</span>
          <button type="button" class="ap-switch" :class="{ checked: settings.spotlight }" :disabled="runtime.minimal" role="switch"
            :aria-checked="String(settings.spotlight)" aria-label="卡片柔光" @click="set('spotlight', !settings.spotlight)">
            <span class="ap-switch-thumb" />
          </button>
        </label>
        <label class="ap-row" :class="{ 'is-disabled': runtime.minimal }">
          <span>首页液态玻璃</span>
          <button type="button" class="ap-switch" :class="{ checked: settings.homeGlass }" :disabled="runtime.minimal" role="switch"
            :aria-checked="String(settings.homeGlass)" aria-label="首页液态玻璃" @click="set('homeGlass', !settings.homeGlass)">
            <span class="ap-switch-thumb" />
          </button>
        </label>
        <label class="ap-row" :class="{ 'is-disabled': runtime.minimal }">
          <span>菜单变形动画</span>
          <button type="button" class="ap-switch" :class="{ checked: settings.morph }" :disabled="runtime.minimal" role="switch"
            :aria-checked="String(settings.morph)" aria-label="头像菜单变形动画" @click="set('morph', !settings.morph)">
            <span class="ap-switch-thumb" />
          </button>
        </label>
        <label class="ap-row">
          <span>紧凑间距</span>
          <button type="button" class="ap-switch" :class="{ checked: settings.compact }" role="switch"
            :aria-checked="String(settings.compact)" aria-label="紧凑间距" @click="set('compact', !settings.compact)">
            <span class="ap-switch-thumb" />
          </button>
        </label>
      </div>
    </template>

    <div class="ap-group" :class="{ 'is-disabled': runtime.minimal }">
      <div class="ap-label">动画效果</div>
      <div class="ap-segmented" role="radiogroup" aria-label="动画效果">
        <button
          v-for="opt in motionOptions"
          :key="opt.value"
          type="button"
          class="ap-seg-btn"
          :class="{ active: settings.motion === opt.value }"
          :disabled="runtime.minimal"
          role="radio"
          :aria-checked="String(settings.motion === opt.value)"
          @click="set('motion', opt.value)"
        >
          {{ opt.label }}
        </button>
      </div>
    </div>
  </div>
</template>

<script>
import { appearance, appearanceRuntime, updateAppearance } from '@/common/appearance';

export default {
  name: 'AppearancePanel',
  props: { themeOnly: Boolean },
  data: () => ({
    settings: appearance,
    runtime: appearanceRuntime,
    themeOptions: [
      { value: 'light', label: '浅色', icon: 'el-icon-sunny' },
      { value: 'dark', label: '深色', icon: 'el-icon-moon' },
      { value: 'system', label: '系统', icon: 'el-icon-monitor' },
    ],
    experienceOptions: [
      { value: 'standard', label: '标准效果' },
      { value: 'minimal', label: '简洁模式' },
    ],
    navOptions: [
      { value: 'normal', label: '普通' },
      { value: 'glass', label: '静态玻璃' },
      { value: 'dynamic', label: '悬浮胶囊' },
    ],
    motionOptions: [
      { value: 'system', label: '跟随系统' },
      { value: 'full', label: '完整动画' },
      { value: 'reduced', label: '减少动画' },
    ],
  }),
  methods: {
    rememberOrigin(event) {
      const button = event.target.closest('.ap-seg-btn');
      if (!button) return;
      const rect = button.getBoundingClientRect();
      this.themeOrigin = { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 };
    },
    set(key, value) {
      const origin = this.themeOrigin;
      this.themeOrigin = null;
      return updateAppearance(key, value, origin);
    },
  },
};
</script>

<style scoped>
.appearance-panel { display: flex; flex-direction: column; gap: 12px; color: var(--text); }
.ap-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ap-header h3 { margin: 0; font-size: 14px; font-weight: 600; color: var(--text); letter-spacing: .2px; }
.ap-badge { padding: 2px 8px; border-radius: 999px; background: var(--primary-soft); color: var(--accent); font-size: 11px; font-weight: 600; }
.ap-group { display: flex; flex-direction: column; gap: 6px; }
.ap-group.is-disabled { opacity: .52; }
.ap-label { font-size: 12px; font-weight: 600; color: var(--muted); }
.ap-hint { margin: 2px 0 0; font-size: 11px; line-height: 1.5; color: var(--muted); }
.ap-hint.is-accent { color: var(--accent); }
.ap-segmented {
  display: flex;
  gap: 3px;
  padding: 3px;
  border-radius: 10px;
  background: var(--soft);
  border: 1px solid var(--line);
}
.ap-seg-btn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 30px;
  padding: 0 8px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--muted);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: background-color 200ms ease, color 200ms ease, box-shadow 200ms ease;
}
.ap-seg-btn:hover:not(:disabled):not(.active) { color: var(--text); background: var(--nav-hover); }
.ap-seg-btn.active {
  background: var(--primary);
  color: var(--on-primary);
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(15, 45, 62, .16);
}
.ap-seg-btn:disabled { cursor: not-allowed; }
.ap-card {
  display: flex;
  flex-direction: column;
  padding: 2px 12px;
  border-radius: 12px;
  background: var(--soft);
  border: 1px solid var(--line);
}
.ap-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  font-size: 12.5px;
  color: var(--text);
  border-bottom: 1px solid var(--line);
  cursor: pointer;
  user-select: none;
}
.ap-row:last-child { border-bottom: 0; }
.ap-row.is-disabled { opacity: .5; cursor: not-allowed; }
.ap-switch {
  position: relative;
  flex-shrink: 0;
  width: 34px;
  height: 19px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: var(--line);
  cursor: pointer;
  transition: background-color 220ms ease;
}
.ap-switch.checked { background: var(--primary); }
.ap-switch:disabled { cursor: not-allowed; }
.ap-switch-thumb {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 1px 3px rgba(0, 0, 0, .2);
  transition: transform 220ms cubic-bezier(.22, 1, .36, 1);
}
.ap-switch.checked .ap-switch-thumb { transform: translateX(15px); }
</style>
