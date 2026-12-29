/**
 * 本地演示环境的真实页面验证。会创建商品、订单、案件等独立测试记录。
 * 需安装 Node 20+、Playwright、Edge。口令由启动者从环境变量注入。
 */
const {chromium} = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {join} = require('node:path');
const base = process.env.CAMPUS_TEST_URL || 'https://localhost:8443/';
const password = process.env.CAMPUS_DEMO_PASSWORD;
if (!password) throw Error('请指定 CAMPUS_DEMO_PASSWORD');
if (!['localhost','127.0.0.1','[::1]'].includes(new URL(base).hostname)) throw Error('仅在本地测试');
const run = Date.now().toString(36);
const dest = join(process.env.CAMPUS_TEST_DIR||process.cwd(), 'ui-'+run);
fs.mkdirSync(dest,{recursive:true});
const put = (page,name,value) => page.locator('[name="'+name+'"]').fill(value);
const btn = (page,name) => page.getByRole('button',{name,exact:true}).click();
const link = (page,name) => page.getByRole('link',{name,exact:true}).click();
const agree = page => page.locator('dialog button[value="ok"]').click();
const check = (page,expected) => page.getByText(expected,{exact:false}).first().waitFor();
let browser, seller,buyer,admin,photo;
const errors=[];
async function capture(page,name) {
  await page.waitForTimeout(150);
  await page.locator('#toast.visible').waitFor({state:'hidden'});
  const width = await page.evaluate(()=>[document.documentElement.scrollWidth,window.innerWidth]);
  assert.equal(width[0],width[1],name+' 存在横向溢出');
  await page.screenshot({path:join(dest,name+'.png'),fullPage:false});
}
async function start(account, nickname, desktop=false) {
  const page=await browser.newPage({viewport:desktop?{width:1280,height:820}:{width:360,height:760},ignoreHTTPSErrors:true});
  page.on('pageerror',err=>{errors.push(err.message); console.error('pageerror',err.message);});
  page.on('response',async r=>{
    if (r.status()>=400 && !(r.status()===401&&r.url().endsWith('/me/profile'))) {
      errors.push(r.status()+' '+new URL(r.url()).pathname);
      console.error('接口非成功响应',r.status(),new URL(r.url()).pathname,(await r.json().catch(()=>({}))).message);
    }
  });
  page.setDefaultTimeout(6500);
  await page.goto(base+'#login');
  await page.locator('[name=account]').waitFor();
  if (!photo) {
    await capture(page,'login');
    // 本次发布使用页面上的本地标志截图作为自动化测试图片。
    photo={name:'campus.png',mimeType:'image/png',buffer:await page.locator('.campus-banner').screenshot()};
  }
  await put(page,'account',account);
  await put(page,'nickname',nickname);
  await put(page,'credential',password);
  await page.locator('[name=consent]').check();
  await btn(page,'认证登录');
  try {await page.locator(desktop?'#products':'#search').waitFor()} catch(e) {console.error((await page.locator('body').innerText()).slice(-220));throw e}
  console.log('登录成功',account);
  return page;
}
async function publish(title) {
  await seller.goto(base+'#listing');
  await seller.locator('input[type=file]').setInputFiles([photo,photo]);
  await seller.locator('.pictures figure').nth(1).waitFor();
  await put(seller,'title',title);
  await seller.locator('[name=parentId]').selectOption({index:1});
  await seller.locator('[name=categoryId]').selectOption({index:1});
  await put(seller,'priceFen','60.001');
  await put(seller,'deliveryArea','图书馆南门');
  await put(seller,'conditionDescription','封面有折痕，内页无笔记。');
  await btn(seller,'确认发布');
  await check(seller,'最多保留两位小数');
  await capture(seller,'field-validation');
  await put(seller,'priceFen','60.00');
  await btn(seller,'确认发布');
  await agree(seller);
  await check(seller,title);
  await capture(seller,'myProducts');
  console.log('完成实物图上传、金额校验与发布',title);
}
async function find(title) {
  await buyer.goto(base+'#market');
  await put(buyer,'keyword',title);
  await btn(buyer,'搜索');
  await check(buyer,title);
  await capture(buyer,'market');
  await buyer.locator('.product').filter({hasText:title}).first().click();
  await buyer.locator('#buy').waitFor();
  await capture(buyer,'product');
}
async function pay() {
  await buyer.locator('#pay').click();
  await agree(buyer);
  await buyer.waitForTimeout(850);
  if (await buyer.locator('dialog[open]').count()) await agree(buyer);
  await buyer.waitForTimeout(500);
  if (await buyer.locator('#check').count()) await buyer.locator('#check').click();
  await check(buyer,'预约面交');
  await capture(buyer,'paid');
  console.log('已进入待交付');
}
async function alternate() {
    const title='测试册 · '+run;
  await publish(title);
  await find(title);
  const details=buyer.url();
  const guest=await browser.newPage({viewport:{width:360,height:760},ignoreHTTPSErrors:true});
  guest.setDefaultTimeout(5000);
  await guest.goto(details);
  await btn(guest,'收藏');
  await check(guest,'登录后即可收藏');
  await btn(guest,'继续浏览');
  await guest.goto(base+'#adminProducts');
  await check(guest,'认证登录');
  console.log('访客详情、收藏拦截和管理入口鉴权通过');
  await buyer.locator('#favorite').click();
  await check(buyer,'已收藏');
  await seller.locator('section').filter({hasText:title}).getByText('下架',{exact:true}).click();
  await agree(seller);
  await seller.locator('section').filter({hasText:title}).getByText('重新上架').waitFor();
  await buyer.goto(base+'#favorites');
  const row=buyer.locator('section').filter({hasText:title});
  await row.getByText('已下架').first().waitFor();
  await row.locator('button').click();
  await row.waitFor({state:'detached'});
  await seller.locator('section').filter({hasText:title}).getByText('编辑').click();
  await seller.locator('input[name=title]').waitFor();
  await put(seller,'priceFen','51.66');
  await btn(seller,'保存修改');
  await agree(seller);
  const item=seller.locator('section').filter({hasText:title});
  await item.getByText('重新上架').click();
  await agree(seller);
  await item.getByText('下架',{exact:true}).waitFor();
  await buyer.goto(details);
  await check(buyer,'¥51.66');
  console.log('失效收藏、下架、改价、恢复均通过');
  await buyer.locator('#buy').click();
  await agree(buyer);
  await btn(buyer,'取消订单');
  await agree(buyer);
  await check(buyer,'买家主动取消');
  await buyer.goto(base+'#inbox?side=notice');
  await buyer.locator('[data-read]').first().waitFor();
  await buyer.locator('[data-kind=ORDER]').first().click();
  await check(buyer,'已取消');
  console.log('主动取消、提醒和跳转通过');
  await admin.goto(base+'#adminStats');
  await check(admin,'按建单分类统计');
  await capture(admin,'stats');
  await admin.goto(base+'#adminProducts');
  await put(admin,'keyword',run);
  await btn(admin,'查询');
  await check(admin,title);
  await capture(admin,'products');
  const adminItem=admin.locator('tr').filter({hasText:title});
  await adminItem.locator('button').click();
  await put(admin,'reason','核对描述');
  await admin.locator('#action button').click();
  await agree(admin);
  await adminItem.getByText('解除限制').waitFor();
  await adminItem.locator('button').click();
  await put(admin,'reason','已完成核对');
  await admin.locator('#action button').click();
  await agree(admin);
  await adminItem.getByRole('button',{name:'治理下架'}).waitFor();
  console.log('管理员查看统计、治理下架与恢复通过');
}
async function test() {
  browser=await chromium.launch({channel:'msedge',headless:true});
  const more = process.argv.includes('--alternate');
  seller=await start(more?'demo137':'demo135','郁同学');
  buyer=await start(more?'demo138':'demo136','许同学');
  admin=await start('demo902','管理员乙',true);
  await buyer.goto(base+'#profile');
  await put(buyer,'nickname','许同学');
  await buyer.locator('[name=campus]').selectOption('西区');
  await buyer.locator('#preview').getByText('西区').waitFor();
  await btn(buyer,'保存资料');
  await check(buyer,'我的收藏');
  await capture(buyer,'profile');
  if (more) {await alternate();assert.deepEqual(errors,[]);console.log('截图目录',dest);return;}
  const title='课程用书 · '+run;
  await publish(title);
  await find(title);
  await buyer.locator('#favorite').click();
  await check(buyer,'已收藏');
  await buyer.locator('#contact').click();
  await put(buyer,'body','有划线吗？');
  await btn(buyer,'发送');
  await check(buyer,'有划线吗？');
  await buyer.locator('#show-quote').click();
  await put(buyer,'amountFen','45');
  await btn(buyer,'提交报价');
  await agree(buyer);
  await check(buyer,'等待对方回应');
  await capture(buyer,'quote');
  await seller.goto(base+'#inbox');
  await check(seller,'有划线吗？');
  await seller.goto(base+'#offers?side=received');
  await seller.locator('#results .card').filter({hasText:title}).first().click();
  await btn(seller,'还价');
  await put(seller,'amountFen','48');
  await btn(seller,'提交还价');
  await agree(seller);
  await check(seller,'等待对方回应');
  await buyer.reload();
  await btn(buyer,'接受本轮');
  await capture(buyer,'confirm');
  await agree(buyer);
  await check(buyer,'模拟支付 ¥48.00');
  const order=buyer.url();
  await capture(buyer,'order');
  console.log('完成收藏、会话、45/48 元议价及建单',order.split('#')[1]);
  await pay();
  await buyer.locator('summary').filter({hasText:'预约面交'}).click();
  const tomorrow=new Date(Date.now()+32*3600000).toISOString().slice(0,10);
  await put(buyer,'scheduledAt',tomorrow+'T17:30');
  await buyer.locator('[name=venue]').selectOption({index:1});
  await btn(buyer,'提交提议');
  await check(buyer,'撤回提议');
  await seller.goto(order);
  await btn(seller,'确认安排');
  await agree(seller);
  await check(seller,'已确认');
  await btn(seller,'登记已交付');
  await agree(seller);
  await check(seller,'卖家已登记');
  await buyer.reload();
  await btn(buyer,'确认收货');
  await agree(buyer);
  await link(buyer,'评价卖家');
  await btn(buyer,'5星');
  await put(buyer,'body','交易顺利');
  await capture(buyer,'review');
  await btn(buyer,'提交评价');
  await check(buyer,'交易顺利');
  await buyer.goto(base+'#stats');
  await check(buyer,'取消来源');
  await capture(buyer,'stats');
  console.log('完成预约、交付、收货、评价和个人统计');
  const other='练习册 · '+run;
  await publish(other);
  await find(other);
  await buyer.locator('#buy').click();
  await agree(buyer);
  await pay();
  const disputed=buyer.url();
  await link(buyer,'申请纠纷');
  await put(buyer,'reason','实物缺页，申请退货退款');
  await buyer.locator('input[type=file]').setInputFiles(photo);
  await buyer.locator('.pictures figure').waitFor();
  await btn(buyer,'确认提交');
  await check(buyer,'案件进度');
  const caseId=new URLSearchParams(buyer.url().split('?')[1]).get('id');
  await capture(buyer,'dispute');
  await seller.goto(disputed);
  await link(seller,'查看案件与补证');
  await put(seller,'statement','双方已经当面退还商品。');
  await btn(seller,'提交答辩或补证');
  await check(seller,'双方已经当面退还商品。');
  await admin.goto(base+'#adminCases');
  await admin.locator('.choice').filter({hasText:caseId}).click();
  const adminId=await admin.evaluate(async ()=>(await (await fetch('/api/v1/me/profile')).json()).data.userId);
  await admin.locator('[name=handlerId]').selectOption(adminId);
  await btn(admin,'分派');
  await admin.waitForURL(/scope=assigned/);
  await admin.locator('.choice').filter({hasText:caseId}).click();
  await check(admin,'双方已经当面退还商品。');
  await admin.locator('[name=decision]').selectOption('CANCEL_REFUND');
  await put(admin,'reason','已双方核实退还实物');
  await capture(admin,'desk');
  await btn(admin,'核对并提交裁决');
  await agree(admin);
  await check(admin,'退款号');
  if (await admin.locator('#refund').count()) await admin.locator('#refund').click();
  await buyer.goto(disputed);
  for(let i=0;i<12 && !await buyer.getByText('已按裁决取消').count();i++){await buyer.waitForTimeout(1600);await buyer.reload();await buyer.locator('#recheck').waitFor()}
  await check(buyer,'已按裁决取消');
  await admin.goto(base+'#adminStats');
  await check(admin,'按建单分类统计');
  await capture(admin,'adminStats');
  await admin.goto(base+'#adminProducts');
  await put(admin,'keyword',run);
  await btn(admin,'查询');
  await check(admin,other);
  await capture(admin,'adminProducts');
  await admin.goto(base+'#adminAlerts');
  await check(admin,'异常付款核对');
  await capture(admin,'adminAlerts');
  assert.deepEqual(errors,[]);
  console.log('完成纠纷、补证、后台分派、裁决退款和管理端核验',caseId);
  console.log('截图目录',dest);
}
test().catch(async err=>{
  for(const [n,page] of Object.entries({buyer,seller,admin}))if(page) {
    console.error(n,page.url().split('#')[1],(await page.locator('body').innerText()).slice(-200));
    await page.screenshot({path:join(dest,'error-'+n+'.png')});
  }
  console.error(err.stack);
  process.exitCode=1;
}).finally(()=>browser?.close());
