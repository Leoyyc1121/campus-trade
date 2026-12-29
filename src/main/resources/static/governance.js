import { $, $$, Page, state, api, path, route, go, h, tag, mock, line, price, money, today, stamp, opts,
  click, on, empty, avatar, credit, hint, icon, logo, confirmBox, toast, refresh, authorize, loadPage, keyed,
  invalid, values, signOut, photo, imgUrl, tabs } from './ui.js';
import { categories, pictures, productRow, sale, visibility } from './market.js';

const types = {PRODUCT:'举报商品',USER:'举报用户',REVIEW:'举报评价',TRADE:'交易纠纷',RISK:'异常核查'};
const decisions = {DISMISS:'驳回申请',VIOLATION:'认定违规',HIDE:'下架商品',REVOKE:'撤销评价',CONTINUE:'继续履约',CANCEL_REFUND:'取消订单并模拟退款'};
const statuses = {PENDING:'待处理',PROCESSING:'处理中',CLOSED:'已结案'};
const stars = ['','很不满意','不满意','一般','满意','非常满意'];
const workspaces = {
  adminProducts:['bag','商品治理'],adminAlerts:['shield','异常核查'],
  adminCases:['orders','案件处理'],adminStats:['stats','交易统计']
};

function adminFrame(body) {
  const title = workspaces[state.route][1];
  document.title = title + ' · 校园交易管理';
  $('#app').innerHTML = h`<div class="admin"><aside>
    <div class="row">${logo}<b>校园交易管理</b></div><small>工作区</small>
    ${Object.entries(workspaces).map(([key,[glyph,name]]) =>
      h`<a href="#${key}" class="${key===state.route && 'active'}">${icon(glyph)}${name}</a>`)}
    <footer>校园二手交易<br>与信用管理平台</footer></aside>
    <div><header class="top row"><span class="crumb muted">管理端　/　${title}</span>
      <span class="push">${mock}</span>${avatar(state.user.nickname)}
      <b>${state.user.nickname} · 管理员</b><a href="#market">交易端</a><button class="ghost" id="exit">退出</button>
    </header><main>${body}</main></div></div>`;
  click('#exit',signOut);
}
export class ReviewPage extends Page {
  orderId = this.params.id;
  submitReview(cmd) {return api('/orders/'+path(this.orderId)+'/reviews','POST',cmd)}
  viewCredit(id) {return api('/users/'+path(id)+'/credit')}
  async render() {
    if (state.route === 'credit') {
      const profile = await this.viewCredit(this.params.id);
      if (!this.live) return;
      this.show('公开信用',h`<div class="stack"><section><h3>信用摘要</h3>${credit(profile)}</section>
        ${(profile.reviews||[]).map(r=>h`<section><div class="spread">${tag(r.rating+' 星')}<button class="ghost" data-ref="${r.reviewId}">举报评价</button></div>
          <p class="wrap">${r.body}</p></section>`)}
        ${state.user?.userId!==this.params.id && h`<button class="outline full" id="user-report">举报用户</button>`}</div>`);
      click('[data-ref], #user-report',async b=>{
        if (await authorize()) go('report',{type:b.dataset.ref?'REVIEW':'USER',id:b.dataset.ref||this.params.id});
      });
      return;
    }
    const o = await api('/orders/'+path(this.orderId));
    if (!o.reviewEnabled) throw new Error('该笔交易当前不可评价，请核对交易进度和已有评价。');
    const buyer = o.buyerId===state.user.userId;
    const profile = await this.viewCredit(buyer?o.sellerId:o.buyerId);
    if (!this.live) return;
    this.show('交易评价',h`<div class="stack"><section>${productRow(o,mock)}</section>
      <form id="review" class="card"><div class="row">${avatar(buyer?o.seller:o.buyer)}<div>
        <b>评价${buyer?'卖家':'买家'} · ${buyer?o.seller:o.buyer}</b>${credit(profile)}</div></div>
        <div class="stars">${[1,2,3,4,5].map(n=>h`<button type="button" aria-label="${n}星" aria-pressed="false" data-rating="${n}">★</button>`)}</div>
        <p id="rating" class="center">请选择 1～5 星</p>
        <label class="mt">文字评价（选填）<textarea name="body" placeholder="说说商品描述和面交体验"></textarea></label>
        <small>每笔已完成订单，买卖双方各可评价一次。</small></form></div>`,
    {bar:h`<button form="review">提交评价</button>`});
    let rating = 0;
    click('[data-rating]',button => {
      rating = +button.dataset.rating;
      $$('[data-rating]').forEach(b=>{
        b.classList.toggle('chosen', +b.dataset.rating<=rating);
        b.setAttribute('aria-pressed',String(b===button));
      });
      $('#rating').textContent = rating+' 星 · '+stars[rating];
    });
    on('#review','submit',async form => {
      if (!rating) return toast('请先选择星级');
      await this.submitReview({rating, body:values(form).body.trim()});
      toast('评价已提交');
      go('order',{id:this.orderId},true);
    });
  }
}

