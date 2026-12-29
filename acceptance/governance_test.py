"""T01、06、07、13、14、15、16。在独立测试实例运行，期间不要同时切换支付模拟端模式。"""
from client import Client, ApiError, sql, product, listing, key
from trade_test import place,attempt,log,fails,row
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import time, os, datetime as dt, sys
from contextlib import contextmanager

def rejected(fn,code="FORBIDDEN"):
    return fails([code],fn)

@contextmanager
def mode(name):
    file=Path(os.environ["CAMPUS_PAYMENT_DIR"])/"mode.txt"
    old=file.read_bytes() if file.exists() else None
    try:
        file.write_text(name,encoding='ascii')
        yield
    finally:
        if old is None:file.unlink(missing_ok=True)
        else:file.write_bytes(old)

def wait(check):
    start=time.monotonic()
    while time.monotonic()-start<60:
        if check():return round(time.monotonic()-start,2)
        time.sleep(1)
    raise AssertionError("恢复时间超过 60 秒")

def identity():
    c=Client()
    rejected(lambda:c.post("/sessions",{"account":"demo101","credential":"wrong"}),"AUTH_FAILED")
    for number in (101,102,103):
        with ThreadPoolExecutor(2) as pool:
            u,v=pool.map(lambda _:Client('demo'+str(number)),[1,2])
        assert u.id==v.id
        assert row(f"select count(*) n from account a join credit_ledger using(user_id) where a.user_id='{u.id}'")['n']=='1'
        img=[u.upload(),u.upload()]
        pid=u.post('/products',listing(img))['productId']
        assert u.get('/products/'+pid)['imageIds']==img
        log("T01",user=u.id,product=pid,images=img)
    u=Client("demo101")
    v=Client("demo102")
    original=u.get("/me/profile")
    assert u.post("/me/profile/preview",dict(nickname="试用",campus="东区"))["nickname"]=="试用"
    assert u.get("/me/profile")==original
    for k in (dict(nickname=" ",campus="东区"),dict(nickname="林",campus="火星")):
        rejected(lambda:u.put("/me/profile",k),"INVALID_FIELD")
    draft=dict(nickname="晓林",campus="东区")
    u.put("/me/profile",draft)
    assert v.put("/me/profile",draft)["duplicate"]
    v.delete("/sessions/current")
    rejected(lambda:v.get("/me/profile"),"SESSION_EXPIRED")
    log('T13',duplicate=True,logout=True)
    c=Client('demo103')
    response=c.s.put(__import__('client').BASE+'/me/profile',headers={'X-CSRF-Token':'bad','X-Request-Id':key()},json=draft)
    assert response.status_code==403
    sql(f"update login_session set expires_at=UTC_TIMESTAMP() where user_id='{c.id}'")
    rejected(lambda:c.get('/me/profile'),'SESSION_EXPIRED')
    log('T15-session',csrf=response.status_code,expired=True)

