"""R05-R09 跨模块验收。只连可写、可重建的独立测试库和该库专用模拟支付实例。

执行时请暂停其他付款脚本。测试数据只修改本次建单的付款截止点、快照故障夹具和统计时间。
模拟端模式和临时时间、故障夹具及统计时间均在 finally 中恢复。不得在生产数据运行。
"""
import contextlib
import datetime as dt
import hashlib
import hmac
import json
import os
import re
import secrets
import ssl
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from client import Client, ApiError, product, sql

PAY_DIR = Path(os.environ["CAMPUS_PAYMENT_DIR"])
KEY = os.environ["CAMPUS_SERVICE_KEY"]
PAY = os.getenv("CAMPUS_PAYMENT_URL", "https://localhost:9443")
CALLBACK = os.getenv("CAMPUS_CALLBACK_URL", "https://localhost:8443/api/v1/callbacks/payments")
UTC8 = dt.timezone(dt.timedelta(hours=8))


def log(case, **values):
    print(json.dumps({"case": case, "time": dt.datetime.now(UTC8).isoformat(), **values},
                     ensure_ascii=False, default=str), flush=True)


def key():
    return 'Q' + secrets.token_hex(12)


def row(query):
    rows = sql(query)
    assert len(rows) == 1, (query, rows)
    return rows[0]


def fails(codes, fn):
    try:
        response = fn()
    except ApiError as exc:
        assert exc.code in codes, (exc.code, codes)
        return exc.code
    raise AssertionError(f"预期 {codes}，却成功 {response}")


def mpost(user, path, **body):
    return user.post(path, body)


def place(buyer, pid, req=None, version=1):
    req = req or key()
    return buyer.post('/orders', {'productId': pid, 'priceVersion': version, 'requestKey': req}, key=req)


def attempt(buyer, oid, req=None):
    req = req or key()
    return buyer.post(f'/orders/{oid}/attempts', {'requestKey': req}, key=req)


def detail(user, oid):
    return user.get('/orders/' + oid)


def quote(buyer, pid, amount=4500):
    return mpost(buyer, '/offers', productId=pid, amountFen=amount, priceVersion=1)['offerId']


def accept(user, offer, number, req=None):
    req = req or key()
    return user.post(f'/offers/{offer}/accept', {'roundNo': number, 'requestKey': req}, key=req)


def parallel(functions):
    barrier = threading.Barrier(len(functions))

    def run(item):
        req, fn = item
        barrier.wait(timeout=30)
        try:
            return req, fn(req)['orderId']
        except ApiError as exc:
            return req, exc.code

    with ThreadPoolExecutor(max_workers=len(functions)) as pool:
        return dict(pool.map(run, [(key(), f) for f in functions]))


def assert_unique(pid, oid):
    r = row(f"SELECT COUNT(*) AS orders, COUNT(s.order_id) AS snapshots, "
            f"COUNT(o.occupied_product_id) AS occupied, MAX(o.order_id) AS oid "
            f"FROM trade_order o LEFT JOIN order_snapshot s ON o.order_id=s.order_id WHERE o.product_id='{pid}'")
    assert r['oid'] == oid and all(int(r[x]) == 1 for x in ('orders','snapshots','occupied')), r


