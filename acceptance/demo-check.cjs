// 初始化后只读取演示业务记录，并在最后退出本测试会话。
const {chromium}=require('playwright');
const fs=require('node:fs');
const {join}=require('node:path');
const assert=require('node:assert/strict');
const base='https://localhost:8443/';
const dest=join(process.env.CAMPUS_TEST_DIR||process.cwd(),'demo-screens');
fs.mkdirSync(dest,{recursive:true});
const problems=[];
async function capture(page,name) {
  await page.evaluate(()=>document.querySelectorAll('img').forEach(i=>i.loading='eager'));
  await page.waitForFunction(()=>!document.querySelector('#toast.visible'));
  await page.waitForFunction(()=>[...document.images].every(i=>i.complete));
  const issues=await page.evaluate(()=>({images:[...document.images].filter(i=>i.naturalWidth===0).map(i=>i.src),
    overflow:document.documentElement.scrollWidth-window.innerWidth}));
  assert.deepEqual(issues,{images:[],overflow:0});
  assert.doesNotMatch(await page.locator('body').innerText(),/undefined|NaN|\[object Object\]/);
  await page.screenshot({path:join(dest,name+'.png'),animations:'disabled'});
  console.log(name,issues);
}
async function visit(browser,account,desktop=false) {
  const page=await browser.newPage({viewport:desktop?{width:1280,height:820}:{width:360,height:760},ignoreHTTPSErrors:true});
  page.setDefaultTimeout(7500);
  page.on('pageerror',e=>problems.push(e.message));
  page.on('response',r=>{if(r.status()>=400 && !(r.status()===401&&r.url().endsWith('/me/profile')))problems.push([r.status(),r.url()])});
  await page.goto(base+'#login');
  await page.locator('[name=account]').fill(account);
  await page.locator('[name=credential]').fill(process.env.CAMPUS_DEMO_PASSWORD);
  await page.locator('[name=consent]').check();
  await page.getByRole('button',{name:'认证登录'}).click();
  await page.locator(desktop?'#products':'#search').waitFor();
  return page;
}
async function logout(page) {
  await page.goto(base+'#me');
  await page.locator('#exit').click();
  await page.locator('dialog button[value=ok]').click();
  await page.locator('#search').waitFor();
  await page.close();
}
(async()=>{
 const browser=await chromium.launch({headless:true,channel:'msedge'});
 try {
  const p=await visit(browser,'demo102');
  await p.locator('.product').nth(6).waitFor();
  assert.equal(await p.locator('.product').count(),7);
  await capture(p,'market');
  await p.locator('.product').filter({hasText:'耳机'}).click();
  await p.locator('#contact').waitFor();
  await capture(p,'product');
  await p.goto(base+'#orders');
  await p.locator('#results a').first().click();
  await p.locator('#recheck').waitFor();
  assert.match(await p.locator('body').innerText(),/已完成/);
  assert.match(await p.locator('body').innerText(),/48\.00/);
  await capture(p,'order');
  await p.goto(base+'#offers');
  await p.getByText('已成交').first().waitFor();
  await capture(p,'offers');
  await p.locator('#results a').filter({hasText:'已成交'}).click();
  await p.getByText('议价详情').first().waitFor();
  await capture(p,'offerDetail');
  await p.goto(base+'#favorites');
  await p.locator('#results section').nth(1).waitFor();
  await capture(p,'favorites');
  await logout(p);
  const d=await visit(browser,'demo103');
  await d.goto(base+'#cases');
  await d.locator('#results a').first().click();
  await d.locator('#supplement').waitFor();
  await capture(d,'case');
  await d.locator('.evidence').last().scrollIntoViewIfNeeded();
  assert.doesNotMatch(await d.locator('.evidence').allTextContents().then(a=>a.join(' ')),/T\d+:\d+:\d+Z/);
  await capture(d,'evidence');
  await d.goto(base+'#orders');
  await d.locator('#results a').first().click();
  await d.locator('#recheck').waitFor();
  await capture(d,'disputed-order');
  await logout(d);
  const seller=await visit(browser,'demo101');
  await seller.goto(base+'#myProducts');
  await seller.locator('#results section').nth(4).waitFor();
  await capture(seller,'seller-products');
  await seller.goto(base+'#profile');
  await seller.locator('#preview').waitFor();
  await capture(seller,'profile');
  await logout(seller);
  const admin=await visit(browser,'demo901',true);
  await admin.locator('tbody tr').nth(8).waitFor();
  await capture(admin,'adminProducts');
  await admin.goto(base+'#adminCases');
  await admin.locator('.choice').first().click();
  await admin.locator('#assign').waitFor();
  await capture(admin,'pending');
  await admin.goto(base+'#adminStats');
  await admin.locator('.metrics').waitFor();
  await capture(admin,'summary');
  await logout(admin);
  assert.deepEqual(problems,[]);
  console.log('验收通过，截图目录',dest);
 } finally {await browser.close()}
})();
