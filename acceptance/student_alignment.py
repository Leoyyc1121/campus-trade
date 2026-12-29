"""对照 R-01～05、BR-08、T01/T10/T13/T14 验证边界。仅单独在隔离实例运行。"""
import os
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from threading import Barrier
from urllib.parse import urlencode
from client import Client, ApiError, listing, key, sql

def main():
    if not __debug__ or os.getenv('CAMPUS_TEST_DB') != 'isolated':
        raise RuntimeError('只能在独立测试环境运行，必须启用断言。')
    pause = Path(os.environ['CAMPUS_NOTICE_PAUSE'])
    if pause.exists():
        raise RuntimeError('请先完成其他提醒测试，当前投递已暂停。')
    problems = []
    def check(label, condition):
        print('PASS' if condition else 'FAIL', label, flush=True)
        if not condition:
            problems.append(label)

    def rejection(label, code, fn, field=None):
        try:
            fn()
        except ApiError as err:
            check(label, err.code == code and (field is None or err.result.get('field') == field))
        else:
            check(label, False)

    for number in [138,139,140]:
        barrier = Barrier(2)
        def authenticate(_):
            device = Client()
            barrier.wait(timeout=12)
            device.login('demo' + str(number))
            return device.id
        with ThreadPoolExecutor(max_workers=2) as pool:
            a,b = pool.map(authenticate,range(2))
        found = sql(f"""SELECT COUNT(*) AS n FROM account a JOIN user_profile p USING (user_id)
                     JOIN credit_ledger l USING (user_id) WHERE a.user_id='{a}'""")
        check('两设备共用一个账户、资料和信用账 '+str(number), a == b and found[0]['n']=='1')

    seller, buyer, other = [Client('demo'+str(n)) for n in range(135,138)]
    draft = dict(nickname='卖家甲', campus='西区')
    seller.put('/me/profile',draft)
    trace=key()
    rejection('指定他人账户时拒绝修改', 'FORBIDDEN',
              lambda:seller.put('/me/profile',dict(draft,userId=buyer.id),key=trace))
    events=sql(f"""SELECT object_id AS target FROM audit_log WHERE actor_id='{seller.id}'
                  AND source_ref='{trace}' AND object_type='ACCESS' AND action='FORBIDDEN'""")
    check('越权审计关联目标账户与本次请求',events==[{'target':buyer.id}])
    rejection('公开昵称不含演示账号','INVALID_FIELD',
              lambda:seller.post('/me/profile/preview',dict(draft,nickname='demo135')), 'nickname')
    title = '课程验收 '+key()[:8]
    ids=[]
    for person in [seller,buyer,other]:
        info=dict(listing([person.upload()]),title=title,conditionDescription='参考教材 ISBN 9787300000000')
        ids.append(person.post('/products',info)['productId'])
    cards=Client().get('/products?'+urlencode({'keyword':title}))['items']
    detail_map={item['productId']:buyer.get('/products/'+item['productId']) for item in cards}
    check('不同卖家的卡片与详情信用摘要逐项相同',len(cards)==3 and all(
        all(item[k]==detail_map[item['productId']][k] for k in ['seller','score','count','mean','smallSample'])
        for item in cards))
    detail=buyer.get('/products/'+ids[0])
    check('商品校区与卖家校区分开呈现',detail.get('sellerCampus')=='西区' and detail['campus']=='东区')
    rejection('公开商品描述阻止明显联系方式','INVALID_FIELD',lambda:seller.patch('/products/'+ids[0],
              {'priceVersion':1,'conditionDescription':'请联系 sample@example.org'}),'conditionDescription')
    rejection('旧标价版本指出应核对的字段','STALE_VERSION',
              lambda:seller.patch('/products/'+ids[0],{'priceVersion':2,'priceFen':4800}),'priceVersion')
    chat=buyer.post('/conversations',{'productId':ids[0]})['conversationId']
    path=f'/conversations/{chat}/messages'
    msg={'clientMessageId':key(),'body':'核对本次待发提醒'}
    def card():
        return next(i for i in seller.get('/me/conversations')['items'] if i['conversationId']==chat)
    pause.touch(exist_ok=False)
    try:
        mid=buyer.post(path,msg)['messageId']
        check('断线重发返回同一消息',buyer.post(path,msg)['messageId']==mid)
        row=seller.get(path)['items'][0]
        check('暂停期间可读消息，尚未投递的提醒不计未读',row['body']==msg['body'] and not row.get('eventId') and int(card()['unread'])==0)
        stored=sql(f"SELECT status FROM notification WHERE event_id='{mid}' AND recipient_id='{seller.id}'")
        check('业务已提交且只有一条待发提醒',stored==[{'status':'PENDING'}])
    finally:
        pause.unlink(missing_ok=True)
    start=time.monotonic()
    while time.monotonic()-start<60:
        if sql(f"SELECT status FROM notification WHERE event_id='{mid}' AND recipient_id='{seller.id}'")==[{'status':'SENT'}]:
            break
        time.sleep(.5)
    check('60 秒内补投一条并允许原收件人确认已读',time.monotonic()-start<60 and
          int(card()['unread'])==1 and seller.get(path)['items'][0].get('eventId')==mid)
    for _ in range(2):
        seller.put('/me/notifications/'+mid+'/read',{})
    check('重复已读后未读为零',int(card()['unread'])==0)
    if problems:raise AssertionError(problems)

if __name__=='__main__':
    main()