def rollback_fixture(seller, pid, submit, case, offer=None):
    """把本次专用商品的图片短暂移到另一测试商品。让快照校验在插入订单后失败。"""
    spare = product(seller)
    image_count = row("SELECT COUNT(*) AS n FROM product_image "
                      f"WHERE product_id IN ('{pid}','{spare}')")['n']
    assert int(image_count) <= 6
    offset = int(row(f"SELECT MAX(position_no) AS n FROM product_image WHERE product_id='{spare}'")['n'])
    sql(f"UPDATE product_image SET product_id='{spare}',position_no=position_no+{offset} WHERE product_id='{pid}'")
    req = key()
    try:
        failure = fails({'CONFLICT'}, lambda: submit(req))
        assert row(f"SELECT sale_status FROM product WHERE product_id='{pid}'")['sale_status'] == 'AVAILABLE'
        assert not sql(f"SELECT order_id FROM trade_order WHERE product_id='{pid}'")
        assert not sql(f"SELECT order_id FROM order_snapshot WHERE product_id='{pid}'")
        if offer:
            assert row(f"SELECT status FROM bargain_offer WHERE offer_id='{offer}'")['status'] == 'OPEN'
    finally:
        sql(f"UPDATE product_image SET product_id='{pid}',position_no=position_no-{offset} "
            f"WHERE product_id='{spare}' AND position_no>{offset}")
    oid = submit(req)['orderId']
    assert_unique(pid, oid)
    log(case + '-rollback', request=req, product=pid, snapshotFailure=failure, retriedOrder=oid)
    return oid


def t02(seller, buyer):
    pid = product(seller)
    offer = quote(buyer, pid)
    r = mpost(seller, f'/offers/{offer}/responses', action='COUNTER', roundNo=1, amountFen=4800)
    assert r['roundNo'] == 2
    submit = lambda req: accept(buyer, offer, 2, req)
    oid = rollback_fixture(seller, pid, submit, 'T02', offer)
    assert submit(key())['orderId'] == oid
    view = detail(buyer, oid)
    assert (view['listedFen'], view['agreedFen'], view['roundNo']) == (6000, 4800, 2)
    assert view['imageRefs'] and view['status'] == 'PENDING_PAYMENT'
    assert_unique(pid, oid)
    log('T02', offer=offer, order=oid, listed=view['listedFen'], agreed=view['agreedFen'])
    return oid


def t03(seller, users):
    assert len(users) == len({u.id for u in users}) == 20
    pid = product(seller)
    rollback_fixture(seller, pid, lambda req: place(users[0], pid, req), 'T03')
    for i in range(3):
        pid = product(seller)
        results = parallel([lambda req, u=u: place(u, pid, req) for u in users])
        log('T03', run=i + 1, product=pid, requests=results)
        winners = [x for x in results.values() if x.startswith('O')]
        assert len(winners) == 1 and list(results.values()).count('RESERVED') == 19
        assert_unique(pid, winners[0])


def t11(seller, buyer, other):
    pid = product(seller)
    offer = quote(buyer, pid)
    seller.patch(f'/products/{pid}', {'priceVersion': 1, 'priceFen': 5600})
    code = fails({'STALE_VERSION', 'CONFLICT'}, lambda: accept(seller, offer, 1))
    assert not sql(f"SELECT order_id FROM trade_order WHERE product_id='{pid}'")
    log('T11-price', product=pid, result=code)
    for i in range(3):
        pid = product(seller)
        offer = quote(buyer, pid)
        results = parallel([lambda req: place(other, pid, req), lambda req: accept(seller, offer, 1, req)])
        winners = [x for x in results.values() if x.startswith('O')]
        assert len(winners) == 1 and set(results.values()) - set(winners) <= {'RESERVED', 'CONFLICT'}
        assert_unique(pid, winners[0])
        chosen = row(f"SELECT IF(offer_id IS NULL, 'DIRECT', offer_id) AS source, agreed_fen FROM trade_order WHERE product_id='{pid}'")
        state = row(f"SELECT status FROM bargain_offer WHERE offer_id='{offer}'")['status']
        assert ((chosen['source'], int(chosen['agreed_fen']), state)
                in [('DIRECT', 6000, 'INVALIDATED'), (offer, 4500, 'ACCEPTED')])
        log('T11', run=i + 1, product=pid, requests=results, winner=chosen, offerState=state)


