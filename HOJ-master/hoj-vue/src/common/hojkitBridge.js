import { requestId } from '@/common/objective';

const STATUS_CHANNEL = 'hoj-extension-status-v1';

export function isSupportedCfBrowserLanguage(label) {
  const trimmed = String(label || '').trim();
  if (!trimmed || trimmed.length > 128) return false;
  return /^(?:GNU\s+)?(?:C|G)\+\+(?:\s*(17|20|23)(?:\b|$)|\s+With\s+O2$|$)/i.test(trimmed)
    || /^Python\s*3(?:\b|[._ -]|$)/i.test(trimmed)
    || /^PyPy\s*3(?:\b|[._ (-]|$)/i.test(trimmed)
    || /^Java(?:\b|$)/i.test(trimmed);
}

export function probeHojkitStatus(timeoutMs = 1200) {
  const { protocol, hostname, origin } = window.location;
  const isLocalHttp = protocol === 'http:' && (hostname === 'localhost' || hostname === '127.0.0.1');
  const isHttps = protocol === 'https:';
  const isBlockedRemoteHttp = protocol === 'http:' && !isLocalHttp;
  const env = { isHttps, isLocalHttp, isBlockedRemoteHttp, origin };

  return new Promise(resolve => {
    const nonce = requestId();
    const finish = result => {
      clearTimeout(timer);
      window.removeEventListener('message', receive);
      if (!result || !result.ok) {
        resolve({
          state: isBlockedRemoteHttp ? 'HTTP_ORIGIN_UNSUPPORTED' : 'UNREACHABLE',
          ...env,
        });
        return;
      }
      resolve({
        state: result.connectedOriginMatches ? 'READY' : 'ORIGIN_NOT_CONNECTED',
        ...result,
        ...env,
      });
    };
    const receive = event => {
      const payload = event.data;
      if (event.source === window && event.origin === origin && payload
          && payload.channel === STATUS_CHANNEL && payload.direction === 'extension'
          && payload.nonce === nonce) {
        finish(payload.result);
      }
    };
    const timer = setTimeout(() => finish(null), timeoutMs);
    window.addEventListener('message', receive);
    window.postMessage({ channel: STATUS_CHANNEL, direction: 'page', action: 'status', nonce }, origin);
  });
}
