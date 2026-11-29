<template>
  <section class="learning-pomodoro" aria-label="番茄钟">
    <div class="pomodoro-modes" role="group" aria-label="计时模式">
      <el-button v-for="(mode, id) in modes" :key="id" size="mini" plain
        :type="id === timer.mode ? 'primary' : 'default'" :aria-pressed="String(id === timer.mode)"
        @click="selectMode(id)">{{ mode }} {{ modeMinutes(id) }} 分钟</el-button>
    </div>

    <div class="pomodoro-dial" :style="{ '--progress': progress + '%' }">
      <output class="pomodoro-time" :class="{ 'has-hours': showHours }" role="timer" aria-label="剩余时间" aria-live="off">{{ displayTime }}</output>
    </div>

    <div class="pomodoro-actions">
      <el-button type="primary" size="small" class="pomodoro-primary" @click="toggle">{{ actionLabel }}</el-button>
      <el-button size="small" icon="el-icon-refresh-left" class="pomodoro-reset" :disabled="!started" @click="reset">重置</el-button>
      <el-popover v-model="durationOpen" placement="bottom-end" trigger="click" :width="222" @show="openDurationSettings">
        <form class="pomodoro-duration" aria-label="番茄钟时长设置" @submit.prevent="applyDraft">
          <div class="pomodoro-presets" role="group" aria-label="专注与休息时长预设">
            <el-button v-for="preset in presets" :key="preset.focus" size="mini"
              :type="minutes.focus === preset.focus && minutes.rest === preset.rest ? 'primary' : 'default'" plain
              @click="applyDurations(preset)">{{ preset.focus }} / {{ preset.rest }} 分钟</el-button>
          </div>
          <label v-for="(label, mode) in modes" :key="mode">
            {{ label }} <input v-model.trim="draft[mode]" type="text" inputmode="numeric"
              :aria-label="label + '分钟数'" :aria-invalid="invalidDraft[mode] ? 'true' : null" /> 分钟
          </label>
          <small v-if="invalidDraft.focus || invalidDraft.rest" class="pomodoro-duration-error" role="alert">
            请输入 1–{{ maxMinutes }} 的整数分钟。
          </small>
          <small v-else class="pomodoro-duration-hint">每项 {{ maxMinutes }} 分钟以内</small>
          <el-button type="primary" size="mini" native-type="submit">应用时长</el-button>
        </form>
        <el-button slot="reference" size="small" icon="el-icon-setting" class="pomodoro-duration-trigger"
          title="时长设置" aria-label="番茄钟时长设置" />
      </el-popover>
    </div>
    <p v-if="finished" class="pomodoro-status" role="status">{{ completedLabel }}</p>
    <p v-if="!saved" class="pomodoro-status" role="status">当前浏览器无法保存计时，刷新后会重置。</p>
  </section>
</template>

<script>
import { readPreference, savePreference } from '@/common/appearance';

const MODES = { focus: '专注', rest: '休息' };
const MINUTE = 60000;
const MAX_MINUTES = 24 * 60;
const DEFAULT_MINUTES = { focus: 25, rest: 5 };
const PRESETS = [DEFAULT_MINUTES, { focus: 50, rest: 10 }];

function validMinutes(value) {
  return Number.isInteger(value) && value >= 1 && value <= MAX_MINUTES;
}

function parseMinutes(value) {
  return /^\d+$/.test(value) ? Number(value) : NaN;
}

function validDurations(value) {
  return value && validMinutes(value.focus) && validMinutes(value.rest);
}

function freshTimer(mode, minutes) {
  const duration = minutes[mode] * MINUTE;
  return { mode, duration, remaining: duration, deadline: null };
}