@contextlib.contextmanager
def setting(filename, value):
    path = PAY_DIR / filename
    previous = path.read_bytes() if path.exists() else None
    temp = path.with_name(path.name + '.' + key())
    temp.write_text(value, encoding='utf-8')
    temp.replace(path)
    try:
        yield
    finally:
        if previous is not None:
            temp.write_bytes(previous)
            temp.replace(path)
        else:
            path.unlink(missing_ok=True)


def external(url, data=None, status=200, valid=True):
    # 只接受本机演示实例。证书未安装到系统时，从本地启动脚本提供的公钥证书验证。
    assert re.fullmatch(r'https://(?:localhost|127\.0\.0\.1):\d+/[A-Za-z0-9/_-]+', url)
    cert = os.environ['CAMPUS_CERT']
    ctx = ssl.create_default_context(cafile=cert)
    headers = {'X-Service-Key': KEY}
    if data:
        headers['Content-Type'] = 'application/json'
        headers['X-Signature'] = hmac.new(KEY.encode(), data, hashlib.sha256).hexdigest() if valid else '0'*64
    req = urllib.request.Request(url, data=data, headers=headers)
    try:
        with urllib.request.urlopen(req, context=ctx, timeout=10) as result:
            assert result.status == status
            return result.read()
    except urllib.error.HTTPError as exc:
        assert exc.code == status, (exc.code, exc.read())
        return exc.read()


def t04(seller, buyer):
    # 先落原尝试，在隔离库中将漫长等待缩到数秒。网关返回给定时间的真实、可查流水。
    for i in range(3):
        with setting('mode.txt', 'PENDING'):
            oid = place(buyer, product(seller))['orderId']
            req = key()
            p = attempt(buyer, oid, req)
            assert p['result'] == 'PENDING'
            assert attempt(buyer, oid, req)['attemptId'] == p['attemptId']
            assert attempt(buyer, oid)['attemptId'] == p['attemptId']
            at = dt.datetime.now(dt.timezone.utc).replace(microsecond=0) + dt.timedelta(seconds=2)
            sql(f"UPDATE trade_order SET pay_deadline='{at:%Y-%m-%d %H:%M:%S}' WHERE order_id='{oid}'")
            aid,deadline = p['attemptId'],at
            time.sleep(3)
            assert mpost(buyer, f'/orders/{oid}/cancel')['result'] == 'PENDING'
            assert detail(buyer, oid)['status'] == 'PENDING_PAYMENT'
            assert row(f"SELECT occupied_product_id AS p FROM trade_order WHERE order_id='{oid}'")['p'].startswith('P')
            expected = ['PENDING_DELIVERY','CANCELLED','PENDING_PAYMENT'][i]
            if i < 2:
                paid = deadline - dt.timedelta(seconds=(1-i))
                with setting('paidAt.txt', paid.isoformat()), setting('mode.txt', 'SUCCESS'):
                    raw = external(f'{PAY}/mock/v1/payments/{aid}')
                assert json.loads(raw)['attemptId'] == aid
                external(CALLBACK, raw, 403, valid=False)
                wrong = json.loads(raw)
                wrong['amountFen'] += 1
                error = external(CALLBACK,json.dumps(wrong).encode(),409)
                assert json.loads(error)['code'] == 'AMOUNT_MISMATCH'
                for _ in range(10):
                    observed = json.loads(external(CALLBACK, raw))['data']
                    assert observed['status'] == expected and observed['accepted'] == (i == 0), observed
            view = detail(buyer, oid)
            assert view['status'] == expected and len(view['attempts']) == 1, view
            if i == 1:
                assert view['cancelReason'] == 'TIMEOUT'
                assert len(view['refunds']) == 1 and view['refunds'][0]['status'] == 'SUCCESS'
                assert view['refunds'][0]['amountFen'] == view['agreedFen']
            if i == 0:
                events = row("SELECT COUNT(*) AS n FROM audit_log "
                             f"WHERE object_id='{oid}' AND action='PENDING_DELIVERY'")
                assert int(events['n']) == 1
            log('T04', order=oid, attempt=aid, deadline=deadline, status=view['status'],
                paidAt=view['attempts'][0].get('paidAt'), callbacks=10 if i<2 else 0, refunds=view['refunds'])
            if i == 2:
                # 将第 3 笔归结为确认无款，验证超时释放。
                with setting('mode.txt', 'FAILED'):
                    verified = mpost(buyer, f'/attempts/{aid}/check')
                assert verified['result'] == 'FAILED' and verified['status'] == 'CANCELLED', verified
                log('T04-recovered', order=oid, result=verified['result'], status=verified['status'])


