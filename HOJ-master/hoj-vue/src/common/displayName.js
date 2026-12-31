export function isStudentId(value) {
  return /^\d{8,}$/.test(String(value || '').trim());
}

export function publicDisplayName(user, fallback = '未知选手') {
  if (!user) return fallback;
  if (typeof user === 'string') {
    const text = user.trim();
    if (!text) return fallback;
    return isStudentId(text) ? '选手_' + text.slice(-4) : text;
  }
  const nickname = String(user.nickname || '').trim();
  if (nickname) return nickname;
  const username = String(user.username || '').trim();
  if (!username) return fallback;
  return isStudentId(username) ? '选手_' + username.slice(-4) : username;
}

export function userHomeRoute(user) {
  if (!user) return { name: 'UserHome' };
  if (user.uid && !String(user.uid).startsWith('ghost:')) {
    return { name: 'UserHome', query: { uid: user.uid } };
  }
  if (user.username) {
    return { name: 'UserHome', query: { username: user.username } };
  }
  return { name: 'UserHome' };
}
