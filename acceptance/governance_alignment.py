"""仅在隔离验收库执行。检查交易关系回避、答辩图片、合案隔离及举报对象快照。"""
import os
from client import BASE, Client, ApiError, product
from trade_test import place, attempt, log

def run():
    if os.getenv('CAMPUS_TEST_DB')!='isolated':
        raise RuntimeError('请使用隔离验收实例')
    s,b,o,other,a,z=[Client('demo'+str(k)) for k in (128,129,130,131,901,902)]
    missing=[]
    def check(name,passed):
        log('alignment-'+name,passed=bool(passed))
        if not passed: missing.append(name)
    def denied(fn):
        try: fn()
        except ApiError as e:
            return e.code=='FORBIDDEN'
        return False
    def img(u,i):
        return u.s.get(BASE+'/images/'+i,timeout=10).status_code

    # 第三方举报评价。收到评价的管理员即使不是申请人也与涉案交易有利益关系。
    oid=place(b,product(a))['orderId']
    attempt(b,oid)
    path='/orders/'+oid
    a.post(path+'/delivery')
    b.post(path+'/receipt')
    review=b.post(path+'/reviews',dict(rating=3,body='当面交付'))['reviewId']
    path='/cases/'+o.post('/cases',dict(type='REVIEW',targetRef=review,reason='请复核评价'))['caseId']
    blocked=denied(lambda:z.put(path+'/handler',dict(handlerId=a.id)))
    check('related-review-recusal',blocked)
    z.put(path+'/handler',dict(handlerId=z.id,reason='交由无利益关系的承办人'))
    check('review-target','当面交付' in str(z.get(path).get('targetSummary','')))
    z.post(path+'/resolution',dict(decision='DISMISS',reason='核实为正常评价'))

    # 申请人应能查看被申请人提交的本案答辩图，外部用户和已改派的原承办人不得查阅。
    oid=place(b,product(s))['orderId']
    attempt(b,oid)
    path='/cases/'+b.post('/cases',dict(type='TRADE',targetRef=oid,reason='核实成色'))['caseId']
    a.put(path+'/handler',dict(handlerId=a.id))
    image=s.upload('EVIDENCE')
    s.post(path+'/evidence',dict(statement='实物情况如图',refs=[image]))
    check('reply-image',any(e['content']==image for e in b.get(path)['evidence']) and img(b,image)==200)
    check('image-audience',img(a,image)==200 and img(o,image)==403 and img(z,image)==403)
    a.put(path+'/handler',dict(handlerId=z.id,reason='原承办人申请回避'))
    check('reassigned',img(a,image)==403 and img(z,image)==200)
    z.post(path+'/resolution',dict(decision='CONTINUE',reason='双方继续履约'))

    # 合案后两名举报者不互见其图片、指控及申请人标识。商品内容在受理时固化。
    pid=product(s)
    pic=o.upload('EVIDENCE')
    path='/cases/'+o.post('/cases',dict(type='PRODUCT',targetRef=pid,reason='核对商品描述',refs=[pic]))['caseId']
    assert path=='/cases/'+other.post('/cases',dict(type='PRODUCT',targetRef=pid,reason='请核对信息'))['caseId']
    check('merged-report-privacy',o.id not in str(other.get(path)) and img(other,pic)==403 and img(s,pic)==200)
    z.put(path+'/handler',dict(handlerId=z.id))
    check('listing-target','软件工程教材' in str(z.get(path).get('targetSummary','')))
    z.post(path+'/resolution',dict(decision='DISMISS',reason='核实为正常商品'))
    # 两条规则同时命中，验证过滤范围、翻页快照隔离以及旧版不带 rule 的调用。
    for i in range(3):
        oid=place(o,product(s))['orderId']
        o.post('/orders/'+oid+'/cancel',{})
        seller,buyer=(s,other) if i!=1 else (other,s)
        oid=place(buyer,product(seller))['orderId']
        attempt(buyer,oid)
        seller.post('/orders/'+oid+'/delivery')
        buyer.post('/orders/'+oid+'/receipt')
    base='/admin/alerts'
    assert a.get(base)['items']
    def collect(rule):
        from urllib.parse import urlencode
        url=base+'?rule='+rule
        first=page=a.get(url)
        rows=list(page['items'])
        seen=set()
        while page.get('nextCursor') is not None:
            cursor=page['nextCursor']
            assert cursor not in seen
            seen.add(cursor)
            page=a.get(url+'&'+urlencode(dict(queryId=first['queryId'],cursor=cursor,page=len(seen)+1)))
            rows.extend(page['items'])
        check('rule-'+rule,all(r['rule']==rule for r in rows) and
              len(rows)==len({r['alertId'] for r in rows}) and
              any(r['subjectId']==(o.id if rule=='CANCEL_24H' else ':'.join(sorted([s.id,other.id]))) for r in rows))
        return first['queryId']
    q=collect('CANCEL_24H')
    collect('PAIR_7D')
    try:
        a.get(base+'?rule=PAIR_7D&cursor=0&queryId='+q)
        stale=False
    except ApiError as e:
        stale=e.code=='STALE_VERSION'
    check('rule-query-scope',stale)
    if missing: raise AssertionError('未通过 '+','.join(missing))
    log('governance-alignment',result='PASS')

if __name__=='__main__':
    run()
