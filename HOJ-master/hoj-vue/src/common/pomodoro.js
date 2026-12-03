import { readPreference, savePreference } from './appearance';
import { draftKey } from './learning';
import { requestId } from './objective';

export const MODES = { focus: '专注', rest: '休息' };
export const MINUTE = 60000;
export const MAX_MINUTES = 24 * 60;
export const DEFAULT_MINUTES = { focus: 25, rest: 5 };
export const POMODORO_CHANGE = 'hoj:pomodoro-changed';
const announced = new Map();

export function pomodoroKey(uid) { return 'pomodoro:' + draftKey(uid); }
export function validMinutes(value) { return Number.isInteger(value) && value >= 1 && value <= MAX_MINUTES; }
export function validDurations(value) { return value && validMinutes(value.focus) && validMinutes(value.rest); }
export function freshTimer(mode, minutes) {
  const duration = minutes[mode] * MINUTE;
  return { mode, duration, remaining: duration, deadline: null };
}

export function readPomodoro(key) {
  const stored = readPreference(key, null) || {};
  const minutes = validDurations(stored.minutes) ? { ...stored.minutes } : { ...DEFAULT_MINUTES };
  const valid = Object.prototype.hasOwnProperty.call(MODES, stored.mode) && Number.isFinite(stored.remaining) &&
    (stored.deadline === null || Number.isFinite(stored.deadline));
  const timer = valid ? {
    mode: stored.mode, remaining: stored.remaining, deadline: stored.deadline,
    duration: validMinutes(stored.duration / MINUTE) ? stored.duration : DEFAULT_MINUTES[stored.mode] * MINUTE,
  } : freshTimer('focus', minutes);
  return { timer, minutes, revision: stored.revision || (valid ? JSON.stringify([timer, minutes]) : null),
    lastRun: stored.lastRun, lastMessage: stored.lastMessage };
}

export function savePomodoro(key, timer, minutes, receipt = readPomodoro(key)) {
  const saved = savePreference(key, { ...timer, minutes, revision: requestId(), lastRun: receipt.lastRun, lastMessage: receipt.lastMessage });
  if (saved) window.dispatchEvent(new CustomEvent(POMODORO_CHANGE, { detail: key }));
  return saved;
}

export function announcePomodoro(key, deadline) {
  if (announced.get(key) === deadline) return false;
  announced.set(key, deadline);
  return true;
}

export function applyPomodoroAction(key, command, runId, expectedRevision, now = Date.now()) {
  const current = readPomodoro(key);
  if (current.lastRun === runId) return { message: current.lastMessage };
  if (current.revision !== expectedRevision) return { error: '番茄钟已调整，请查看当前计时后重发指令。' };
  let { timer } = current;
  const minutes = { focus: command.focusMinutes ?? current.minutes.focus, rest: command.restMinutes ?? current.minutes.rest };
  if (!validDurations(minutes)) return { error: '番茄钟时长须为 1–1440 分钟的整数。' };
  const remaining = Math.max(0, Math.min(timer.duration, timer.deadline === null ? timer.remaining : timer.deadline - now));
  const running = timer.deadline !== null && remaining > 0;
  let message;
  switch (command.action) {
    case 'SET':
      if (timer.deadline === null && remaining === timer.duration) timer = freshTimer(timer.mode, minutes);
      message = `已设置专注 ${minutes.focus} 分钟、休息 ${minutes.rest} 分钟。`;
      if (running || remaining > 0 && remaining < timer.duration) message += '新时长将在下一轮使用。';
      break;
    case 'START':
      if (!command.mode && command.focusMinutes == null && command.restMinutes == null && (running || remaining > 0 && remaining < timer.duration)) {
        return { error: '当前还有一轮计时，可先暂停、继续或重置。' };
      }
      timer = freshTimer(command.mode === 'rest' ? 'rest' : 'focus', minutes);
      timer.deadline = now + timer.duration;
      message = `已开始${MODES[timer.mode]} ${minutes[timer.mode]} 分钟。`;
      break;
    case 'PAUSE':
      if (!running) return { error: '当前没有正在计时的番茄钟。' };
      timer = { ...timer, remaining, deadline: null };
      message = '番茄钟已暂停。';
      break;
    case 'RESUME':
      if (timer.deadline !== null || remaining <= 0 || remaining >= timer.duration) return { error: '当前没有暂停中的番茄钟。' };
      timer = { ...timer, remaining, deadline: now + remaining };
      message = '已继续计时。';
      break;
    case 'RESET':
      timer = freshTimer(timer.mode, minutes);
      message = '番茄钟已重置。';
      break;
    default:
      return { error: '番茄钟操作无效。' };
  }
  return savePomodoro(key, timer, minutes, { lastRun: runId, lastMessage: message })
    ? { message } : { error: '当前浏览器无法保存番茄钟状态。' };
}
