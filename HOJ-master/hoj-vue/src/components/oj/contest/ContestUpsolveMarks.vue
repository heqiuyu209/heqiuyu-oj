<template>
  <span v-if="progress && (progress.accepted || progress.wrongAttempts)" class="upsolve-marks">
    <span v-if="progress.accepted" class="upsolve-mark upsolve-passed">{{ $t('m.Upsolve_Accepted') }}</span>
    <span v-if="progress.wrongAttempts" class="upsolve-mark upsolve-attempts">
      {{ $t('m.Upsolve_Wrong_Attempts', { count: progress.wrongAttempts }) }}
    </span>
  </span>
</template>

<script>
export default {
  props: {
    progress: { type: Object, default: null },
  },
};
</script>

<style scoped>
.upsolve-marks {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 3px;
}
.upsolve-mark {
  border: 1px solid transparent;
  border-radius: 5px;
  padding: 0 5px;
  font-size: 12px;
  font-weight: 600;
  line-height: 19px;
  white-space: nowrap;
}
.upsolve-passed {
  color: #5e3a84;
  border-color: #d8c9ec;
  background: #f0e9fa;
}
.upsolve-attempts {
  color: #79490c;
  border-color: #ecd5af;
  background: #fff1d9;
  font-variant-numeric: tabular-nums;
}
:root[data-theme='dark'] .upsolve-passed {
  color: #e2cffc;
  border-color: #5e477c;
  background: #302541;
}
:root[data-theme='dark'] .upsolve-attempts {
  color: #ffd88d;
  border-color: #685038;
  background: #3b2d1c;
}
</style>