// 通过本人会话和消息的授权查询选择证据，不向承办人开放整段私聊。
function evidenceInput() {
  return h`<fieldset class="mt"><legend>补充图片（选填）</legend><div class="pictures"></div>
      <small>支持 JPG、PNG，每张不超过 5 MB。</small></fieldset>
    <details class="mt"><summary>引用会话片段（选填）</summary>
      <label class="mt">我的会话<select id="chat-choices"><option value="">请选择商品会话</option></select></label>
      <button id="load-chats" type="button" class="ghost">加载更多会话</button>
      <div id="excerpts"></div><button type="button" id="earlier" class="ghost" hidden>查看更早的消息</button>
      <div id="selected" class="mt"></div>
    </details>`;
}
function attachEvidence(form) {
  const images = pictures(form,'EVIDENCE');
  const selected = new Map();
  const choices = $('#chat-choices',form), more = $('#load-chats',form), older = $('#earlier',form);
  const chats = loadPage('/me/conversations');
  let loadHistory;
  const fetchChats = async () => {
    const page = await chats();
    for (const c of page.items) choices.add(new Option(c.title+' · '+c.otherName,c.conversationId));
    more.hidden = !page.more;
    if (!choices.options[1]) choices.options[0].text = '暂无可引用的会话';
  };
  on('summary','click',()=>{ if (!choices.options[1]) return fetchChats() },form);
  click('#load-chats',fetchChats,form);
  const renderSelected = () => {
    const area = $('#selected',form);
    area.innerHTML = [...selected].map(([ref,msg]) =>
      h`<div class="spread"><small class="clip">已选 · ${msg}</small><button type="button" class="ghost" data-remove-ref="${ref}">移除</button></div>`).join('');
    click('[data-remove-ref]',button=>{
      selected.delete(button.dataset.removeRef);
      $$('[data-ref]',form).forEach(b=>{b.checked=selected.has(b.dataset.ref)});
      renderSelected();
    },area);
  };
  const readMessages = async () => {
    const chat = choices.value;
    const page = await loadHistory();
    if (chat!==choices.value) return;
    older.hidden = !page.more;
    const batch=document.createElement('div');
    batch.innerHTML=page.items.map(msg=>{
      const ref=chat+':'+msg.messageId;
      return h`<label class="row mt"><input type="checkbox" data-ref="${ref}" ${selected.has(ref)&&'checked'}>
        <span>${msg.body}<small>${stamp(msg.sentAt,true)} · ${msg.senderId===state.user.userId?'我':'对方'}</small></span></label>`;
    }).join('');
    on('[data-ref]','change',b=>{
      if (b.checked) selected.set(b.dataset.ref,b.nextElementSibling.textContent);
      else selected.delete(b.dataset.ref);
      renderSelected();
    },batch);
    $('#excerpts',form).prepend(batch);
  };
  on('#chat-choices','change',async () => {
    $('#excerpts',form).replaceChildren(); older.hidden=true;
    if (!choices.value) return;
    loadHistory=loadPage('/conversations/'+path(choices.value)+'/messages');
    await readMessages();
  },form);
  click('#earlier',readMessages,form);
  return () => {
    if (form.dataset.uploading) throw invalid('imageIds','请等待图片上传完成');
    return [...images,...selected.keys()];
  };
}
function reportSaved(result) {
  const list = result.deniedIndexes || [];
  toast(list.length ? '申请已保存。第 '+list.map(i=>i+1).join('、')+' 项附件未获授权，请核实后补交。' : '已保存，可在案件进度中查看');
}
// 只转换服务器在证据正文前写入的时间。原始记录和用户消息中的日期保持不变。
function evidenceText(e) {
  if (e.sourceType !== 'MESSAGE') return e.content;
  return e.content.replace(/^(\S+ · )(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z)( · )/,
    (_,sender,time,separator) => sender + stamp(time,true) + separator);
}
const evidenceBlock = c => h`<div>
  <h3>授权材料与双方说明</h3>
  ${c.evidence?.length ? c.evidence.map(e=>h`<div class="evidence"><small>${e.submitterId} · ${stamp(e.capturedAt)}</small>
    ${e.sourceType==='IMAGE'?h`<a href="${imgUrl(e.content)}" target="_blank" rel="noopener">${photo(e.content,'thumb','证据图片')}</a>`
    : h`<p class="wrap">${e.sourceType==='MESSAGE' && '会话片段 · '}${evidenceText(e)}</p>`}</div>`)
    : h`<small>暂无可查看的补充材料</small>`}</div>`;
