function errorResponse(error) {
  return error && (error.response || (error.data ? error : null));
}

export function aiErrorStatus(error) {
  const response = errorResponse(error);
  return Number(response && ((response.data && response.data.status) || response.status));
}

export function needsAiModelSettings(error) {
  const response = errorResponse(error);
  const message = response && response.data && response.data.msg;
  return typeof message === 'string' && /^(配置问题|请先配置|请先刷新并确认|模型配置已变化)/.test(message);
}

export function aiRequestError(error, operation) {
  const response = errorResponse(error);
  const body = response && response.data;
  const status = aiErrorStatus(error);
  let detail;
  if (status === 500) {
    detail = '本站服务处理请求时出错，请稍后重试或联系管理员。';
  } else if (body && typeof body.msg === 'string' && body.msg.trim()) {
    detail = body.msg.trim();
  } else if (error && ['ECONNABORTED', 'ETIMEDOUT'].includes(error.code)) {
    detail = '网页等待本站响应超时，请稍后重试。';
  } else if (status === 401) {
    detail = '登录已失效，请重新登录。';
  } else if (status === 403) {
    detail = '当前账号无法执行该操作，请检查账号权限或参赛状态。';
  } else if (status >= 500) {
    detail = '本站服务暂不可用（HTTP ' + status + '），请稍后重试或联系管理员。';
  } else {
    detail = '网页未收到本站的有效响应，请检查网络连接后重试。';
  }
  return operation + '失败。' + detail;
}
