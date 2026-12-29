import { Page, state, go, h, $, api, logo, campuses, opts, values, avatar, credit, on, click, toast, invalid, icon, admin, signOut, handle, stamp, route, path, tabs, tag, empty, loadPage } from './ui.js';

export class LoginPage extends Page {
  constructor(params) {
    super(params);
    this.returnPath = /^#[a-zA-Z]+(?:\?.*)?$/.test(params.returnPath || '') && !params.returnPath.startsWith('#login')
      ? params.returnPath : '#market';
  }
  async submitLogin(form) {
    try {
      const fields = values(form);
      if (!fields.consent) throw invalid('consent', '请先确认公开昵称');
      const {account,credential,nickname} = fields;
      const user = await api('/sessions','POST',{account:account.trim(), credential, nickname:nickname.trim()});
      state.user = user;
      location.replace(admin() && this.returnPath === '#market' ? '#adminProducts' : this.returnPath);
      return user;
    } finally { form.elements.credential.value = ''; }
  }
  render() {
    this.show('校园认证', h`<div class="campus-banner">${logo}<h1>校园二手交易与信用管理平台</h1><small>校园身份核验</small></div>
      <form class="card">
        <label>校园账号<input placeholder="请输入演示校园账号" name="account" maxlength="96" autocomplete="username" required></label>
        <label>登录凭据<input placeholder="请输入凭据" name="credential" autocomplete="current-password" type="password" required></label>
        <label>公开昵称<input placeholder="首次登录使用，已有账号保留原昵称" name="nickname" maxlength="64" autocomplete="nickname"></label>
        <label class="row"><input type="checkbox" name="consent" required>同意在公开资料中展示昵称</label>
        <button class="full mt">认证登录</button>
        <a href="#market" class="btn full ghost mt">暂不登录，先逛逛</a>
      </form><small class="center mt">平台不公开校园账号与联系方式</small>`, {layout:'login'});
    on('main form','submit',form => this.submitLogin(form));
  }
}

function publicCard(profile) {
  return h`<div class="row">${avatar(profile.nickname)}<div><h3>${profile.nickname}</h3><small>${profile.campus}</small>${credit(profile)}</div></div>`;
}

export class ProfilePage extends Page {
  editingUserId = state.user?.userId;
  async loadProfile() {
    this.original = await api('/me/profile');
    this.editingUserId = this.original.userId;
    return this.original;
  }
  requestPreview(draft) { return api('/me/profile/preview','POST',draft); }
  async saveProfile(draft) {
    if (!draft.nickname.trim()) throw invalid('nickname','昵称不能为空');
    const result = await api('/me/profile','PUT',draft);
    const profile = await this.loadProfile();
    state.user = profile;
    toast(result.duplicate ? '资料已保存。已有同名同学，请留意区分。' : '资料已保存');
    go('me',{},true);
    return profile;
  }
  async render() {
    const profile = await this.loadProfile();
    if (!this.live) return;
    if (state.route === 'me') {
      const links = [
        ['me','维护资料','profile'],['bag','我发布的','myProducts'],['heart','我的收藏','favorites'],
        ['inbox','我的议价','offers'],['shield','我的案件','cases'],['stats','个人交易统计','stats']
      ];
      if (admin()) links.push(['orders','进入管理端','adminProducts']);
      this.show('我的', h`<div class="stack">
        <a class="card" href="#profile">${publicCard(profile)}</a>
        <section class="menu divide">${links.map(([glyph,label,url]) =>
          h`<a href="#${url}">${icon(glyph)}${label}${icon('next',15)}</a>`)}</section>
        <button class="full outline" id="exit">退出登录</button></div>`,{active:'me', plain:true});
      click('#exit',signOut);
      return;
    }
    this.show('维护资料',h`<form id="profile" class="stack">
      <section><h3>基本资料</h3>
        <label>昵称<input name="nickname" maxlength="64" value="${profile.nickname}" required></label>
        <label>所在校区<select name="campus">${opts(campuses,profile.campus)}</select></label>
      </section>
      <section><div class="spread"><h3>公开预览</h3>${tag('对方可见')}</div>
        <div id="preview">${publicCard(profile)}</div>
        <small class="mt">校园账号与联系方式不在公开资料中展示</small>
      </section>
      </form>`,{bar:h`<a class="btn outline" href="#me">放弃修改</a><button form="profile">保存资料</button>`});
    let timer, serial = 0;
    on('#profile','input',form => {
      clearTimeout(timer);
      const seq = ++serial;
      timer = setTimeout(async () => {
        if (!this.live) return;
        try {
          const draft = await this.requestPreview(values(form));
          if (this.live && seq === serial) $('#preview').innerHTML = publicCard(draft);
        } catch (e) {
          if (this.live && seq === serial) {
            $('#preview').textContent = '请核对需公开的资料';
            handle(e,form);
          }
        }
      },300);
    });
    on('#profile','submit',form => this.saveProfile(values(form)));
  }
}