const deskHeader = c => h`<div class="desk-header">
    <div class="spread"><h3>案件 ${c.caseId}</h3>${tag(c.refundId && c.status!=='CLOSED'?'待退款 · 核对中':statuses[c.status])}
      ${c.type==='TRADE' && c.status!=='CLOSED' && tag('履约锁定','gold')}<span class="push muted">${stamp(c.createdAt,true)}</span></div>
    <div class="row"><b>${types[c.type]}</b>${c.targetRef}
      ${c.handlerId && h`<small class="push">承办人 ${c.handlerId}</small>`}</div>
    ${c.reports?.length ? c.reports.map(r=>h`<div class="case-reason"><small>申请人 ${r.reporterId}</small><p class="wrap">${r.reason}</p></div>`) : c.reason}
    ${c.decision && h`<div>${tag(decisions[c.decision])} ${c.decisionReason}</div>`}
    ${c.refundId && h`<small>退款号 ${c.refundId}</small>`}
  </div>`;
const caseInfo = c => h`<div class="spread"><h3>案件 ${c.caseId}</h3>${tag(c.refundId && c.status!=='CLOSED'?'退款核对中':statuses[c.status])}</div>
  ${line(types[c.type],c.targetRef)}
  ${c.createdAt && line('申请时间',stamp(c.createdAt,true))}
  ${c.reports?.length ? c.reports.map(r=>h`<div class="case-reason"><small>申请人 ${r.reporterId}</small><p class="wrap">${r.reason}</p></div>`) : c.reason && line('申请理由',c.reason)}
  ${c.handlerId && line('承办人',c.handlerId)}
  ${c.decision && line('处理决定',decisions[c.decision])}
  ${c.decisionReason && line('裁决理由',c.decisionReason)}
  ${c.refundId && line('退款号',c.refundId)}
  ${c.type==='TRADE' && c.status!=='CLOSED' && hint('案件处理期间不能改约、登记交付或确认收货。')}`;
