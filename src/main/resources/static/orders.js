import { $, $$, Page, api, keyed, state, path, h, route, tabs, click, on, stamp, mock, loadPage, empty, tag,
  money, price, line, confirmBox, hint, go, toast, refresh, opts, values, invalid, imgUrl } from './ui.js';
import {productRow} from './market.js';

const progress = {PENDING_PAYMENT:'待付款', PENDING_DELIVERY:'待交付', CANCELLING:'退款确认中', COMPLETED:'已完成', CANCELLED:'已取消'};
const reason = {BUYER:'买家主动取消',TIMEOUT:'超时未付款',DECISION:'已按裁决取消'};
const meetingState = {PENDING:'待确认',CONFIRMED:'已确认',REJECTED:'已拒绝',WITHDRAWN:'已撤回',REPLACED:'已替代',CANCELLED:'已取消'};
const paymentState = {CREATED:'已登记',PENDING:'结果确认中',SUCCESS:'已成功',FAILED:'未成功',MISMATCH:'金额异常，待核对'};
const paymentLabel = a => a.amountMismatch ? '金额异常，待人工核对'
  : a.result==='SUCCESS' && !a.accepted ? '异常来款，未计入订单' : paymentState[a.result] || '待人工核对';
const countdown = o => h`<span data-until="${Date.parse(o.payDeadline)-Date.parse(o.serverTime)}" data-start="${Date.now()}"></span>`;
function tick() {
  $$('[data-until]').forEach(t => {
    const seconds = Math.ceil((Number(t.dataset.until) - (Date.now()-Number(t.dataset.start))) / 1000);
    t.textContent = seconds > 0 ? '剩余 ' + Math.floor(seconds/60) + ':' + String(seconds%60).padStart(2,'0') : '期限已到，等待核对';
    if (seconds <= 0) {
      const entry = t.closest('a')?.querySelector('[data-pay-entry]');
      if (entry) entry.textContent = '查看进度';
    }
    if (seconds <= 0 && $('#pay')) {
      $('#pay').disabled = true; $('#cancel').disabled = true;
      $('#pay').textContent = '已到付款期限';
    }
  });
}
export class OrderPage extends Page {
  orderId = this.params.id;
  get url() {return '/orders/' + path(this.orderId)}
  async placeOrder(cmd) {
    const order = await keyed('/orders',cmd);
    go('order',{id:order.orderId});
    return order;
  }
  pay() { return keyed(this.url+'/attempts'); }
  proposeMeeting(cmd) { return api(this.url+'/meetings','POST',cmd); }
  registerDelivery() { return api(this.url+'/delivery','POST'); }
  confirmReceipt() { return api(this.url+'/receipt','POST'); }
  async render() {
    if (state.route === 'orders') await this.listOrders();
    else await this.detail(await api(this.url));
    if (this.live) {tick(); this.timer=setInterval(tick,1000)}
  }
  dispose() {clearInterval(this.timer)}
  async listOrders() {
    const side = this.params.side || 'buy';
    this.show('订单',h`${tabs('orders',[['buy','我买入的'],['sell','我卖出的']],side)}
      <div id="results" class="stack"></div>`,{active:'orders',plain:true,left:mock,right:h`<a href="${route('stats',{side})}">交易统计</a>`});
    await this.list(loadPage('/me/orders',{side}),o => h`<a href="${route('order',{id:o.orderId})}" class="card">
      <div class="spread"><b>订单 ${o.orderId}</b>${tag(progress[o.status],o.status==='PENDING_PAYMENT'?'red':'')}</div>
      <div class="mt">${productRow({...o,seller:side==='sell'?o.buyer:o.seller},mock)}</div>
      <div class="spread mt">
        <small>${o.status==='PENDING_PAYMENT'?countdown(o):reason[o.cancelReason]||stamp(o.createdAt,true)}</small>
        ${o.status==='PENDING_PAYMENT' && side==='buy'
          ? h`<span class="btn light compact" data-pay-entry>${o.paymentPending?'查询原结果':'去付款'}</span>`
          : h`<span class="btn light compact">查看详情</span>`}
      </div></a>`,tick,empty('暂无相关订单','买入和卖出的记录分别保存。','orders'));
  }
  async detail(o) {
    if (!this.live) return;
    const buyer = o.buyerId === state.user.userId;
    const unpaid = o.status==='PENDING_PAYMENT';
    const waiting = o.status==='PENDING_DELIVERY';
    const pending = o.attempts.find(a=>!['SUCCESS','FAILED'].includes(a.result));
    const before = Date.parse(o.serverTime)<Date.parse(o.payDeadline);
    const locked = o.locked || o.status==='CANCELLING';
    const available = waiting && !locked && !o.deliveredAt;
    const ended = o.status==='COMPLETED' || o.status==='CANCELLED';
    const confirmed = !ended && o.meetings.find(m=>m.status==='CONFIRMED');
    const proposed = !ended && !o.deliveredAt && o.meetings.find(m=>m.status==='PENDING');
    const previous = o.meetings.filter(m => m!==confirmed && m!==proposed);
    const party = buyer ? '卖家' : '买家';
    const other = buyer ? o.seller : o.buyer;
    const contact = (o.conversationId || (buyer && (unpaid||waiting))) &&
      h`<button class="ghost" id="contact">联系${party}</button>`;
    let bar;
    if (locked && o.caseId) {
      bar = h`<a class="btn" href="${route('case',{id:o.caseId})}">查看案件与补证</a>`;
    } else if (unpaid && pending) {
      bar = h`<button id="check">查询原结果</button>`;
    } else if (unpaid && buyer && before) {
      bar = h`<button id="cancel" class="outline">取消订单</button><button id="pay">模拟支付 ${money(o.agreedFen)}</button>`;
    } else if (available && !buyer) {
      bar = h`<button id="deliver">登记已交付</button>`;
    } else if (waiting && !locked && o.deliveredAt && buyer) {
      bar = h`<button id="receive">确认收货</button>`;
    } else if (o.reviewEnabled) {
      bar = h`<a class="btn" href="${route('review',{id:o.orderId})}">评价${party}</a>`;
    }
    const meetingCard = (m,label,actions) => h`<section>
      <div class="spread"><b>${label} · 第 ${m.version} 版</b>${tag(meetingState[m.status])}</div>
      ${line('北京时间',stamp(m.scheduledAt,true))}${line('校园公共地点',m.venue)}
      <small>${m.proposerId===state.user.userId?'我':'对方'}提出 · ${m.meetingId}</small>
      ${available && h`<div class="actions">${actions.map(([act,name]) =>
        h`<button class="compact ${act==='CONFIRM'?'':'outline'}" data-action="${act}" data-id="${m.meetingId}" data-version="${m.version}">${name}</button>`)}</div>`}</section>`;
    this.show('订单详情', h`<div class="stack">
      <section class="dark"><div class="spread"><strong>${progress[o.status]}</strong>
        ${unpaid ? countdown(o) : reason[o.cancelReason] || (waiting && o.deliveredAt && '卖家已登记')}</div>
        ${unpaid && h`<small>请在 ${stamp(o.payDeadline,true)} 前完成付款</small>`}
        ${waiting && !locked && h`<small>${o.deliveredAt?'请买家核对实物和快照后确认收货。':'面交后由卖家登记交付，再由买家确认收货。'}</small>`}
        ${o.status==='CANCELLING' && h`<small>确认原款退回后，订单才会取消。</small>`}
      </section>
      ${locked && hint('交易纠纷处理中，预约、交付和收货暂时不可用。')}
      ${pending && unpaid && hint(pending.amountMismatch
        ? '付款金额异常，请向管理员提供原尝试号核对。核对前不能再次付款或取消订单。'
        : '付款结果确认中，请按原尝试号查询，期间不能再次付款或取消订单。')}
      <section><div class="spread"><h3>订单快照</h3>${mock}</div>${productRow({...o,seller:party+' · '+other})}
        <p class="wrap mt">${o.conditionDescription}</p>
        <div class="pictures mt">${o.imageRefs.map(img => h`<a target="_blank" rel="noopener" href="${imgUrl(img)}">查看实物图 ${o.imageRefs.indexOf(img)+1}</a>`)}</div>
        <div class="actions">${contact}<button class="ghost" id="recheck">刷新进度</button></div></section>
      <section>${line('订单号',o.orderId)}${line('建单时间',stamp(o.createdAt,true))}${line('商品标价',money(o.listedFen))}
        ${line('成交依据',o.offerId ? o.offerId + ' · 第 '+o.roundNo+' 轮':'按标价购买')}
        ${line('成交价',price(o.agreedFen))}${o.deliveredAt && line('交付登记',stamp(o.deliveredAt,true))}
        ${o.completedAt && line('完成时间',stamp(o.completedAt,true))}${o.cancelledAt && line('取消时间',stamp(o.cancelledAt,true))}
      </section>
      ${o.attempts.map(a=>h`<section><div class="spread"><h3>付款尝试</h3>${tag(paymentLabel(a))}</div>
        ${line('尝试号',a.attemptId)}${line('模拟金额',money(a.amountFen))}
        ${a.paidAt && line('到账时间',stamp(a.paidAt,true))}${a.gatewaySerial && line('模拟流水',a.gatewaySerial)}
        <button class="ghost" data-check="${a.attemptId}">核对该次付款</button></section>`)}
      ${o.refunds.map(r=>h`<section><h3>模拟退款</h3>${line('退款号',r.refundId)}${line('退款金额',money(r.amountFen))}
        ${line('退款进度',paymentState[r.status]||'待核对')}${r.refundedAt && line('退款时间',stamp(r.refundedAt,true))}</section>`)}
      ${confirmed && meetingCard(confirmed,'当前安排',[['CANCEL','取消预约']])}
      ${proposed && meetingCard(proposed,confirmed?'改约提议':'预约提议',proposed.proposerId === state.user.userId ?
        [['WITHDRAW','撤回提议']] : [['REJECT','拒绝'],['CONFIRM','确认安排']])}
      ${proposed && confirmed && hint('改约获确认前，原安排仍然有效。')}
      ${available && !proposed && h`<section>
        <details><summary>${confirmed?'提出改约':'预约面交'}</summary><form id="meeting" class="mt">
          <label>面交时间（北京时间）<input type="datetime-local" name="scheduledAt" required></label>
          <label>校园公共地点<select name="venue" required>${opts([['','选择面交地点'],...(o.venues||[])])}</select></label>
          <button class="full">提交提议</button></form></details>
        <small class="mt">须对方确认后生效，也可自行约见。</small>
        </section>`}
      ${!!previous.length && h`<section><details><summary>历次面交安排</summary>
        ${previous.map(m=>line('第 '+m.version+' 版 · '+(m.status==='PENDING'?'未确认':meetingState[m.status]),stamp(m.scheduledAt)+' '+m.venue))}</details></section>`}
      ${o.reviews.map(r=>h`<section><div class="spread"><h3>${r.reviewerId===state.user.userId?'我':'对方'}的评价</h3>
        ${r.status==='ACTIVE' ? tag(r.rating+' 星') : tag('已撤销','gray')}</div><p>${r.body}</p>
        ${r.reviewerId!==state.user.userId && r.status==='ACTIVE' && h`<a href="${route('report',{type:'REVIEW',id:r.reviewId})}">举报评价</a>`}</section>`)}
      </div>`,{bar,right:waiting && !locked ? h`<a href="${route('report',{type:'TRADE',id:o.orderId})}">申请纠纷</a>` : mock});
    click('#contact',async () => {
      const chat = o.conversationId ? o : await api('/conversations','POST',{productId:o.productId});
      go('chat',{id:chat.conversationId});
    });
    click('#recheck',refresh);
    click('#cancel',async () => {
      if (!await confirmBox('取消待付款订单？', h`订单 ${o.orderId}<p>${mock} ${price(o.agreedFen)}</p>取消后释放商品占用，旧议价不会自动恢复。`,'确认取消',true,'保留订单')) return;
      await api(this.url+'/cancel','POST');
      refresh();
    });
    click('#pay',async () => {
      if (!await confirmBox('确认模拟付款？',h`${o.title}<p>应付 ${price(o.agreedFen)}</p><p>不会扣除真实资金。</p>`,'模拟支付')) return;
      let result;
      try { result = await this.pay(); }
      catch (e) {
        if (e.code==='AMOUNT_MISMATCH') refresh();
        throw e;
      }
      if (result.result==='PENDING' && await confirmBox('付款结果确认中', h`付款尝试 ${result.attemptId}<p>请不要重复付款，核对期间无法取消订单。</p>`,'查询原结果',false,'稍后查看'))
        await this.check(result.attemptId);
      else refresh();
    });
    click('#check',() => this.check(pending.attemptId));
    click('[data-check]',b => this.check(b.dataset.check));
    on('#meeting','submit',async form => {
      const {venue,scheduledAt} = values(form);
      const time = scheduledAt + ':00+08:00';
      if (Date.parse(time) <= Date.parse(o.serverTime)) throw invalid('scheduledAt','请选择将来的时间');
      await this.proposeMeeting({venue,scheduledAt:time});
      toast('已提交，请等待对方确认');
      refresh();
    });
    click('[data-action]',async b => {
      const {action,id,version} = b.dataset;
      if (!await confirmBox(b.textContent+'？','本次操作仅针对第 '+version+' 版面交安排。')) return;
      const confirm = action==='CONFIRM';
      await api('/meetings/'+path(id)+(confirm?'/confirm':'/actions'),'POST',{version:+version,...(confirm?{}:{action})});
      refresh();
    });
    click('#deliver',async () => {
      if (!await confirmBox('已把商品交给买家？','登记后不能再改约。买家确认收货后才计入成交。','登记已交付')) return;
      await this.registerDelivery();
      refresh();
    });
    click('#receive',async () => {
      if (!await confirmBox('已收到并核对商品？',h`${o.title}<p>${mock} ${price(o.agreedFen)}</p>确认后订单完成，双方可互评。有问题请先申请纠纷。`,'确认收货')) return;
      await this.confirmReceipt();
      refresh();
    });
  }
  async check(attemptId) {
    const result = await api('/attempts/'+path(attemptId)+'/check','POST');
    toast(paymentLabel(result));
    refresh();
  }
}
