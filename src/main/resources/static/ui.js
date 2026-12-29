// 仅 html 标记的本地模板可作为 HTML 片段嵌入。业务字段一律按文本处理。
class Fragment extends String {}
const escape = value => {
  if (value == null || value === false) return '';
  if (value instanceof Fragment) return value;
  if (Array.isArray(value)) return value.map(escape).join('');
  return String(value).replace(/[&<>"']/g, c => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[c]));
};
export const h = (parts, ...args) => new Fragment(
  parts.reduce((value, part, i) => value + escape(args[i - 1]) + part, '')
);
export const $ = (query, parent = document) => parent.querySelector(query);
export const $$ = (query, parent = document) => [...parent.querySelectorAll(query)];
export const path = value => encodeURIComponent(value);
export const money = fen => fen == null ? '—' : '¥' + (fen / 100).toFixed(2);
export const price = fen => h`<b class="price">${money(fen)}</b>`;
export const mock = h`<span class="mock">模拟支付</span>`;
export const campuses = ['东区', '西区', '南区', '北区'];
export const state = {user: null, route: '', params: {}, seq: 0};
export const admin = () => state.user?.role === 'ADMIN';
export const id = () => crypto.randomUUID().replaceAll('-', '');
export const text = name => String(name || '').trim();
export const values = form => Object.fromEntries(new FormData(form));
export function stamp(date, full = false) {
  if (!date) return '—';
  const d = new Date(date);
  if (isNaN(d)) return '—';
  return new Date(+d + 8 * 3600000).toISOString().replace('T', ' ').slice(full ? 0 : 5, full ? 19 : 16);
}
export const today = () => stamp(Date.now(), true).slice(0, 10);
export function amount(raw, field = 'priceFen', allowZero = false) {
  const val = text(raw);
  if (!/^\d+(\.\d{1,2})?$/.test(val)) throw invalid(field, '请填写金额，最多保留两位小数');
  const [whole, fraction = ''] = val.split('.');
  const result = Number(whole) * 100 + Number(fraction.padEnd(2, '0'));
  if (result < (allowZero ? 0 : 1) || result > 9999999)
    throw invalid(field, '金额范围为 ' + (allowZero ? '0' : '0.01') + '～99999.99 元');
  return result;
}
export const invalid = (field, message) => Object.assign(new Error(message), {field});
export function asQuery(data) {
  const params = new URLSearchParams();
  for (const [name, value] of Object.entries(data)) {
    if (value !== undefined && value !== null && value !== '') params.set(name, value);
  }
  return params.size ? '?' + params : '';
}
export const route = (name, params = {}) => '#' + name + asQuery(params);
export function go(name, params, replace = false) {
  const url = route(name, params);
  if (location.hash === url) refresh();
  else if (replace) location.replace(url);
  else location.hash = url;
}
export const refresh = () => window.dispatchEvent(new Event('hashchange'));
export function back(name = 'market') {
  if (history.state?.local) history.back();
  else go(name);
}

// 请求号只关联同一用户、同一项业务；网络异常后以相同内容继续，明确结果后释放。
const outstanding = new Map();
export async function keyed(url, data = {}) {
  const key = JSON.stringify([state.user?.userId, url, data]);
  if (!outstanding.has(key)) outstanding.set(key, id());
  try {
    const result = await api(url, 'POST', {...data, requestKey: outstanding.get(key)});
    outstanding.delete(key);
    return result;
  } catch (e) {
    if (e.status && e.status < 500) outstanding.delete(key);
    throw e;
  }
}
export async function api(resource, method = 'GET', data) {
  const headers = {Accept: 'application/json'};
  let body;
  if (method !== 'GET') {
    const csrf = document.cookie.split(/;\s*/).find(v => v.startsWith('XSRF-TOKEN='));
    headers['X-CSRF-Token'] = csrf ? decodeURIComponent(csrf.slice(11)) : '';
    headers['X-Request-Id'] = data?.requestKey || id();
    if (data instanceof FormData) body = data;
    else if (data !== undefined) {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(data);
    }
  } else if (data) resource += asQuery(data);
  let response, payload;
  try {
    response = await fetch('/api/v1' + resource, {method, headers, body, cache:'no-store',
      signal: AbortSignal.timeout(30000), credentials: 'same-origin'});
    payload = response.status === 204 ? {} : await response.json();
  } catch {
    throw new Error('网络连接中断或服务暂不可用，请检查网络后重试。');
  }
  if (!response.ok || (payload.code && !['OK', 'PENDING'].includes(payload.code))) {
    if (response.status === 401 && payload.code !== 'AUTH_FAILED') state.user = null;
    throw Object.assign(new Error(payload.message || '操作未完成，请重试'), payload, {status:response.status});
  }
  return payload.data ?? {};
}
export async function upload(file, purpose) {
  if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 5 * 1024 * 1024 || !file.size)
    throw invalid('imageIds', '仅支持有内容的 JPG、PNG 图片，单张不超过 5 MB。');
  const data = new FormData();
  data.set('file', file); data.set('purpose', purpose);
  return (await api('/images', 'POST', data)).imageId;
}
export function loadPage(url, filters = {}) {
  let next, queryId, page = 0;
  return async () => {
    const result = await api(url, 'GET', {...filters, queryId, cursor:next, page:page + 1});
    page++;
    queryId = result.queryId;
    next = result.nextCursor;
    return {...result, page, more:!!next};
  };
}

const glyphs = {
  market:'M3 10 12 2l9 8v11h-6v-7H9v7H3z',
  inbox:'M3 4h18v13h-9l-5 4v-4H3zM7 10h.2m4.7 0h.2m4.7 0h.2',
  listing:'M5 12h14M12 5v14',
  orders:'M5 2h14v20H5zM9 8h6M9 13h4',
  me:'M16.5 7a4.5 4.5 0 1 1-9 0 4.5 4.5 0 1 1 9 0ZM3 22a9 9 0 0 1 18 0',
  search:'M16 10a6 6 0 1 1-12 0 6 6 0 1 1 12 0Zm-2 5 7 6',
  next:'m9 5 7 7-7 7', back:'m15 5-7 7 7 7', down:'m6 9 6 6 6-6', close:'m6 6 12 12M18 6 6 18',
  heart:'M12 21 3.5 12.5A5.6 5.6 0 1 1 12 5.5a5.6 5.6 0 1 1 8.5 7z',
  pin:'M19 10c0 5-7 12-7 12S5 15 5 10a7 7 0 0 1 14 0Zm-5 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0Z',
  check:'m4 12 5 5L20 6', stats:'M5 20v-7m7 7V4m7 16V9',
  bag:'M3 7h18l-1 14H4L3 7zm5 0a4 4 0 0 1 8 0',
  shield:'M12 2 3 6v5q0 7 9 11 9-4 9-11V6zM12 8v4m0 4v.2',
  time:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0zM12 6v6l4 2',
  bell:'M5 11a7 7 0 0 1 14 0l2 6H3zM10 20q2 2 4 0',
  camera:'M2 6h5l2-3h6l2 3h5v14H2zM16 13a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z'
};
export const icon = (name, size = 20, filled = false) => h`<svg class="icon" aria-hidden="true" viewBox="0 0 24 24" width="${size}" height="${size}" fill="${filled?'currentColor':'none'}" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="${glyphs[name]}"/></svg>`;
export const logo = h`<img src="/mark.svg" width="31" height="31" alt="">`;
export function opts(data, selected) {
  return data.map(row => {
    const [key, label] = Array.isArray(row) ? row : [row, row];
    return h`<option value="${key}" ${key === selected && 'selected'}>${label}</option>`;
  });
}
export const imgUrl = imageId => '/api/v1/images/' + path(String(imageId).split('/').pop());
export function photo(imageId, cls = 'thumb', alt = '商品实物图') {
  return imageId ? h`<img class="${cls}" loading="lazy" alt="${alt}" src="${imgUrl(imageId)}">`
    : h`<span class="${cls} empty-photo">${icon('camera')}</span>`;
}
export const firstPhoto = item => (item.imageIds || item.imageRefs || [])[0];
export const tag = (label, cls = '') => h`<span class="tag ${cls}">${label}</span>`;
export const avatar = nickname => h`<span class="avatar">${[...text(nickname)][0] || '同'}</span>`;
export const hint = (message, cls = '') => h`<div class="hint ${cls}">${icon('shield',17)}<div>${message}</div></div>`;
export const line = (label, val) => h`<div class="line"><span>${label}</span><div>${val ?? '—'}</div></div>`;
export const empty = (title, message = '', kind = 'bag') => h`<section class="empty"><i>${icon(kind,34)}</i><h3>${title}</h3>${message && h`<p>${message}</p>`}</section>`;
export const tabs = (name, choices, selected, params = {}, field='side') => h`<nav class="tabs">${choices.map(([value,label]) =>
  h`<a class="${value === selected && 'active'}" href="${route(name,{...params,[field]:value})}">${label}</a>`)}</nav>`;
export const credit = profile => h`<div class="credit">信用分 ${profile.score} · ${profile.count ? h`${profile.count} 条评价 · 均分 ${Number(profile.mean).toFixed(2)} 星${(profile.smallSample || profile.count < 3) && '（样本较少）'}` : '暂无评价'}</div>`;
let toastTimer;
export function toast(message) {
  const el = $('#toast');
  el.textContent = message;
  el.classList.add('visible');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('visible'), 3400);
}
export function fieldError(form, e) {
  const control = form?.elements?.namedItem(e.field);
  if (!control || !control.closest) return false;
  const box = control.closest('label') || control;
  const message = document.createElement('small');
  message.className = 'field-error';
  message.setAttribute('role','alert');
  message.textContent = e.message;
  box.after(message);
  control.setAttribute('aria-invalid', 'true');
  control.addEventListener('input', () => {control.removeAttribute('aria-invalid'); message.remove()}, {once:true});
  control.focus();
  return true;
}
export async function handle(e, form) {
  if (e.status === 401 && e.code !== 'AUTH_FAILED' && state.route !== 'login') {
    $('dialog').close();
    go('login', {returnPath:location.hash});
    return toast('会话已过期，请重新认证。登录后请核对并重新提交。');
  }
  const message = e.message || '暂时无法完成此操作';
  if (fieldError(form, e)) return;
  if ($('dialog').open) return $('#dialog-error').textContent = message;
  if (['STALE_VERSION','RESERVED','LOCKED','CONFLICT','AMOUNT_MISMATCH'].includes(e.code) && !form) refresh();
  toast(message);
}
export function on(selector, type, fn, root = document) {
  const seq = state.seq;
  $$(selector, root).forEach(el => el.addEventListener(type, async e => {
    if (type === 'submit') e.preventDefault();
    if (el.hasAttribute('aria-busy')) return;
    const guarded = ['submit', 'click'].includes(type);
    if (guarded) el.setAttribute('aria-busy','true');
    const form = type === 'submit' ? el : el.form;
    if (form && guarded) $$('.field-error', form).forEach(m => m.remove());
    try { await fn(el, e); }
    catch (err) { if (seq === state.seq) await handle(err, form); }
    finally { if (guarded) el.removeAttribute('aria-busy'); }
  }));
}
export const click = (selector, fn, root) => on(selector, 'click', fn, root);
export function confirmBox(title, content, ok = '确认', danger = false, cancel = '再想想') {
  const dialog = $('dialog');
  if (dialog.open) return Promise.resolve(false);
  dialog.innerHTML = h`<div class="pop ${danger && 'warn'}">
    <div class="circle">${icon(danger ? 'shield' : 'check',24)}</div>
    <h2 id="confirm-title">${title}</h2><div class="info">${content}</div>
    <div id="dialog-error" role="alert"></div>
    <form method="dialog" class="actions"><button value="cancel" class="outline" autofocus>${cancel}</button><button value="ok" class="${danger && 'danger'}">${ok}</button></form>
  </div>`;
  dialog.returnValue = '';
  dialog.showModal();
  return new Promise(resolve => dialog.addEventListener('close', () => resolve(dialog.returnValue === 'ok'), {once:true}));
}
export async function authorize(title = '请先完成校园认证', returnPath = location.hash) {
  if (state.user) return true;
  if (await confirmBox(title, '登录后返回当前页面，由你决定是否继续操作。', '认证登录', false, '继续浏览'))
    go('login', {returnPath});
  return false;
}
export async function signOut() {
  if (!await confirmBox('退出当前设备？','其他设备的登录状态不受影响。','退出登录',true)) return;
  await api('/sessions/current','DELETE');
  state.user = null; outstanding.clear();
  go('market', {}, true);
}

