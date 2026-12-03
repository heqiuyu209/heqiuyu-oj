import Vue from 'vue';
import { readPreference, savePreference } from './appearance';

const key = 'learning-shortcuts';
export const canvasZoomOptions = [
  { value: 'ctrl', label: 'Ctrl + 滚轮' },
  { value: 'alt', label: 'Alt + 滚轮' },
  { value: 'shift', label: 'Shift + 滚轮' },
  { value: 'off', label: '关闭' },
];

const isOption = value => canvasZoomOptions.some(option => option.value === value);
const saved = readPreference(key, {});
export const learningShortcuts = Vue.observable({ canvasZoom: isOption(saved.canvasZoom) ? saved.canvasZoom : 'ctrl' });

export function setCanvasZoomShortcut(value) {
  if (!isOption(value)) return false;
  learningShortcuts.canvasZoom = value;
  return savePreference(key, learningShortcuts);
}

export function matchesCanvasZoom(event) {
  const keys = { ctrl: event.ctrlKey, alt: event.altKey, shift: event.shiftKey, meta: event.metaKey };
  return Boolean(keys[learningShortcuts.canvasZoom]) && Object.values(keys).filter(Boolean).length === 1;
}