export class DisputeDesk extends Page {
  selectedCaseId = this.params.id;
  fileReport(cmd) {return keyed('/cases',cmd)}
  submitResolution(cmd) {return api('/cases/'+path(this.selectedCaseId)+'/resolution','POST',cmd)}
  async render() {
    if (state.route==='cases') {
      this.show('我的案件',h`<div id="results" class="stack"></div>`,{active:'me'});
      return this.list(loadPage('/cases',{scope:'mine'}),c=>h`<a class="card" href="${route('case',{id:c.caseId})}">${caseInfo(c)}</a>`,null,empty('暂无案件','','shield'));
    }
    if (state.route==='report') return this.report();
    if (state.route==='adminCases') return this.desk();
    const c = await api('/cases/'+path(this.selectedCaseId));
    if (!this.live) return;
    this.show('案件进度',h`<div class="stack"><section>${caseInfo(c)}</section>
       <section><h3>处理记录</h3><div class="timeline"><article>已收到申请<small>${stamp(c.createdAt,true)}</small></article>
         ${c.handlerId && h`<article>已指派承办人 · ${c.handlerId}</article>`}
         ${c.canReply && h`<article>可补充说明与证据</article>`}
         ${c.decision && h`<article>${decisions[c.decision]}</article>`}
         ${c.closedAt && h`<article>已结案<small>${stamp(c.closedAt,true)}</small></article>`}
       </div></section>
       ${c.type==='TRADE' && h`<a href="${route('order',{id:c.targetRef})}" class="btn light full">查看关联订单</a>`}
       <section>${evidenceBlock(c)}</section>
       ${c.canReply && h`<form class="card" id="supplement"><label>答辩或补充说明<textarea name="statement" placeholder="说明情况，或在下方补充证据"></textarea></label>
         ${evidenceInput()}</form>`}</div>`,
    {right:h`<button class="ghost" id="refresh">刷新</button>`,bar:c.canReply && h`<button form="supplement">提交答辩或补证</button>`});
    click('#refresh',refresh);
    if (c.canReply) {
      const readRefs=attachEvidence($('#supplement'));
      on('#supplement','submit',async form => {
        const refs=readRefs(),statement=values(form).statement.trim();
        if (!refs.length && !statement) throw invalid('statement','请填写说明或补充证据。');
        reportSaved(await api('/cases/'+path(c.caseId)+'/evidence','POST',{statement,refs}));
        refresh();
      });
    }
  }
  async report() {
    const {type,id} = this.params;
    const trade = type==='TRADE';
    const order=trade ? await api('/orders/'+path(id)) : null;
    if (!this.live) return;
    this.show(trade?'申请交易纠纷':types[type],h`<div class="stack">
      <section>${order && productRow(order,mock)}${line('关联对象',id)}</section>
      <form id="report" class="card">
        ${trade && h`<label>纠纷原因（选填）<select name="cause">${opts([['','直接填写说明'],'实物与描述不符','面交失约','其他'])}</select></label>`}
        <label>${trade?'纠纷':'举报'}原因与说明<textarea name="reason" placeholder="说明发生了什么、希望核实的事项" required></textarea></label>
        ${evidenceInput()}
      </form>
      ${hint(trade?'本单快照随案核实。受理后将暂停改约、交付和收货，双方可进入案件补证。':'一般举报不会暂停订单履约。你提交的必要材料将供当事人和承办人核实。')}
    </div>`,{bar:h`<button form="report">确认提交</button>`});
    const readRefs=attachEvidence($('#report'));
    on('#report','submit',async form=>{
      const {cause,reason:note}=values(form);
      if (!note.trim()) throw invalid('reason','请填写具体原因。');
      const reason=cause?cause+'，'+note.trim():note.trim();
      const result=await this.fileReport({type,targetRef:id,reason,refs:readRefs()});
      reportSaved(result);
      go('case',{id:result.caseId},true);
    });
  }
  async desk() {
    const {scope='pending',id}=this.params;
    const load=loadPage('/cases',{scope});
    const first=await load();
    const record=first.items.find(item=>item.caseId===id);
    this.selectedCaseId=id;
    let c=record;
    if (id) c=await api('/cases/'+path(id));
    if (!this.live) return;
    const handles=(c?.handlers||first.handlers||[]).filter(user=>user.userId!==c?.handlerId && !c?.parties?.includes(user.userId));
    const selected = c && c.status!=='CLOSED' && !c.decision;
    adminFrame(h`<div class="spread"><h1>案件处理</h1><div class="row">
      <a class="btn ${scope==='pending' && 'light'}" href="#adminCases?scope=pending">分派与改派</a>
      <a class="btn ${scope==='assigned' && 'light'}" href="#adminCases?scope=assigned">我承办的</a></div></div>
      <div class="list-detail mt"><section><h3>${scope==='pending'?'待办':'我承办的'}案件</h3><div id="results"></div></section>
      <section id="decision">${c ? h`${deskHeader(c)}
        ${selected && h`<form id="assign" class="spread"><div class="row">
          <select name="handlerId" aria-label="承办人" required>${opts([['','选择无利益关系的承办人'],...handles.map(o=>[o.userId,o.nickname+' · '+o.userId])])}</select>
          <button style="flex:none">${c.handlerId?'改派':'分派'}</button></div>
          ${c.handlerId && h`<label>改派或回避依据<input name="reassignReason" required maxlength="500" placeholder="说明需要改派的原因"></label>`}
          <small>与本案有利益关系时，请改派其他管理员。</small></form>`}
        ${scope==='assigned' && h`<div class="grid2">
          <div>${c.targetSummary && h`<h3>${c.type==='REVIEW'?'被举报评价':'受理时商品信息'}</h3><p class="wrap">${c.targetSummary}</p>`}
            ${c.snapshot && h`<h3>建单快照</h3>
            <b>${c.snapshot.title}</b>
            <div class="row">原标价 ${money(c.snapshot.listedFen)}　成交 ${price(c.snapshot.agreedFen)}</div>
            <p class="wrap">${c.snapshot.conditionDescription}</p>
            <div class="pictures mt">${c.snapshot.imageRefs?.map(img=>h`<a target="_blank" rel="noopener" href="${imgUrl(img)}">${photo(img)}</a>`)}</div>`}
            <div class="mt">${evidenceBlock(c)}</div>
          </div>
          <div>${selected && c.isHandler && this.decisionForm(c)}
            ${c.isHandler && c.refundId && c.status!=='CLOSED' && h`<button id="refund">核对原退款进度</button>`}</div></div>`}`
       : empty('选择案件查看进度',scope==='pending'?'分派后，承办人可查阅授权材料。':'请选择本人承办的案件。','shield')}</section>
       </div>`);
    let initial=true;
    await this.list(()=>{if(initial){initial=false;return first}return load()},item=>h`<a class="choice ${item.caseId===id&&'selected'}" href="${route('adminCases',{scope,id:item.caseId})}">
      <div class="spread"><b>${types[item.type]}</b>${tag(statuses[item.status])}</div><small>${item.caseId}</small></a>`,
    null,empty('暂无案件','','shield'));
    if (!this.live || !c) return;
    on('#assign','submit',async form=>{
      const {handlerId,reassignReason}=values(form);
      await api('/cases/'+path(id)+'/handler','PUT',{handlerId,reason:reassignReason});
      toast('承办人已更新。');
      go('adminCases',{scope:'assigned'});
    });
    on('#ask','submit',async form=>{
      await api('/cases/'+path(id)+'/evidence','POST',{statement:values(form).statement,refs:[]});
      toast('已登记补证要求。'); refresh();
    });
    click('#refund', async ()=>{
      const result=await api('/refunds/'+path(c.refundId)+'/check','POST');
      toast(result.closed?'模拟退款已确认，案件已结案。':
        result.result==='FAILED'?'本次退款未成功，将按原退款号重试。':'退款仍在核对，订单和案件继续保持锁定。');
      refresh();
    });
    on('#resolve','submit',async form=>{
      const {decision,reason,liableUserId}=values(form);
      if (decision==='DISMISS' && liableUserId) throw invalid('liableUserId','驳回申请时不能同时认定责任人。');
      if (decision==='VIOLATION'&&!liableUserId) throw invalid('liableUserId','认定违规必须选择责任人。');
      if (!await confirmBox('确认提交裁决？',h`案件 ${id}<p>${decisions[decision]}</p>
        ${liableUserId && h`<p>认定 ${liableUserId} 违规，将按规则扣分。</p>`}
        ${decision==='CANCEL_REFUND' && '退款核对成功后才会结案。'}`,'提交裁决',true)) return;
      await this.submitResolution({decision,reason,liableUserId:liableUserId||undefined});
      refresh();
    });
  }
  decisionForm(c) {
    const choices={TRADE:['DISMISS','CONTINUE','CANCEL_REFUND'],PRODUCT:['DISMISS','HIDE'],REVIEW:['DISMISS','REVOKE']}[c.type]||['DISMISS','VIOLATION'];
    const parties = c.parties || [];
    return h`<h3>核查与裁决</h3>
      <details class="mt"><summary>要求补充证据</summary><form id="ask" class="mt">
        <label>需补充的材料<textarea name="statement" required></textarea></label><button class="light compact">提交补证要求</button></form></details>
      <form id="resolve" class="mt">
        <label>处理决定<select name="decision" required>${opts([['','请选择'],...choices.map(key=>[key,decisions[key]])])}</select></label>
        <label>认定违规的责任人（可选）<select name="liableUserId">${opts([['','未认定违规'],...parties])}</select></label>
        <label>裁决理由与责任依据<textarea name="reason" required></textarea></label>
        <button class="full">核对并提交裁决</button>
      </form>`;
  }
}