export default {
  name: 'LearningPomodoro',
  props: { storageKey: { type: String, required: true } },
  data: () => ({
    modes: MODES, presets: PRESETS, maxMinutes: MAX_MINUTES,
    minutes: { ...DEFAULT_MINUTES }, draft: {}, durationOpen: false, draftChecked: false,
    timer: freshTimer('focus', DEFAULT_MINUTES), now: Date.now(), saved: true,
  }),
  computed: {
    duration() { return this.timer.duration; },
    draftMinutes() {
      return { focus: parseMinutes(this.draft.focus), rest: parseMinutes(this.draft.rest) };
    },
    invalidDraft() {
      if (!this.draftChecked) return {};
      return { focus: !validMinutes(this.draftMinutes.focus), rest: !validMinutes(this.draftMinutes.rest) };
    },
    remaining() {
      const remaining = this.timer.deadline === null ? this.timer.remaining : this.timer.deadline - this.now;
      return Math.max(0, Math.min(this.duration, remaining));
    },
    showHours() { return this.duration >= 60 * MINUTE; },
    displayTime() {
      const seconds = Math.ceil(this.remaining / 1000);
      const minutes = Math.floor(seconds / 60);
      const pad = value => String(value).padStart(2, '0');
      const clock = pad(minutes % 60) + ':' + pad(seconds % 60);
      return this.showHours ? pad(Math.floor(minutes / 60)) + ':' + clock : clock;
    },
    progress() { return (1 - this.remaining / this.duration) * 100; },
    started() { return this.timer.deadline !== null || this.remaining < this.duration; },
    finished() { return this.remaining === 0; },
    running() { return this.timer.deadline !== null && !this.finished; },
    nextMode() { return this.timer.mode === 'focus' ? 'rest' : 'focus'; },
    actionLabel() {
      if (this.running) return '暂停';
      if (this.finished) return '开始' + MODES[this.nextMode];
      return (this.started ? '继续' : '开始') + MODES[this.timer.mode];
    },
    completedLabel() { return MODES[this.timer.mode] + '时间到了'; },
  },
  watch: { storageKey: { immediate: true, handler: 'load' } },
  mounted() {
    this.clock = window.setInterval(this.tick, 250);
    window.addEventListener('storage', this.syncStorage);
  },
  beforeDestroy() {
    window.clearInterval(this.clock);
    window.removeEventListener('storage', this.syncStorage);
  },
  methods: {
    load() {
      const saved = readPreference(this.storageKey, null);
      const valid = saved && Object.prototype.hasOwnProperty.call(MODES, saved.mode) &&
        Number.isFinite(saved.remaining) && (saved.deadline === null || Number.isFinite(saved.deadline));
      this.minutes = validDurations(saved && saved.minutes) ? { ...saved.minutes } : { ...DEFAULT_MINUTES };
      this.timer = valid ? {
        mode: saved.mode, remaining: saved.remaining, deadline: saved.deadline,
        duration: validMinutes(saved.duration / MINUTE) ? saved.duration : DEFAULT_MINUTES[saved.mode] * MINUTE,
      } : freshTimer('focus', this.minutes);
      this.durationOpen = false;
      this.now = Date.now();
      this.saved = true;
    },
    syncStorage(event) {
      if (event.key === 'cdutetc:' + this.storageKey || event.key === null) this.load();
    },
    persist(timer, now = Date.now()) {
      this.timer = timer;
      this.now = now;
      this.saved = savePreference(this.storageKey, { ...timer, minutes: this.minutes });
    },
    modeMinutes(mode) {
      return mode === this.timer.mode ? this.duration / MINUTE : this.minutes[mode];
    },
    openDurationSettings() {
      this.draft = { focus: String(this.minutes.focus), rest: String(this.minutes.rest) };
      this.draftChecked = false;
    },
    applyDraft() {
      this.draftChecked = true;
      this.applyDurations(this.draftMinutes);
    },
    applyDurations(minutes) {
      if (!validDurations(minutes)) return;
      this.now = Date.now();
      const inProgress = this.started && !this.finished;
      this.minutes = { focus: minutes.focus, rest: minutes.rest };
      this.persist(this.started ? this.timer : freshTimer(this.timer.mode, this.minutes), this.now);
      this.durationOpen = false;
      if (inProgress) this.$message.info('新时长将在下一轮使用');
    },
    selectMode(mode) {
      if (mode !== this.timer.mode) this.persist(freshTimer(mode, this.minutes));
    },
    toggle() {
      const now = Date.now();
      if (this.running) {
        const remaining = Math.max(0, Math.min(this.duration, this.timer.deadline - now));
        this.persist({ ...this.timer, remaining, deadline: null }, now);
        return;
      }
      const timer = this.finished ? freshTimer(this.nextMode, this.minutes) : this.timer;
      const remaining = this.finished ? timer.remaining : this.remaining;
      this.persist({ ...timer, remaining, deadline: now + remaining }, now);
    },
    reset() { this.persist(freshTimer(this.timer.mode, this.minutes)); },
    tick() {
      if (!this.running) return;
      this.now = Date.now();
      if (this.finished) this.$message.success(this.completedLabel);
    },
  },
};
</script>

<style scoped>
.learning-pomodoro { display: grid; justify-items: center; gap: 16px; padding-block: 4px; }
.pomodoro-modes, .pomodoro-actions { display: flex; flex-wrap: wrap; justify-content: center; gap: 8px; }
.pomodoro-modes .el-button, .pomodoro-actions .el-button { margin: 0; }
.pomodoro-duration-trigger.el-button { padding-inline: 9px; }
.pomodoro-duration { display: grid; gap: 9px; color: var(--text); }
.pomodoro-presets { display: flex; flex-wrap: wrap; gap: 6px; }
.pomodoro-presets .el-button { margin: 0; }
.pomodoro-duration label { display: flex; align-items: center; gap: 8px; }
.pomodoro-duration input {
  width: 74px;
  padding: 5px 7px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--surface);
  color: var(--text);
  font: inherit;
}
.pomodoro-duration button[type=submit] { justify-self: end; }
.pomodoro-duration-hint { color: var(--muted); }
.pomodoro-duration-error { color: var(--danger, #c63737); }
.pomodoro-duration input[aria-invalid=true] { border-color: var(--danger, #c63737); }
.pomodoro-dial {
  display: grid;
  width: min(100%, 148px);
  aspect-ratio: 1;
  box-sizing: border-box;
  padding: 5px;
  border-radius: 50%;
  background: conic-gradient(var(--accent) var(--progress), var(--line) 0);
}
.pomodoro-time {
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--surface);
  color: var(--text);
  font-size: 32px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.pomodoro-time.has-hours { font-size: 27px; }
.pomodoro-status { margin: 0; color: var(--muted); font-size: 13px; text-align: center; }
</style>
