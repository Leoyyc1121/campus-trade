import {Page, state, api, h, $, click, on, toast, go, route, tabs, mock, tag, price, stamp, avatar, empty, hint,
  path, invalid, amount, values, confirmBox, id, keyed, loadPage, handle, refresh} from './ui.js';
import {productRow} from './market.js';

const offerState = {OPEN:'协商中',ACCEPTED:'已成交',REJECTED:'已拒绝',INVALIDATED:'已失效'};
const mine = userId => state.user.userId === userId;
export class ConversationPage extends Page {
  productId = '';
  async sendText(text) {
    const original = this.pending || {clientMessageId:id(),body:text};
    this.pending = original;
    try {
      const result = await api(this.messagesUrl,'POST',original);
      this.pending = null;
      return result;
    } catch (e) {
      if (e.status && e.status<500) this.pending = null;
      throw e;
    }
  }
  submitOffer(price) {
    if (!this.offer) return api('/offers','POST',{productId:this.productId,priceVersion:this.chat.priceVersion,amountFen:price});
    return api('/offers/'+path(this.offer.offerId)+'/responses','POST',{roundNo:this.offer.roundNo, action:'COUNTER',amountFen:price});
  }
  acceptOffer(round) {
    return keyed('/offers/'+path(this.offer.offerId)+'/accept',{roundNo:round});
  }
  async render() {
    if (state.route === 'offers') return this.listOffers();
    if (state.route === 'offer') return this.offerDetail();
    return this.openChat();
  }
  async listOffers() {
    const {side='sent',productId} = this.params;
    this.show('我的议价',h`${tabs('offers',[['sent','我发起的'],['received','我收到的']],side,{productId})}
      ${productId && h`<div class="spread mt"><small>当前商品的议价记录</small><a href="#offers">全部商品</a></div>`}
      <div class="stack mt" id="results"></div>`,{right:mock,active:'inbox'});
    await this.list(loadPage('/me/offers',{side,productId}),o => h`<a class="card" href="${route('offer',{id:o.offerId})}">
      ${productRow(o,tag(offerState[o.status],o.status==='OPEN'?'':'gray'))}
      <div class="spread mt"><small>第 ${o.roundNo} 轮 · ${mine(o.proposerId)?'我的报价':'对方报价'}</small>${price(o.amountFen)}</div></a>`,
    null,empty('暂无议价记录','正式报价后，可在此查看协商进度。','inbox'));
  }
  quoteForm(label) {
    return h`<form id="quote" class="card mt"><label>${label}（元）<input name="amountFen" inputmode="decimal" placeholder="不高于当前标价" required></label>
      <div class="actions"><button type="button" class="outline" id="hide-quote">取消</button><button>提交${label}</button></div></form>`;
  }
  bindQuote(listed) {
    const form = $('#quote');
    form.hidden = true;
    click('#show-quote',() => {
      form.hidden = false;
      form.elements.amountFen.focus();
      form.scrollIntoView({block:'center'});
    });
    click('#hide-quote',() => {form.hidden=true});
    on('#quote','submit',async form => {
      const fen = amount(values(form).amountFen,'amountFen');
      if (fen > listed) throw invalid('amountFen','报价不能高于当前标价。');
      if (!await confirmBox('确认提交正式报价？',h`${mock} ${price(fen)}<p>对方接受后，将按本次金额创建订单。</p>`,'提交报价')) return;
      try {
        const result = await this.submitOffer(fen);
        go('offer',{id:result.offerId || this.offer.offerId});
      } catch (e) {
        if (['STALE_VERSION','CONFLICT','RESERVED'].includes(e.code)) refresh();
        throw e;
      }
    });
  }
  async offerDetail() {
    const o = this.offer = (await api('/me/offers','GET',{offerId:this.params.id})).items[0];
    if (!o) throw new Error('未找到你的议价记录');
    if (!this.live) return;
    this.productId = o.productId;
    const canReply = o.status === 'OPEN' && !mine(o.proposerId);
    this.show('议价详情',h`<div class="stack"><section>${productRow(o,mock)}</section>
      <section><div class="spread"><h3>议价记录</h3>${tag(offerState[o.status])}</div>
      <small>议价单 ${o.offerId}</small>
      <div class="timeline">${o.rounds.map(r => h`<article><div class="spread">
        <b>第 ${r.roundNo} 轮 · ${mine(r.proposerId)?'我':'对方'}的${r.roundNo===1?'报价':'还价'}</b>${price(r.amountFen)}</div>
        <small>${stamp(r.proposedAt)} · ${r.roundNo!==o.roundNo?'已被还价':o.status==='OPEN'?(canReply?'待我回应':'等待对方回应'):offerState[o.status]}</small>
        </article>`)}</div></section>
      ${o.status==='OPEN' && hint('接受后按本轮金额建单，报价本身不占用商品。')}
      ${o.status==='INVALIDATED' && hint('商品状态或标价已变化，原报价不能再成交。')}
      ${canReply && this.quoteForm('还价')}
      ${o.orderId && h`<a class="btn full" href="${route('order',{id:o.orderId})}">查看交易订单</a>`}</div>`,
      {right:h`<button class="ghost" id="to-chat">会话</button>`,
       bar:canReply && h`<button class="outline" id="reject">拒绝</button><button id="show-quote" class="light">还价</button><button id="accept">接受本轮</button>`});
    if (canReply) this.bindQuote(o.priceFen);
    click('#to-chat',async () => {
      const chat = o.conversationId ? o : await api('/conversations','POST',{productId:o.productId});
      go('chat',{id:chat.conversationId});
    });
    click('#reject',async () => {
      if (!await confirmBox('拒绝本轮报价？','本次议价随即结束，商品仍可出售。','拒绝',true)) return;
      await api('/offers/'+path(o.offerId)+'/responses','POST',{roundNo:o.roundNo,action:'REJECT'});
      refresh();
    });
    click('#accept',async () => {
      if (!await confirmBox('接受本轮报价？',h`<b>第 ${o.roundNo} 轮　${price(o.amountFen)}</b><p>确认后按本轮金额建单，由买家在截止前付款。</p>${mock}`,'接受并建单')) return;
      const order = await this.acceptOffer(o.roundNo);
      go('order',{id:order.orderId});
    });
  }
  async openChat() {
    this.messagesUrl = '/conversations/'+path(this.params.id)+'/messages';
    this.messages = new Map();
    this.next = loadPage(this.messagesUrl);
    const c = this.chat = await this.next();
    this.productId = c.productId;
    if (!this.live) return;
    const buyer = mine(c.buyerId);
    const offers = await api('/me/offers','GET',{side:buyer?'sent':'received',productId:c.productId});
    if (!this.live) return;
    const current = offers.items.find(o=>o.status==='OPEN' && o.buyerId===c.buyerId);
    const quote = buyer && c.available && !current;
    this.show(c.otherName||'商品会话',h`<section>
      ${productRow(c,quote && h`<button class="compact light" id="show-quote">报价</button>`)}
      <div class="spread mt">${mock}<small>聊天内容不改变成交价</small></div></section>
      ${quote && this.quoteForm('报价')}
      ${current && h`<a class="btn full light mt" href="${route('offer',{id:current.offerId})}">第 ${current.roundNo} 轮 · 查看正式报价</a>`}
      <button class="full ghost mt" id="older">查看更早的消息</button>
      <div id="messages" aria-live="polite"></div><div id="failed"></div>`,{
        right:h`<a href="${route('offers',{side:buyer?'sent':'received',productId:c.productId})}">议价单</a>`,
        bar:h`<form id="message" class="composer"><input name="body" required placeholder="输入消息" aria-label="消息内容" autocomplete="off"><button>发送</button></form>`
      });
    if (quote) this.bindQuote(c.priceFen);
    this.drawMessages(c,true);
    click('#older',async () => {
      const older = await this.next();
      if (this.live) this.drawMessages(older,true);
    });
    const send = async () => {
      if (!this.live || this.sending) return;
      const form = $('#message'), input = form.elements.body;
      if (!this.pending && !input.value.trim()) throw invalid('body','请输入消息内容。');
      this.sending = true;
      try {
        await this.sendText(input.value);
        if (!this.live) return;
        input.value = '';
        $('#failed').replaceChildren();
        await this.sync(true);
      } catch (e) {
        if (this.pending && this.live) {
          $('#failed').innerHTML = h`<div class="chat-bubble mine"><article>
            <p>${this.pending.body}</p><button class="ghost bad">待重发 · 点此重试</button></article></div>`;
          click('#failed button',send);
          window.scrollTo(0,document.body.scrollHeight);
        }
        throw e;
      } finally {
        input.readOnly = !!this.pending;
        this.sending = false;
      }
    };
    on('#message','submit',send);
    this.retry = () => { if (this.pending && this.live) send().catch(handle) };
    window.addEventListener('online',this.retry);
    this.poll = setInterval(() => {
      if (!document.hidden && this.live && navigator.onLine) this.sync().catch(e => {
        if (e.status === 401 || e.status === 403) { clearInterval(this.poll); handle(e); }
      });
    },6000);
    window.scrollTo(0,document.body.scrollHeight);
  }
  dispose() {
    clearInterval(this.poll);
    if (this.retry) window.removeEventListener('online',this.retry);
  }
  async sync(scroll = false) {
    // 一次轮询只锁定一个查询快照，补齐与原窗口之间的消息后再刷新界面。
    const next = loadPage(this.messagesUrl);
    const incoming = [];
    let page;
    do {
      page = await next();
      if (!this.live) return;
      incoming.push(...page.items);
    } while (page.more && !page.items.some(item => this.messages.has(item.messageId)));
    const bottom = window.scrollY + window.innerHeight >= document.body.scrollHeight - 50;
    this.drawMessages({items:incoming},false);
    if (scroll || bottom) window.scrollTo(0,document.body.scrollHeight);
  }
  drawMessages(result, updateCursor) {
    if (updateCursor) $('#older').hidden = !result.more;
    const unseen = result.items.filter(m => !this.messages.has(m.messageId));
    for (const msg of unseen) this.messages.set(msg.messageId,msg);
    const list = [...this.messages.values()].sort((a,b) => Date.parse(a.sentAt)-Date.parse(b.sentAt)
      || (a.messageId < b.messageId ? -1 : a.messageId > b.messageId ? 1 : 0));
    $('#messages').innerHTML = list.length ? list.map(m => h`<div class="chat-bubble ${mine(m.senderId)?'mine':'peer'}">
      ${avatar(mine(m.senderId)?state.user.nickname:this.chat.otherName)}
      <article><p>${m.body}</p><time>${stamp(m.sentAt,true)}</time></article></div>`).join('') :
      empty('开始沟通','可以询问成色和面交细节。请勿发送校园账号或凭据。','inbox');
    // 已展示过的消息也可能刚刚恢复投递。只为本人的已投递未读提醒确认已读。
    for (const msg of result.items) {
      if (!mine(msg.senderId) && msg.eventId)
        api('/me/notifications/'+path(msg.eventId)+'/read','PUT').catch(() => {});
    }
  }
}
