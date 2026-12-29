import { $, $$, api, asQuery, h, click, on, Page, state, path, toast, go, icon, empty, opts, tag, mock, credit, avatar,
  price, money, photo, imgUrl, firstPhoto, confirmBox, hint, tabs, route, authorize, upload, campuses, amount, values, invalid, id, loadPage } from './ui.js';
import {OrderPage} from './orders.js';

export const categories = async parentId => (await api('/categories','GET',{parentId})).items.map(c => [c.categoryId,c.name]);
export const sale = {AVAILABLE:'在售',RESERVED:'占用中',SOLD:'已售',REPOST_REQUIRED:'待重新发布'};
export const visibility = {PUBLIC:'正常',HIDDEN:'自主下架',RESTRICTED:'治理下架'};
const sorting = [['latest','最新发布'],['price','价格升序'],['priceDesc','价格降序']];
const labels = {categoryId:'全部分类',campus:'校区',range:'价格区间',sort:'排序'};
export const productRow = (p,extra = '') => h`<div class="row">
  ${photo(firstPhoto(p))}
  <div class="grow"><h3>${p.title}</h3>
  <small>${[p.campus,p.seller].filter(Boolean).join(' · ')}</small>
  ${price(p.agreedFen ?? p.priceFen)}</div>${extra}</div>`;
const card = p => h`<a class="product" href="${route('product',{id:p.productId})}">
  ${photo(firstPhoto(p),'cover',p.title)}
  <h3 class="clip">${p.title}</h3>
  <div class="spread">${price(p.priceFen)}<span>${p.campus}</span></div>
  <div class="spread"><span class="clip">${p.seller}</span><span>信用 ${p.score}</span></div>
  <div class="footnote">${p.count ? h`${p.count} 条评价${p.count < 3 && ' · 样本较少'}` : '暂无评价'}</div>
</a>`;