def paid(seller, buyer, price=6000):
    oid = place(buyer, product(seller, price=price))['orderId']
    assert attempt(buyer, oid)['accepted']
    return oid


def complete(seller, buyer, oid):
    path = '/orders/' + oid
    assert mpost(seller, path + '/delivery')['status'] == 'PENDING_DELIVERY'
    assert mpost(buyer, path + '/receipt')['status'] == 'COMPLETED'


def t05(seller, buyer, oid):
    path = '/orders/' + oid
    assert attempt(buyer, oid)['accepted']
    fails({'CONFLICT'}, lambda: mpost(buyer, path+'/receipt'))
    fails({'FORBIDDEN'}, lambda: mpost(buyer, path+'/delivery'))
    first = mpost(seller, path+'/delivery')
    assert first['status'] == 'PENDING_DELIVERY'
    assert mpost(seller, path+'/delivery')['deliveredAt'] == first['deliveredAt']
    fails({'FORBIDDEN'}, lambda: mpost(seller, path+'/receipt'))
    done = mpost(buyer, path+'/receipt')
    assert done['status'] == 'COMPLETED' and mpost(buyer, path+'/receipt')['completedAt'] == done['completedAt']
    fails({'INVALID_FIELD'}, lambda: mpost(buyer, path+'/reviews', rating=6))
    first = mpost(buyer, path+'/reviews', rating=5)
    assert first['delta'] == 2
    assert mpost(buyer, path+'/reviews', rating=5)['reviewId'] == first['reviewId']
    changes = sql("SELECT user_id,delta FROM credit_event "
                  f"WHERE source_id='{first['reviewId']}'")
    assert len(changes) == 1 and changes[0]['user_id'] == seller.id and int(changes[0]['delta']) == 2
    assert row(f"SELECT sale_status FROM product JOIN trade_order USING(product_id) WHERE order_id='{oid}'")['sale_status']=='SOLD'
    log('T05', order=oid, review=first['reviewId'], status=done['status'], credit=changes)


def t12(seller, buyer, stranger):
    oid = paid(seller, buyer)
    day = (dt.datetime.now(UTC8) + dt.timedelta(days=1)).date().isoformat()

    def propose(hm):
        return mpost(seller, f'/orders/{oid}/meetings', venue='图书馆南门',
                     scheduledAt=f'{day}T{hm}:00+08:00')

    def confirm(m, user=buyer):
        return mpost(user, f"/meetings/{m['meetingId']}/confirm", version=m['version'])

    def respond(user,m,action):
        return mpost(user, f"/meetings/{m['meetingId']}/actions", version=m['version'], action=action)

    first = propose('17:30')
    fails({'FORBIDDEN'},lambda: confirm(first,seller))
    fails({'FORBIDDEN'},lambda: confirm(first,stranger))
    confirm(first)
    for user,action in [(buyer,'REJECT'),(seller,'WITHDRAW')]:
        m = propose('18:00')
        fails({'CONFLICT'},lambda: propose('19:00'))
        respond(user,m,action)
        assert [x['version'] for x in detail(buyer,oid)['meetings'] if x['status']=='CONFIRMED']==[1]
    new = propose('18:00')
    confirm(new)
    fails({'STALE_VERSION'}, lambda: confirm(first))
    meetings = detail(buyer,oid)['meetings']
    states = [m['status'] for m in meetings]
    assert states == ['CONFIRMED','WITHDRAWN','REJECTED','REPLACED'], states
    mpost(seller, f'/orders/{oid}/delivery')
    fails({'CONFLICT'}, lambda: propose('19:30'))
    log('T12', order=oid, statuses=states)