def cases():
    s,b,o,a,z=[Client('demo'+str(k)) for k in (101,102,103,901,902)]
    pid=product(s)
    b.put('/me/favorites/'+pid,{'keep':True})
    a.put('/products/'+pid+'/visibility',dict(action='RESTRICT',reason='违规发布'))
    assert any(x["productId"]==pid and not x['available'] for x in b.get('/me/favorites')['items'])
    p=product(s)
    order=place(b,p)['orderId']
    rejected(lambda:o.get('/orders/'+order))
    rejected(lambda:o.get('/statistics?scope=school&from=2026-01-01&to=2026-12-31'))
    attempt(b,order)
    url='/orders/'+order
    flag=Path(os.environ['CAMPUS_NOTICE_PAUSE'])
    flag.touch()
    try:
        s.post(url+'/delivery')
        b.post(url+'/receipt')
        assert int(row(f"select count(*) n from notification where target_id='{order}' and status='PENDING'")['n'])>=2
    finally:flag.unlink(missing_ok=True)
    start=time.monotonic()
    original=s.get('/me/profile')['score']
    rejected(lambda:o.post(url+'/reviews',{'rating':5}))
    for bad in [0,6,2.5]:
        rejected(lambda:b.post(url+'/reviews',{'rating':bad}),"INVALID_FIELD")
    r=b.post(url+'/reviews',dict(rating=5,body='完成交易'))['reviewId']
    assert s.get('/me/profile')['score']==original+2
    cid=s.post('/cases',dict(type='REVIEW',reason='核实评语',targetRef=r))['caseId']
    path='/cases/'+cid
    a.put(path+'/handler',{'handlerId':a.id})
    for _ in range(2):assert a.post(path+'/resolution',dict(decision='REVOKE',reason='核对评价依据'))['closed']
    assert s.get('/me/profile')['score']==original
    assert row(f"select count(*) n from credit_event where source_id='{r}' and delta=-2")['n']=='1'
    log('T06',order=order,review=r,caseId=cid)
    wait(lambda:row(f"select count(*) n from notification where target_id='{order}' and status='PENDING'")['n']=='0')
    n=next(n for n in b.get('/me/notifications')['items'] if n['ref']==order)
    b.put('/me/notifications/'+n['eventId']+'/read')
    assert any(x['read'] and x['eventId']==n['eventId'] for x in b.get('/me/notifications')['items'])
    log('T14',order=order,elapsed=time.monotonic()-start)
    p=product(s)
    oid=place(b,p)['orderId']
    attempt(b,oid)
    pic=b.upload('EVIDENCE')
    k=key()
    cmd=dict(type='TRADE',targetRef=oid,reason='实物不符',refs=[pic,'Munknown'],requestKey=k)
    v=b.post('/cases',cmd)
    cid=v['caseId'];path='/cases/'+cid
    assert v['deniedIndexes']==[1] and v['saved']==1 and v['locked']
    assert b.post('/cases',cmd)['caseId']==cid
    assert s.post('/cases',dict(type='TRADE',targetRef=oid,reason='补交材料'))['caseId']==cid
    rejected(lambda:o.get(path))
    rejected(lambda:s.post('/orders/'+oid+'/delivery'),"LOCKED")
    a.put(path+'/handler',dict(handlerId=a.id))
    assert a.get(path)['snapshot']['agreedFen']==6000
    assert a.post(path+'/evidence',dict(statement="请补充说明"))['saved']==0
    s.post(path+'/evidence',dict(statement="实物情况如图"))
    a.put(path+'/handler',dict(handlerId=z.id))
    assert len(z.get(path)['evidence'])==3 and 'evidence' not in a.get(path)
    ruling=dict(decision='CANCEL_REFUND',reason='照片与实物不同',liableUserId=s.id)
    rejected(lambda:a.post(path+'/resolution',ruling))
    with mode("REFUND_PENDING"):
        v=z.post(path+'/resolution',ruling)
        assert v['orderStatus']=='CANCELLING'
        fid=v['refundId']
        assert not z.post('/refunds/'+fid+'/check')['closed']
        assert row(f"select active from dispute_lock where case_id='{cid}'")['active']=='1'
    for _ in range(10):
        assert z.post(path+'/resolution',ruling)['refundId']==fid
        assert z.post('/refunds/'+fid+'/check')['closed']
    assert row(f"select sale_status from product where product_id='{p}'")['sale_status']=='REPOST_REQUIRED'
    assert row(f"select count(*) n from credit_event where source_id='{cid}' and delta=-5")['n']=='1'
    assert row(f"select count(*) n from refund where refund_id='{fid}' and status='SUCCESS'")['n']=='1'
    log('T07-refund',order=oid,caseId=cid,refund=fid,replays=10)
    item=b.post('/cases',dict(type="USER",targetRef=a.id,reason='核实用户行为'))['caseId']
    path='/cases/'+item
    rejected(lambda:a.put(path+'/handler',{'handlerId':a.id}))
    z.put(path+'/handler',{'handlerId':z.id})
    rejected(lambda:a.post(path+'/resolution',dict(decision='DISMISS',reason='非本人承办')))
    z.post(path+'/resolution',dict(decision='DISMISS',reason='核查后无违规'))
    log('T15',caseId=item,recused=True,deniedIndexes=[1])
    p=product(s)
    cid=b.post('/cases',dict(type="PRODUCT",targetRef=p,reason="商品信息不实"))['caseId']
    path='/cases/'+cid
    z.put(path+'/handler',dict(handlerId=z.id))
    z.post(path+'/resolution',dict(decision='HIDE',reason='核实描述不实'))
    assert row(f"select visibility from product where product_id='{p}'")['visibility']=='RESTRICTED'
    log('T07-hide',caseId=cid)

def recovery():
    seller,buyer=Client('demo101'),Client('demo102')
    first=place(buyer,product(seller))['orderId']
    old=row(f"select pay_deadline from trade_order where order_id='{first}'")['pay_deadline']
    missing=place(buyer,product(seller))['orderId']
    with mode("OFFLINE"):
        not_sent=attempt(buyer,missing)
    delay=wait(lambda:row(f"select status from payment_attempt where attempt_id='{not_sent['attemptId']}'")['status']=='FAILED')
    assert buyer.get('/orders/'+missing)['status']=='PENDING_PAYMENT'
    buyer.post('/orders/'+missing+'/cancel')
    log('T16-unreceived',order=missing,verifiedNoFundsWithin=delay)
    with mode("PENDING"):
        pay=attempt(buyer,first)
    with mode("OFFLINE"):
        buyer.post("/attempts/"+pay["attemptId"]+"/check")
        assert buyer.get('/products')['items']
    elapsed=wait(lambda:buyer.get('/orders/'+first)['status']=='PENDING_DELIVERY')
    rule=key()
    sql(f"insert into rule_version select '{rule}',UTC_TIMESTAMP(),20,alert_rules,credit_rules from rule_version where rule_version_id='RV1'")
    try:
        newer=place(buyer,product(seller))['orderId']
        assert row(f"select timestampdiff(minute,created_at,pay_deadline) m from trade_order where order_id='{newer}'")['m']=='20'
        assert row(f"select pay_deadline from trade_order where order_id='{first}'")['pay_deadline']==old
    finally:
        time.sleep(1.1)
        sql(f"insert into rule_version select '{key()}',UTC_TIMESTAMP(),15,alert_rules,credit_rules from rule_version where rule_version_id='RV1'")
    log('T16-recovery',order=first,seconds=elapsed,oldDeadline=old,newMinutes=20)

if __name__=='__main__':
    for name in sys.argv[1:] or ['identity','cases','recovery']:
        globals()[name]()