export class CatalogPage extends Page {
  pageNumber = 1;
  search(q) {
    this.pageNumber = 1;
    return loadPage('/products',q);
  }
  async toggleFavorite(productId) {
    const next = !this.current.favorite;
    const response = await api('/me/favorites/' + path(productId),'PUT',{keep:next});
    this.current.favorite = response.favorite;
    return response.favorite;
  }
  async render() {
    if (state.route === 'product') return this.detail();
    if (state.route === 'favorites') return this.favorites();
    const q = this.params;
    const active = {campus:q.campus,sort:sorting.find(s => s[0] === q.sort)?.[1] || sorting[0][1],
      categoryId:q.categoryLabel, range:q.minPriceFen || q.maxPriceFen ? '已选价格' : ''};
    this.show('校园集市',h`<div class="searchbox">
      <form id="search">${icon('search')}<input type="search" aria-label="搜索商品" name="keyword" value="${q.keyword}" placeholder="搜索商品、课程、版次或型号" maxlength="128"><button class="ghost">搜索</button></form>
      <div class="filters">${Object.entries(labels).map(([key,label]) =>
        h`<button class="${active[key] && 'active'}" data-filter="${key}"><span>${active[key]||label}</span>${icon('down',14)}</button>`)}</div>
      <div id="filter-form"></div>
      </div><div id="results" class="products"></div>`,
    {layout:'market',left:mock,plain:true,active:'market',right:state.user ? h`<a class="clip" href="#me">${state.user.nickname}</a>` : h`<a href="#login">认证登录</a>`});
    on('#search','submit',form => go('market',{...q,keyword:values(form).keyword.trim()}));
    click('[data-filter]',b => this.filter(b.dataset.filter));
    const {keyword,categoryId,campus,minPriceFen,maxPriceFen,sort} = q;
    const list = this.search({keyword,categoryId,campus,minPriceFen,maxPriceFen,sort});
    await this.list(list,card,(_,data) => {this.pageNumber = data.page},
      empty('没有找到匹配商品',h`放宽筛选条件试试，或<a href="#market">清除筛选</a>。`,'search'));
  }
  async filter(key) {
    const formBox = $('#filter-form'), q = this.params;
    const apply = data => go('market',{...q,...data,keyword:$('#search').elements.keyword.value.trim()});
    if (formBox.dataset.active === key) {
      formBox.replaceChildren();
      formBox.dataset.active = '';
      return;
    }
    formBox.dataset.active = key;
    let controls;
    if (key === 'categoryId') {
      const parents = await categories();
      const parent = q.parentId || q.categoryId;
      const children = parent ? await categories(parent) : [];
      controls = h`<div class="fields"><label>一级分类<select name="parentId">${opts([['','全部分类'],...parents],parent)}</select></label>
        <label>二级分类<select name="categoryId">${opts([['','全部子类'],...children],q.categoryId)}</select></label></div>`;
    } else if (key === 'range') {
      controls = h`<div class="fields">${['minPriceFen','maxPriceFen'].map((field,i) =>
        h`<label>${i?'最高价':'最低价'}（元）<input name="${field}" inputmode="decimal" placeholder="不限" value="${q[field] ? (Number(q[field])/100).toFixed(2) : ''}"></label>`)}</div>`;
    } else {
      controls = h`<label>${labels[key]}<select name="${key}">${opts(key === 'campus' ? [['','所有校区'],...campuses] : sorting,q[key])}</select></label>`;
    }
    if (!this.live || formBox.dataset.active !== key) return;
    formBox.innerHTML = h`<form>${controls}<div class="actions"><a href="#market" class="btn outline">清除全部</a><button>应用筛选</button></div></form>`;
    on('[name=parentId]','change',async select => {
      const parent = select.value;
      const children = parent ? await categories(parent) : [];
      if (parent === select.value) select.form.elements.categoryId.innerHTML = opts([['','全部子类'],...children]).join('');
    },formBox);
    on('form','submit',form => {
      const f = values(form);
      if (key === 'range') {
        for (const field of Object.keys(f)) if (f[field]) f[field] = amount(f[field],field,true);
        if (f.minPriceFen !== '' && f.maxPriceFen !== '' && f.minPriceFen > f.maxPriceFen)
          throw invalid('maxPriceFen','最高价应不低于最低价');
      }
      if (key === 'categoryId') {
        const chosen = f.categoryId ? form.elements.categoryId : form.elements.parentId;
        f.categoryId = f.categoryId || f.parentId;
        f.categoryLabel = chosen.value && chosen.selectedOptions[0].text;
      }
      apply(f);
    },formBox);
  }
  async detail() {
    const productId = this.params.id;
    const p = this.current = await api('/products/' + path(productId));
    const owner = state.user?.userId === p.sellerId;
    if (!this.live) return;
    const favoriteMark = () => h`${icon('heart',22,p.favorite)}${p.favorite?'已收藏':'收藏'}`;
    this.show('商品详情',h`<div class="stack">
      <div class="gallery" aria-label="滑动查看实物图">${p.imageIds.map((img,index) =>
        h`<a href="${imgUrl(img)}" target="_blank" rel="noopener">${photo(img,'photo',p.title)}<b>${index+1} / ${p.imageIds.length}</b></a>`)}</div>
      <section><div class="row detail-price">${price(p.priceFen)}${mock}<div class="push">${tag('在售')}</div></div>
        <h2 class="mt">${p.title}</h2><p class="wrap">${p.conditionDescription}</p>
        <small class="mt">${icon('pin',16)} ${p.campus} · 建议在${p.deliveryArea}面交</small></section>
      <a class="card" href="${route('credit',{id:p.sellerId})}"><div class="row gold-avatar">${avatar(p.seller)}
        <div class="grow"><b>${p.seller}</b>${p.sellerCampus && h`<small>${p.sellerCampus}</small>`}${credit(p)}</div>${icon('next',16)}</div></a>
      </div>`,{
      right:!owner && h`<button class="ghost" id="report">举报</button>`,
      bar:owner ? h`<a class="btn" href="#myProducts">管理我的商品</a>` :
        h`<button class="ghost" id="favorite">${favoriteMark()}</button><button class="light" id="contact">联系卖家</button><button id="buy">按标价购买</button>`
    });
    click('#favorite', async b => {
      if (!await authorize('登录后即可收藏')) return;
      await this.toggleFavorite(productId);
      b.innerHTML = favoriteMark();
    });
    click('#report',async () => {
      if (await authorize()) go('report',{type:'PRODUCT',id:productId});
    });
    click('#contact',async () => {
      if (!await authorize('登录后即可联系卖家')) return;
      const chat = await api('/conversations','POST',{productId});
      go('chat',{id:chat.conversationId});
    });
    click('#buy',async () => {
      if (!await authorize('登录后即可下单')) return;
      if (!await confirmBox('确认按标价购买？',h`<b>${p.title}</b><p>${p.conditionDescription}</p><p>${p.campus} · ${p.deliveryArea}</p>
        <p>${mock} ${price(p.priceFen)}</p>建单后商品由你占用，请在截止前付款。`,'确认下单')) return;
      await new OrderPage().placeOrder({productId,priceVersion:p.priceVersion});
    });
  }
  async favorites() {
    this.show('我的收藏',h`<div id="results" class="stack"></div>`,{right:mock,active:'me'});
    await this.list(loadPage('/me/favorites'),p => h`<section>
      <a class="text" href="${p.available ? route('product',{id:p.productId}) : '#favorites'}" data-reason="${!p.available && p.reason}">
        ${productRow(p,p.available?tag('在售'):tag(p.reason||'失效','gray'))}</a>
      <div class="spread mt"><small>${p.available ? '可进入详情购买' : p.reason || '商品已失效'}</small>
        <button class="compact outline" data-remove="${p.productId}">取消收藏</button></div></section>`, root => {
      click('[data-reason]',(a,e) => {if (a.dataset.reason) {e.preventDefault();toast(a.dataset.reason)}},root);
      click('[data-remove]',async b => {
        await api('/me/favorites/' + path(b.dataset.remove),'PUT',{keep:false});
        await this.favorites();
      },root);
    },empty('还没有收藏','在商品详情点收藏，即可留在这里。','heart'));
  }
}

