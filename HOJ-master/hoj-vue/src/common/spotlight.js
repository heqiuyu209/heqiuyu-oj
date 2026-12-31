import { appearanceRuntime } from './appearance';

export default {
  bind(el, binding, vnode) {
    let frame = 0, point, listening = false;
    const leave = () => {
      cancelAnimationFrame(frame); frame = 0;
      el.classList.remove('spotlight-active');
    };
    const move = event => {
      if (!window.matchMedia('(hover: hover) and (pointer: fine)').matches) return;
      point = { x: event.clientX, y: event.clientY };
      if (frame) return;
      frame = requestAnimationFrame(() => {
        frame = 0;
        const rect = el.getBoundingClientRect();
        const mx = point.x - rect.left + 'px';
        const my = point.y - rect.top + 'px';
        el.style.setProperty('--spot-x', mx);
        el.style.setProperty('--spot-y', my);
        el.style.setProperty('--mx', mx);
        el.style.setProperty('--my', my);
        el.classList.add('spotlight-active');
      });
    };
    const enable = enabled => {
      if (enabled === listening) return;
      listening = enabled;
      if (enabled) {
        el.addEventListener('pointermove', move, { passive: true });
        el.addEventListener('pointerleave', leave);
      } else {
        el.removeEventListener('pointermove', move);
        el.removeEventListener('pointerleave', leave);
        leave();
      }
    };
    el.classList.add('spotlight-surface');
    const stop = vnode.context.$watch(() => appearanceRuntime.spotlight, enable, { immediate: true });
    el._disposeSpotlight = () => { stop(); enable(false); leave(); };
  },
  unbind(el) { if (el._disposeSpotlight) el._disposeSpotlight(); delete el._disposeSpotlight; },
};