export class StatisticsPage extends Page {
  selectedScope = state.route==='adminStats' ? 'school' : this.params.side||'buy';
  requestStatistics(q) {return api('/statistics','GET',q)}
  async render() {
    const school=state.route==='adminStats';
    if (!school && !['buy','sell'].includes(this.selectedScope)) this.selectedScope='buy';
    const end=today();
    const {from=end.slice(0,8)+'01',to=end,categoryId}=this.params;
    const parents=school ? await categories() : [];
    const categoryOptions=school ? (await Promise.all(parents.map(async ([id,name])=>[[id,name],...(await categories(id)).map(([k,n])=>[k,'　'+n])]))).flat() : [];
    const filters = h`<form id="period" class="${school?'filters-form':'card'}">
      <div class="fields"><label>起始日期<input type="date" name="from" value="${from}" required></label>
        <label>结束日期<input type="date" name="to" value="${to}" required></label></div>
      ${school && h`<label>商品分类<select name="categoryId">${opts([['','全部分类'],...categoryOptions],categoryId)}</select></label>`}
      <button class="${!school&&'full mt'}">查询</button></form>`;
    if (!this.live) return;
    if (school) adminFrame(h`<div class="spread"><h1>全校交易统计</h1>${filters}</div><div class="mt" id="totals"></div>`);
    else this.show('个人交易统计',h`${tabs('stats',[['buy','我买入的'],['sell','我卖出的']],this.selectedScope,{from,to})}
      ${filters}<div class="mt" id="totals"></div>`,
    {right:mock,bar:h`<a class="btn" href="${route('orders',{side:this.selectedScope})}">查看本人订单</a>`});
    on('#period','submit',form=>{
      const dates=values(form);
      if (dates.from>dates.to) throw invalid('to','结束日期不得早于起始日期');
      go(state.route,{...dates,side:school?undefined:this.selectedScope});
    });
    const result=await this.requestStatistics({scope:this.selectedScope,from,to,categoryId});
    if (!this.live) return;
    const {soldCount,totalFen,cancelledByReason:cancelled,byCategory=[]}=result;
    const cancelCard=h`<section><h3>取消来源</h3>${line('买家主动取消',cancelled.BUYER+' 笔')}
      ${line('超时取消',cancelled.TIMEOUT+' 笔')}${line('裁决取消',cancelled.DECISION+' 笔')}</section>`;
    $('#totals').innerHTML=h`<p class="muted">北京时间 ${from} 至 ${to}（含） · 按完成时间与实际成交价统计，取消按取消时间另计。</p>
      ${school ? h`<div class="metrics">
        <section>成交笔数<strong>${soldCount} 笔</strong><small>按订单完成时间</small></section>
        <section>实际成交额<strong>${money(totalFen)}</strong><small>按成交价汇总</small></section>
        <section>取消笔数<strong>${Object.values(cancelled).reduce((s,v)=>s+v,0)} 笔</strong><small>按取消时间单列</small></section></div>
        <div class="grid2"><section><h3>按建单分类统计</h3>
          ${byCategory.length ? byCategory.map(c=>h`<div class="row mt"><span>${c.name}</span>
            <progress class="grow" max="${soldCount||1}" value="${c.soldCount}"></progress><b>${c.soldCount} 笔</b>
            <span>${money(c.totalFen)}</span></div>`) : categoryId ? line('所选分类',soldCount+' 笔') : empty('区间内暂无成交','','stats')}</section>
          ${cancelCard}</div>` : h`<div class="stack"><section class="dark"><small>成交金额</small>
            <div class="spread"><strong class="sum">${money(totalFen)}</strong>${soldCount} 笔已完成</div></section>${cancelCard}</div>`}`;
  }
}

