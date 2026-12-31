import Vue from 'vue';

export function readPreference(key, fallback) {
  try {
    const value = JSON.parse(localStorage.getItem('cdutetc:' + key));
    return value == null ? fallback : value;
  } catch (_) { return fallback; }
}
export function savePreference(key, value) {
  try {
    localStorage.setItem('cdutetc:' + key, JSON.stringify(value));
    return true;
  } catch (_) { return false; }
}
const saved = readPreference('appearance', {});
export const appearance = Vue.observable({
  theme: ['light', 'dark', 'system'].includes(saved.theme) ? saved.theme : 'light',
  navigation: ['normal', 'glass', 'dynamic'].includes(saved.navigation) ? saved.navigation : 'dynamic',
  motion: ['system', 'full', 'reduced'].includes(saved.motion) ? saved.motion : 'system',
  experience: saved.experience === 'minimal' ? 'minimal' : 'standard',
  spotlight: saved.spotlight !== false,
  homeGlass: saved.homeGlass !== false,
  morph: saved.morph !== false,
  autoContest: saved.autoContest !== false,
  compact: saved.compact === true,
});
export const appearanceRuntime = Vue.observable({
  contest: false, minimal: false, reduced: false, dark: false,
  spotlight: false, homeGlass: false, morph: false, navigation: appearance.navigation,
});
function isDark(theme) {
  return theme === 'dark' || (theme === 'system' && window.matchMedia('(prefers-color-scheme: dark)').matches);
}
function isMotionReduced() {
  return appearanceRuntime.minimal || appearance.motion === 'reduced' || (appearance.motion === 'system' && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
}
export function syncAppearanceRoute(route) {
  appearanceRuntime.contest = !!(route.params && route.params.contestID) && !route.path.startsWith('/admin');
  applyAppearance();
}
export function applyAppearance() {
  const dark = isDark(appearance.theme);
  appearanceRuntime.dark = dark;
  appearanceRuntime.minimal = appearance.experience === 'minimal' || (appearance.autoContest && appearanceRuntime.contest);
  appearanceRuntime.navigation = appearanceRuntime.minimal ? 'normal' : appearance.navigation;
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  document.documentElement.dataset.density = appearance.compact ? 'compact' : 'comfortable';
  const reduced = isMotionReduced();
  appearanceRuntime.reduced = reduced;
  appearanceRuntime.spotlight = appearance.spotlight && !reduced;
  appearanceRuntime.homeGlass = appearance.homeGlass && !appearanceRuntime.minimal;
  appearanceRuntime.morph = appearance.morph && !reduced;
  document.documentElement.dataset.motion = reduced ? 'reduced' : 'full';
  document.documentElement.dataset.experience = appearanceRuntime.minimal ? 'minimal' : 'standard';
  document.documentElement.dataset.homeGlass = appearanceRuntime.homeGlass ? 'on' : 'off';
  if (reduced && themeTransition) themeTransition.skipTransition();
}
let themeTransition;
let themeRequest = 0;

function commitThemeInstantly(commit) {
  const root = document.documentElement;
  root.classList.add('theme-switching');
  commit();
  void root.offsetHeight;
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      root.classList.remove('theme-switching');
    });
  });
}

function clearThemeTransitionClasses(root) {
  root.classList.remove('theme-revealing', 'theme-revealing-soft', 'theme-revealing-fade', 'theme-switching');
  root.style.removeProperty('--vt-x');
  root.style.removeProperty('--vt-y');
  root.style.removeProperty('--vt-max-r');
}

export async function updateAppearance(key, value, origin) {
  const commit = () => {
    appearance[key] = value;
    savePreference('appearance', appearance);
    applyAppearance();
  };
  if (key !== 'theme') { commit(); return; }

  const request = ++themeRequest;
  if (themeTransition) themeTransition.skipTransition();
  themeTransition = null;
  const root = document.documentElement;
  clearThemeTransitionClasses(root);
  const reducedMotion = isMotionReduced();
  if (isDark(value) === (root.dataset.theme === 'dark')) {
    commit();
    return;
  }
  if (reducedMotion || !document.startViewTransition) {
    commitThemeInstantly(commit);
    return;
  }

  const width = window.innerWidth;
  const height = window.innerHeight;
  const x = Math.min(width, Math.max(0, origin ? origin.x : width / 2));
  const y = Math.min(height, Math.max(0, origin ? origin.y : 0));
  const supportsAtProperty = typeof CSS !== 'undefined' && typeof CSS.registerProperty === 'function';
  let transition;
  try {
    root.style.setProperty('--vt-x', `${x.toFixed(1)}px`);
    root.style.setProperty('--vt-y', `${y.toFixed(1)}px`);
    root.classList.add('theme-revealing', supportsAtProperty ? 'theme-revealing-soft' : 'theme-revealing-fade');
    transition = document.startViewTransition(async () => {
      if (request !== themeRequest) return;
      root.classList.add('theme-switching');
      commit();
      void root.offsetHeight;
      await Vue.nextTick();
    });
    themeTransition = transition;
    await transition.finished;
  } catch (_) {
    if (transition) transition.skipTransition();
    if (request === themeRequest) commitThemeInstantly(commit);
  } finally {
    if (request === themeRequest) {
      clearThemeTransitionClasses(root);
      themeTransition = null;
    }
  }
}