// 只在当前编辑会话保存引用；封面顺序随 imageIds 提交。
export function pictures(form, purpose, initial = []) {
  const refs = [...initial], root = $('.pictures',form), listing = purpose === 'LISTING';
  function render() {
    root.innerHTML = h`${refs.map((img,i) => h`<figure>
      <a href="${imgUrl(img)}" target="_blank" rel="noopener" data-image="${i}" title="${listing?'设为封面':'查看原图'}">${photo(img)}</a>
      ${listing && i===0 && h`<span class="cover-label">封面</span>`}
      <button type="button" data-remove="${i}" aria-label="移除第${i+1}张图片">${icon('close',15)}</button>
      </figure>`)}
      ${(!listing || refs.length < 6) && h`<label class="upload">${icon('listing')}添加图片
        <input type="file" accept="image/jpeg,image/png" name="imageIds" multiple></label>`}`;
    if (listing) click('[data-image]', (a,e) => {
      e.preventDefault();
      refs.unshift(...refs.splice(+a.dataset.image,1));
      render();
    },root);
    click('[data-remove]',b => {refs.splice(+b.dataset.remove,1);render()},root);
    on('input','change',async input => {
      if (listing && refs.length + input.files.length > 6) {input.value=''; throw invalid('imageIds','最多上传 6 张图片')}
      form.dataset.uploading='true';
      root.inert = true;
      root.style.opacity = '.6';
      try {
        for (const file of [...input.files]) refs.push(await upload(file,purpose));
      } finally {
        root.inert = false;
        root.style.opacity = '';
        delete form.dataset.uploading;
        render();
      }
    },root);
  }
  render();
  return refs;
}
export class ListingPage extends Page {
  draftId = id();
  async submitListing(draft) {
    if (this.params.id) {
      return api('/products/'+path(this.params.id),'PATCH',{...draft,priceVersion:this.original.priceVersion,
        ...(this.original.status === 'REPOST_REQUIRED' ? {repost:true} : {})});
    }
    return api('/products','POST',draft);
  }
  async render() {
    if (state.route === 'myProducts') return this.mine();
    const editing = !!this.params.id;
    const p = this.original = editing ? (await api('/me/products','GET',{productId:this.params.id})).items[0] : {};
    if (!p) throw new Error('无法读取这件商品');
    const repost = p.status === 'REPOST_REQUIRED';
    const parents = await categories();
    let children = [], parent = '';
    if (editing) {
      for (const [key] of parents) {
        children = await categories(key);
        if (children.some(([child]) => child===p.categoryId)) {parent = key; break;}
      }
    }
    if (!this.live) return;
    const label = repost ? '核实并重发' : editing ? '保存修改' : '确认发布';
    this.show(repost ? '核实并重发' : editing?'编辑商品':'发布商品', h`<form id="listing" class="card">
      <fieldset><legend>实物图</legend><div class="pictures"></div><small>1～6 张 JPG、PNG，每张不超过 5 MB。点图片设为封面。</small></fieldset>
      <label>标题<input maxlength="128" name="title" placeholder="如教材名称、课程、版次或型号" value="${p.title}" required></label>
      <div class="fields mt"><label>一级分类<select name="parentId" required>${opts([['','请选择'],...parents],parent)}</select></label>
        <label>二级分类<select name="categoryId" required>${opts([['','请选择'],...children],p.categoryId)}</select></label></div>
      <label>标价（元） ${mock}<input inputmode="decimal" name="priceFen" placeholder="0.01～99999.99" value="${p.priceFen ? (p.priceFen/100).toFixed(2) : ''}" required></label>
      <label>所在校区<select name="campus">${opts(campuses,p.campus || state.user.campus)}</select></label>
      <label>建议交付区域<input name="deliveryArea" placeholder="如图书馆附近" value="${p.deliveryArea}" maxlength="128" required></label>
      <label>成色与瑕疵<textarea name="conditionDescription" placeholder="说明已有磨损、缺件或使用痕迹" required>${p.conditionDescription}</textarea></label>
      ${repost && h`<label class="row"><input name="checked" type="checkbox" required>我已重新核实实物状态、图片和价格</label>`}
      </form>`,{bar:h`<button form="listing">${label}</button>`});
    const form = $('#listing');
    const imageIds = pictures(form,'LISTING',p.imageIds);
    on('[name=parentId]','change',async select => {
      const parentId = select.value;
      form.elements.categoryId.innerHTML = '<option value="">请选择</option>';
      const children = parentId ? await categories(parentId) : [];
      if (select.value===parentId) form.elements.categoryId.innerHTML = opts([['','请选择'],...children]).join('');
    });
    on('#listing','submit',async form => {
      if (form.dataset.uploading) return toast('图片上传中，请稍候');
      const {title,categoryId,conditionDescription,campus,deliveryArea,priceFen} = values(form);
      const cost = amount(priceFen);
      if (!imageIds.length) throw invalid('imageIds','请至少上传一张实物图。');
      const draft = {title:title.trim(), categoryId, conditionDescription:conditionDescription.trim(), campus,
        deliveryArea:deliveryArea.trim(),priceFen:cost,imageIds};
      if (!await confirmBox(label+'？',h`<b>${title}</b><p>${mock} ${price(cost)}</p>
        ${editing && cost !== p.priceFen && '改价会使原有报价失效。'}`,label)) return;
      await this.submitListing(draft);
      toast(editing?'商品已更新':'商品已发布');
      go('myProducts',{},true);
    });
  }
  async mine() {
    const {side='all'} = this.params;
    this.show('我发布的',h`${tabs('myProducts',[['all','全部'],['AVAILABLE','在售'],['RESERVED','占用中'],['hidden','已下架'],['SOLD','已售']],side)}
      <div class="stack" id="results"></div>`,{right:h`<a href="#listing">发布商品</a>`,left:mock,active:'me'});
    const next = loadPage('/me/products',side==='all' ? {} : side==='hidden' ? {visibility:'UNLISTED'} : {status:side,visibility:side==='AVAILABLE'?'PUBLIC':undefined});
    await this.list(next,p => {
      const hidden = p.visibility !== 'PUBLIC';
      if ((side==='hidden' && !hidden) || (side==='AVAILABLE' && hidden)) return '';
      const restricted = p.visibility === 'RESTRICTED';
      return h`<section>${productRow(p)}
        <div class="row mt">${tag(sale[p.status],p.status==='AVAILABLE'?'':'gray')}${hidden && tag(visibility[p.visibility],'gold')} ${mock}</div>
        ${restricted && hint('治理限制解除前不能恢复展示，已有订单可继续履行。')}
        ${p.status === 'RESERVED' && h`<small>订单占用中，不可改价或重新上架。</small>`}
        <div class="actions">
          ${p.status==='REPOST_REQUIRED' && !restricted && h`<a class="btn" href="${route('listing',{id:p.productId})}">核实后重发</a>`}
          ${p.status==='RESERVED' && h`<a class="btn compact light" href="${p.orderId ? route('order',{id:p.orderId}) : '#orders?side=sell'}">查看订单</a>`}
          ${p.editable && p.status!=='REPOST_REQUIRED' && h`<a class="btn compact outline" href="${route('listing',{id:p.productId})}">编辑</a>`}
          ${!restricted && (p.status==='AVAILABLE' || (p.status==='RESERVED' && !hidden)) &&
            h`<button class="compact ${hidden?'light':'outline'}" data-id="${p.productId}" data-title="${p.title}" data-action="${hidden?'RESTORE':'HIDE'}">${hidden?'重新上架':'下架'}</button>`}
        </div></section>`;
    },root => click('[data-action]',async b => {
      const {id,title,action} = b.dataset, hide = action === 'HIDE';
      if (!await confirmBox(hide?'确认下架这件商品？':'确认重新上架？',h`<b>${title}</b>
        <p>${hide?'下架后退出公开检索，已有订单继续履行。':'恢复公开展示，接受新交易。'}</p>`,hide?'确认下架':'重新上架',hide)) return;
      await api('/products/'+path(id)+'/visibility','PUT',{action,reason:hide?'卖家自主下架':'卖家恢复展示'});
      await this.mine();
    },root),empty('暂无相关商品',h`<a href="#listing">发布一件闲置</a>`));
    if (this.live && !$('#results section, #results button')) $('#results').innerHTML=empty('暂无相关商品');
  }
}