export class AdminPage extends Page {
  async render() {
    if (state.route==='adminAlerts') return this.alerts();
    const {keyword,visibility:filter,productId}=this.params;
    adminFrame(h`<div class="spread"><h1>商品治理</h1>
      <form id="products" class="filters-form"><input name="keyword" aria-label="商品标题" value="${keyword}" placeholder="商品标题">
        <input name="productId" value="${productId}" aria-label="商品编号" placeholder="商品编号">
        <select name="visibility" aria-label="展示状态">${opts([['','全部展示状态'],...Object.entries(visibility)],filter)}</select>
        <button>查询</button></form></div>
      <section class="mt table-wrap"><table><thead><tr><th style="width:33%">商品信息</th><th>卖家</th><th>交易状态</th>
        <th>展示状态</th><th>操作</th></tr></thead><tbody></tbody></table>
        <div id="next"></div><div id="action"></div></section>`);
    on('#products','submit',form=>go('adminProducts',values(form)));
    const next=loadPage('/admin/products',{keyword,visibility:filter,productId});
    const load=async ()=>{
      const page=await next();
      if (!this.live) return;
      const table=$('tbody');
      for (const p of page.items) {
        const row=table.insertRow();
        const restricted=p.visibility==='RESTRICTED';
        const verb=restricted?'解除限制':'治理下架';
        row.innerHTML=h`<td>${productRow({...p,seller:null})}<small>${p.productId}</small></td>
          <td>${p.seller || p.sellerId}</td><td>${sale[p.status]}</td>
          <td>${tag(visibility[p.visibility],restricted?'red':'gray')}<small>${p.reason}</small></td>
          <td><button class="compact ${restricted?'light':'outline bad'}">${verb}</button></td>`;
        click('button',()=>{
          const region=$('#action');
          region.innerHTML=h`<form class="mt"><h3>${verb} · ${p.title}</h3>
            <label class="mt">治理理由<input name="reason" required></label>
            <button>${verb}</button></form>`;
          $('input',region).focus();
          on('form','submit',async form=>{
            const reason=values(form).reason.trim();
            if (!reason) throw invalid('reason','请填写治理理由。');
            if (!await confirmBox(verb+'？',h`${p.title}<p>既有订单继续履行，卖家自主下架的决定仍会保留。</p>`,verb,true)) return;
            await api('/products/'+path(p.productId)+'/visibility','PUT',{action:restricted?'UNRESTRICT':'RESTRICT',reason});
            refresh();
          },region);
        },row);
      }
      $('#next').innerHTML=page.more?h`<button class="more outline">加载更多</button>`:table.rows.length?'':empty('没有匹配的商品');
      click('#next button',load);
    };
    await load();
  }
  async alerts() {
    const rule=this.params.rule||'';
    adminFrame(h`<div class="spread"><h1>异常交易核查</h1>
        <form id="alert-filter" class="filters-form">
          <select name="rule" aria-label="告警规则">${opts([['','全部规则'],['CANCEL_24H','短期反复取消'],['PAIR_7D','重复配对成交']],rule)}</select>
          <button>查询</button><button class="outline" type="button" id="reload">刷新</button>
        </form></div>
       <div class="list-detail mt"><section><h3>待核查告警</h3><div id="results"></div></section>
       <section id="alert">${empty('选择一条告警','告警仅供核查，不会直接扣分或退款。','shield')}</section></div>
       <section class="mt"><h3>异常付款核对</h3>
         <form id="attempt" class="row"><input class="grow" aria-label="原付款尝试号" name="id" placeholder="输入原付款尝试号" required maxlength="32">
          <button>按原号核对</button></form><div id="reply"></div></section>`);
    on('#alert-filter','submit',form=>go('adminAlerts',values(form)));
    click('#reload',refresh);
    on('#attempt','submit',async form=>{
      const result=await api('/attempts/'+path(values(form).id.trim())+'/check','POST');
      $('#reply').innerHTML=line('核对结果',{PENDING:'结果确认中',SUCCESS:'已确认到账',FAILED:'未成功'}[result.result]||'待核对');
    });
    await this.list(loadPage('/admin/alerts',{rule}),a=>h`<button class="choice full" data-id="${a.alertId}">
      <div class="spread">${a.rule==='CANCEL_24H'?'短期反复取消':'重复配对成交'}${tag(a.count+' 笔')}</div>
      <small>${a.subjectId}</small></button>`,(root,data)=>click('[data-id]',b=>{
      const alert=data.items.find(a=>a.alertId===b.dataset.id);
      $$('.choice').forEach(el=>el.classList.toggle('selected',el===b));
      const region=$('#alert');
      region.innerHTML=h`<div><h3>告警 ${alert.alertId}</h3>${line('核查对象',alert.subjectId)}
        ${line('起始时间',stamp(alert.windowStart,true))}${line('结束时间（不含）',stamp(alert.windowEnd,true))}
        ${line('命中次数',alert.count)}${alert.orders?.map(order=>line(order.orderId,stamp(order.occurredAt,true)))}${hint('请先核实相关交易，告警不能直接扣分或退款。')}</div>
        <form><label>核查理由<textarea name="reason" required></textarea></label>
          <div class="actions"><button class="outline" value="DISMISS">记录关闭理由</button><button value="TRANSFER">转为案件</button></div></form>`;
      on('form','submit',async (form,e)=>{
        const action=e.submitter.value;
        const result=await api('/admin/alerts/'+path(alert.alertId)+'/actions','POST',{action,reason:values(form).reason});
        toast(result.caseId?'已转案件 '+result.caseId:'告警已关闭');
        refresh();
      },region);
    },root),empty('暂无待核查告警','','shield'));
  }
}