def t07(seller, buyer, admin, pair):
    assert len({seller.id,buyer.id,*(u.id for u in pair)}) == 4
    cancellable = []
    for i in range(3):
        oid = place(buyer,product(seller))['orderId']
        assert mpost(buyer,f'/orders/{oid}/cancel')['reason']=='BUYER'
        cancellable.append(oid)
    completed = []
    for i in range(3):
        a,b = pair[::-1] if i == 1 else pair
        oid = paid(a,b)
        complete(a,b,oid)
        completed.append(oid)
    hits = sql("SELECT rule_code,subject_id,status,alert_id FROM risk_alert WHERE "
               f"subject_id='{buyer.id}' OR (LOCATE('{pair[0].id}',subject_id)>0 AND LOCATE('{pair[1].id}',subject_id)>0)")
    assert {h['subject_id'] for h in hits} >= {buyer.id} and len({h['rule_code'] for h in hits}) == 2, hits
    active=admin.get('/admin/alerts?page=1')['items']
    assert len({a['alertId'] for a in active} & {h['alert_id'] for h in hits}) >= 2
    log('T07-alerts', cancelled=cancellable, completed=completed, alerts=hits)


def t08(seller,buyer,admin):
    ids=[]
    fixture=[('2000-12-31 15:59:59',4800),('2000-12-31 16:00:00',3200)]
    for _,price in fixture:
        oid = paid(seller,buyer,price)
        complete(seller,buyer,oid)
        ids.append(oid)
    previous = [row(f"SELECT completed_at FROM trade_order WHERE order_id='{oid}'")['completed_at'] for oid in ids]
    query='/statistics?scope=buy&from=2000-12-01&to=2000-12-31'
    try:
        for oid,(instant,price) in zip(ids,fixture):
            sql(f"UPDATE trade_order SET completed_at='{instant}' WHERE order_id='{oid}'")
        result=buyer.get(query)
        assert (result['soldCount'], result['totalFen']) == (1,4800), result
        assert buyer.get(query)==result
        school=admin.get(query.replace('buy','school')+'&categoryId=K12')
        assert (school['soldCount'],school['totalFen'])==(1,4800),school
        assert buyer.get('/statistics?scope=buy&from=2001-01-01&to=2001-01-01')['totalFen']==3200
        notices = row("SELECT COUNT(*) AS n,COUNT(DISTINCT event_id) AS n1 FROM notification "
                      f"WHERE recipient_id='{buyer.id}' AND target_id IN ('{ids[0]}','{ids[1]}')")
        assert int(notices['n']) >= 2 and notices['n']==notices['n1']
        log('T08', orders=ids, utcFixture=fixture, december=result, notifications=notices)
    finally:
        for oid,instant in zip(ids,previous):
            sql(f"UPDATE trade_order SET completed_at='{instant}' WHERE order_id='{oid}'")


def run():
    if not __debug__:
        raise RuntimeError("不要以 -O 选项跳过断言")
    clients = [Client(f'demo{i}') for i in range(106,131)]
    seller,buyer,other = clients[:3]
    admin=Client('demo901')
    with setting('mode.txt','SUCCESS'):
        oid = t02(seller,buyer)
        t03(seller,clients[1:21])
        t11(seller,buyer,other)
        t05(seller,buyer,oid)
        t12(seller,buyer,other)
        t07(clients[-4],clients[-3],admin, clients[-6:-4])
        t08(clients[-2],clients[-1],admin)
        t04(seller,buyer)
    log('trade', result='PASS')


if __name__ == '__main__':
    run()