const noticeTypes = {
  MESSAGE:['会话','收到新的私聊消息','chat'],
  OFFER:['议价','报价进度已更新','offer'],
  ORDER:['订单','交易状态已更新','order'],
  MEETING:['预约','面交安排已更新','order'],
  REVIEW:['评价','交易评价已更新','order'],
  CASE:['案件','案件进度已更新','case'],
  PRODUCT:['商品','商品展示状态已更新','myProducts']
};
export class Inbox extends Page {
  async render() {
    const side = this.params.side || 'chat';
    this.show('消息',h`${tabs('inbox',[['chat','商品会话'],['notice','站内提醒']],side)}
      <div id="results" class="stack"></div><div id="recent"></div>`,
    {plain:true,right:h`<a href="#offers">我的议价</a>`,active:'inbox'});
    if (side === 'chat') {
      await this.list(loadPage('/me/conversations'), item => h`<div class="card">
        <a class="row text" href="${route('chat',{id:item.conversationId})}">
          ${avatar(item.otherName)}
          <div class="grow"><div class="spread"><b>${item.otherName}</b><time>${item.sentAt && stamp(item.sentAt)}</time></div>
          <small class="clip">${item.title}</small>
          <div class="clip">${item.lastMessage || '进入会话'}</div></div>
          ${item.unread > 0 && h`<span class="notice-count">${item.unread}</span>`}
        </a>
        <div class="actions"><button class="ghost" data-fold="${item.conversationId}">折叠会话</button></div>
      </div>`, root => click('[data-fold]', async b => {
        await api('/conversations/' + path(b.dataset.fold) + '/fold','PUT',{folded:true});
        b.closest('.card').remove(); toast('已从你的列表折叠，双方消息仍保留。');
      },root), empty('暂无商品会话','从商品详情联系卖家后，可以在这里继续交流。','inbox'));
      if (!this.live) return;
      const recent = await api('/me/notifications','GET',{page:1});
      if (!recent.items.length || !this.live) return;
      $('#recent').innerHTML = h`<div class="spread mt"><h3>最近提醒</h3><a href="#inbox?side=notice">全部提醒</a></div>
        <div class="stack mt">${recent.items.slice(0,2).map(n => this.notice(n))}</div>`;
      this.bindNotices($('#recent'));
    } else {
      await this.list(loadPage('/me/notifications'),n => this.notice(n),root => this.bindNotices(root),empty('暂无提醒','','bell'));
    }
  }
  notice(n) {
    const [name,title] = noticeTypes[n.eventType] || ['业务','业务进度已更新'];
    return h`<div class="card"><div class="spread">${tag(name+'提醒')}<time>${stamp(n.createdAt)}</time></div>
      <div class="spread"><b>${title}</b>${n.read ? tag('已读','gray') : tag('未读','red')}</div>
      <div class="actions">
        ${!n.read && h`<button class="ghost" data-read="${n.eventId}">标记已读</button>`}
        <button class="light compact" data-read="${n.eventId}" data-kind="${n.eventType}" data-id="${n.ref}">查看进度${icon('next',14)}</button>
      </div></div>`;
  }
  bindNotices(root) {
    click('[data-read]',async b => {
      const {read,kind,id} = b.dataset;
      await api('/me/notifications/'+path(read)+'/read','PUT');
      const target = noticeTypes[kind]?.[2];
      if (kind==='CASE' && admin()) {
        const item = await api('/cases/'+path(id));
        if (item.isParty) go('case',{id});
        else go('adminCases',{scope:'assigned',id});
      }
      else if (target) go(target,{id});
      else await this.render();
    },root);
  }
}
