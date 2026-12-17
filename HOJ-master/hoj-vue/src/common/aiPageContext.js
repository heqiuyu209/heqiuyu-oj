let activePageContext = null;
const pageListeners = new Set();

export function publishAiPageContext(owner, context) {
  if (!context && (!activePageContext || activePageContext.owner !== owner)) return;
  const next = context ? { owner, ...context } : null;
  if (JSON.stringify(next) === JSON.stringify(activePageContext)) return;
  activePageContext = next;
  pageListeners.forEach(listener => listener(activePageContext));
}

export function currentAiPageContext() {
  return activePageContext;
}

export function subscribeAiPageContext(listener) {
  pageListeners.add(listener);
  listener(activePageContext);
  return () => pageListeners.delete(listener);
}
