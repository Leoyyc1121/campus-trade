import {$, Page, h, state, api, admin, empty, route, go, click, refresh, toast} from './ui.js';
import {LoginPage, ProfilePage, Inbox} from './account.js';
import {ListingPage, CatalogPage} from './market.js';
import {ConversationPage} from './conversation.js';
import {OrderPage} from './orders.js';
import {ReviewPage, DisputeDesk, StatisticsPage, AdminPage} from './governance.js';

const screens = {
  market:CatalogPage, product:CatalogPage, favorites:CatalogPage, myProducts:ListingPage, listing:ListingPage,
  login:LoginPage, me:ProfilePage, profile:ProfilePage, inbox:Inbox,
  chat:ConversationPage, offer:ConversationPage, offers:ConversationPage,
  orders:OrderPage, order:OrderPage, review:ReviewPage, credit:ReviewPage,
  report:DisputeDesk, case:DisputeDesk, cases:DisputeDesk, stats:StatisticsPage,
  adminProducts:AdminPage, adminAlerts:AdminPage, adminCases:DisputeDesk, adminStats:StatisticsPage
};
const guestPages = new Set(['market','product','credit','login']);
let active;
async function render(event) {
  const seq=++state.seq;
  active?.dispose?.();
  if ($('dialog').open) $('dialog').close();
  const [name,query] = location.hash.slice(1).split('?');
  state.route = Object.hasOwn(screens,name) ? name : 'market';
  state.params = Object.fromEntries(new URLSearchParams(query));
  if (event?.type === 'hashchange' && !history.state) history.replaceState({local:true},'');
  window.scrollTo(0,0);
  $('#app').innerHTML = h`<p class="loading" role="status">正在加载…</p>`;
  try {
    if (!event || !state.user || state.route.startsWith('admin')) {
      try {
        const profile = await api('/me/profile');
        if (seq===state.seq) state.user=profile;
      } catch (e) {
        if (seq!==state.seq) return;
        if (e.status!==401 && !guestPages.has(state.route)) throw e;
        state.user=null;
      }
    }
    if (seq!==state.seq) return;
    if (!state.user && !guestPages.has(state.route)) return go('login',{returnPath:location.hash},true);
    if (state.route.startsWith('admin') && !admin()) throw new Error('当前账号没有管理权限');
    if (state.route==='login' && state.user) return go('me',{},true);
    active = new screens[state.route](state.params);
    await active.render();
  } catch (err) {
    if (seq!==state.seq) return;
    if (err.status===401) {
      toast('登录已过期，请重新认证。');
      return go('login',{returnPath:location.hash},true);
    }
    active=new Page();
    active.show('校园集市',h`${empty('暂时无法打开页面',err.message,'shield')}
      <div class="row"><a class="btn outline grow" href="#market">返回逛逛</a><button id="retry" class="grow">重新加载</button></div>`);
    click('#retry',refresh);
  }
}

window.addEventListener('hashchange',render);
window.addEventListener('pageshow',event=>{ if(event.persisted) render() });
render();
