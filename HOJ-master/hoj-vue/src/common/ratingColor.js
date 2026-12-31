export const RATING_TIERS = [
  { key: 'legend', name: '传奇', min: 2400, light: '#dc2626', dark: '#f87171' },
  { key: 'gm', name: '宗师', min: 2100, light: '#d97706', dark: '#fbbf24' },
  { key: 'master', name: '大师', min: 1900, light: '#7c3aed', dark: '#c084fc' },
  { key: 'expert', name: '专家', min: 1600, light: '#2563eb', dark: '#60a5fa' },
  { key: 'specialist', name: '进阶', min: 1400, light: '#0e7490', dark: '#38bdf8' },
  { key: 'pupil', name: '入门', min: 1200, light: '#0f8a5f', dark: '#4ade80' },
  { key: 'newbie', name: '新手', min: 0, light: '#64748b', dark: '#94a3b8' },
];

const UNRATED_TIER = { key: 'unrated', name: '未定级', min: -1, light: '#233e4c', dark: '#e2eef5' };

export function ratingTier(rating) {
  const num = Number(rating);
  if (rating == null || rating === '' || !Number.isFinite(num)) {
    return UNRATED_TIER;
  }
  for (const tier of RATING_TIERS) {
    if (num >= tier.min) return tier;
  }
  return RATING_TIERS[RATING_TIERS.length - 1];
}

export function ratingColor(rating, isDark = false) {
  const tier = ratingTier(rating);
  return isDark ? tier.dark : tier.light;
}
