// Video timestamps are in seconds. Keep caption text literal in the Markdown draft.
export function videoPageLink(value) {
  let link;
  try { link = new URL(value.trim()); } catch (_) { throw new Error('请填写完整的 B 站视频链接。'); }
  if (link.protocol !== 'https:' || link.username || link.password || link.port) throw new Error('请填写 HTTPS 的 B 站视频链接。');
  if (link.hostname === 'b23.tv' && /^\/[A-Za-z0-9]{1,24}\/?$/.test(link.pathname)) return link.origin + link.pathname;
  const match = /^\/video\/(BV[0-9A-Za-z]{10}|av[1-9]\d{0,15})\/?$/.exec(link.pathname);
  const parts = link.searchParams.getAll('p');
  if (!['www.bilibili.com', 'm.bilibili.com', 'bilibili.com'].includes(link.hostname) || !match ||
      parts.length > 1 || (parts.length && !/^[1-9]\d{0,3}$/.test(parts[0]))) throw new Error('请填写 B 站视频页或 b23.tv 分享链接。');
  return 'https://www.bilibili.com/video/' + match[1] + '/' + (Number(parts[0]) > 1 ? '?p=' + parts[0] : '');
}

export function readSubtitles(raw) {
  const cues = [];
  const stamp = '(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})';
  const timing = new RegExp('^' + stamp + '\\s+-->\\s+' + stamp + '(?:\\s+.*)?$');
  const seconds = (m, i) => Number(m[i] || 0) * 3600 + Number(m[i + 1]) * 60 + Number(m[i + 2]) + Number(m[i + 3]) / 1000;
  for (const block of raw.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').split(/\n[ \t]*\n/)) {
    const lines = block.trim().split('\n');
    if (!lines[0] || /^(WEBVTT|NOTE|STYLE|REGION)(?:\s|$)/.test(lines[0])) continue;
    const i = lines[0].includes('-->') ? 0 : 1;
    const match = timing.exec((lines[i] || '').trim());
    if (!match || Number(match[2]) >= 60 || Number(match[3]) >= 60 || Number(match[6]) >= 60 ||
        Number(match[7]) >= 60 || seconds(match, 5) < seconds(match, 1)) throw new Error('字幕时间轴无法识别，请使用 UTF-8 的 SRT 或 WebVTT 文件。');
    const text = lines.slice(i + 1).join(' ').replace(/<\/?(?:b|i|u|c(?:\.[\w-]+)*)>/gi, '').trim();
    if (text) cues.push({ start: seconds(match, 1), text });
  }
  if (!cues.length) throw new Error('字幕文件没有可读取的时间轴和正文。');
  return cues;
}

const literal = text => text.replace(/[\r\n\t]+/g, ' ').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/([\\!#*_~|[\]()])/g, '\\$1');
const clock = seconds => {
  const n = Math.floor(seconds);
  return [Math.floor(n / 3600), Math.floor(n / 60) % 60, n % 60].map(i => String(i).padStart(2, '0')).join(':');
};

export function lectureDraft(title, source, segments) {
  const url = videoPageLink(source);
  if (!Array.isArray(segments) || !segments.length || segments.length > 20000) throw new Error('没有可用于形成讲义的字幕。');
  const name = Array.from(title.trim() || '视频讲义').slice(0, 200).join('');
  const lines = ['# ' + literal(name), '', '[原视频](' + url + ')', ''];
  let chapter = -1, paragraph = [], start = 0, previous = -1, count = 0;
  const flush = () => { if (paragraph.length) { lines.push(paragraph.join(' '), ''); paragraph = []; } };
  for (const cue of segments) {
    if (!Number.isFinite(cue.start) || cue.start < 0 || cue.start > 86400 || typeof cue.text !== 'string' || cue.text.includes('\0')) throw new Error('字幕数据无效。');
    if (cue.start < previous) throw new Error('字幕时间轴顺序无效。');
    previous = cue.start;
    const words = cue.text.trim();
    if (!words) continue;
    count += words.length;
    if (count > 400000) throw new Error('讲义超过 20 万字，请按分 P 导入。');
    if (chapter !== Math.floor(cue.start / 300)) {
      flush();
      chapter = Math.floor(cue.start / 300);
      const target = new URL(url);
      target.searchParams.set('t', String(Math.floor(cue.start)));
      const topic = words.split(/[。！？!?]/)[0] || words;
      lines.push('## ' + clock(cue.start) + ' ' + literal(Array.from(topic).slice(0, 32).join('')), '',
        '[从这里播放](' + target.href + ')', '');
      start = cue.start;
    } else if (cue.start - start >= 35) { flush(); start = cue.start; }
    paragraph.push(literal(words));
  }
  flush();
  if (chapter < 0) throw new Error('字幕没有正文。');
  const content = lines.join('\n').trimEnd();
  if (Array.from(content).length > 200000) throw new Error('讲义超过 20 万字，请按分 P 导入。');
  return { title: name, content };
}
