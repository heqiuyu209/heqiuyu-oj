<template>
  <div v-if="prediction || loading" class="contest-rating-banner" :aria-busy="loading">
    <div class="banner-left">
      <el-tag size="mini" :type="statusTagType" effect="plain">{{ statusLabel }}</el-tag>
      <span v-if="prediction && prediction.eligible" class="banner-meta">
        有效计分 {{ prediction.participantCount }} 人
        <template v-if="prediction.updatedAt"> · {{ formattedTime }}</template>
      </span>
      <span v-else-if="prediction && prediction.reason" class="banner-meta">{{ prediction.reason }}</span>
    </div>
    <div v-if="prediction && prediction.eligible" class="banner-right">
      <template v-if="prediction.self">
        <span class="self-label">{{ prediction.settled ? '我的最终结算：' : '我的预计变化：' }}</span>
        <span class="self-route">{{ prediction.self.oldRating }} → <strong>{{ prediction.self.newRating }}</strong></span>
        <span class="self-delta" :class="deltaClass(prediction.self.delta)">({{ signed(prediction.self.delta) }})</span>
      </template>
      <span v-else-if="prediction.status === 'INSUFFICIENT'" class="banner-meta">有效计分参赛者不足 2 人，暂不计算</span>
      <span v-else class="banner-meta">当前账号未进入有效计分名次</span>
    </div>
  </div>
</template>

<script>
export default {
  name: 'ContestRatingBanner',
  props: {
    prediction: { type: Object, default: null },
    loading: { type: Boolean, default: false },
  },
  computed: {
    statusLabel() {
      if (this.loading && !this.prediction) return '预测计算中';
      const status = this.prediction && this.prediction.status;
      if (status === 'FINAL') return '最终结算';
      if (status === 'SEALED') return '封榜前预测';
      if (status === 'LIVE') return '实时预测';
      if (status === 'INSUFFICIENT') return '人数不足';
      return '不计分';
    },
    statusTagType() {
      const status = this.prediction && this.prediction.status;
      if (status === 'FINAL') return 'success';
      if (status === 'SEALED') return 'warning';
      if (status === 'LIVE') return 'primary';
      return 'info';
    },
    formattedTime() {
      if (!this.prediction || !this.prediction.updatedAt) return '';
      return new Date(this.prediction.updatedAt).toLocaleTimeString();
    },
  },
  methods: {
    signed(val) {
      return val > 0 ? '+' + val : String(val);
    },
    deltaClass(val) {
      if (val > 0) return 'is-up';
      if (val < 0) return 'is-down';
      return 'is-flat';
    },
  },
};
</script>

<style scoped>
.contest-rating-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 8px 12px;
  margin-bottom: 10px;
  border-radius: 8px;
  border: 1px solid var(--line, #dce3ec);
  background: var(--soft, #f6f8fa);
  font-size: 13px;
  color: var(--text, #1f2937);
}
.banner-left,
.banner-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.banner-meta {
  color: var(--muted, #6b7280);
  font-size: 12px;
}
.self-route {
  font-variant-numeric: tabular-nums;
}
.self-delta {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.self-delta.is-up {
  color: #128354;
}
.self-delta.is-down {
  color: #c84b48;
}
.self-delta.is-flat {
  color: var(--muted, #6b7280);
}
</style>