export class Page {
  constructor(params = {}) {
    this.params = params;
    this.seq = state.seq;
  }
  get live() { return this.seq === state.seq; }
  show(title, content, {right, left, active = '', bar, layout = '', backTo, plain = false} = {}) {
    if (!this.live) return;
    document.title = title + ' · 校园二手交易与信用管理平台';
    const links = [['market','逛逛'],['inbox','消息'],['listing','发布'],['orders','订单'],['me','我的']];
    $('#app').innerHTML = h`<div class="shell ${layout}">
      <header class="head ${plain && 'plain'}">
        ${plain ? h`<strong>${title}</strong> ${left}` : h`<button class="ghost" aria-label="返回" id="back">${icon('back')}</button><strong>${title}</strong>`}
        <div class="head-right">${right}</div>
      </header>
      <main>${content}</main>
      ${bar && h`<div class="bar actions">${bar}</div>`}
      ${active && h`<nav class="bottom" aria-label="主导航">${links.map(([key,name]) =>
        h`<a href="${route(key)}" class="${active === key && 'active'}"><span>${icon(key,24)}</span>${name}</a>`)}</nav>`}
    </div>`;
    click('#back', () => backTo ? go(backTo) : back());
  }
  async list(nextPage, render, bind, placeholder, selector = '#results') {
    const root = $(selector);
    const load = async () => {
      const data = await nextPage();
      if (!this.live) return;
      $('.more',root)?.remove();
      const batch = document.createElement('div');
      batch.className = 'batch';
      batch.innerHTML = data.items?.length ? data.items.map(render).join('') :
        (!root.childElementCount && !data.more ? placeholder || empty('暂无记录') : '');
      root.append(batch);
      bind?.(batch,data);
      if (data.more) {
        root.insertAdjacentHTML('beforeend','<button class="more outline">加载更多</button>');
        click('.more', load, root);
      }
    };
    await load();
  }
}
