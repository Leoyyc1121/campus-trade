"""补齐 02/03/04/25/36/44/50 号成功响应样例。仅独立验收环境。"""
import os
from client import Client,product
from trade_test import place

def run():
    if not __debug__ or os.environ.get('CAMPUS_TEST_DB')!='isolated':
        raise RuntimeError('请使用隔离验收环境')
    seller, buyer, admin=[Client('demo'+str(n)) for n in (115,116,901)]
    mine=seller.get('/me/profile')
    view=seller.post('/me/profile/preview',dict(nickname='图书转让',campus='西区'))
    assert view['nickname']=='图书转让' and seller.get('/me/profile')==mine
    assert {'count','score','mean','smallSample'}<=buyer.get('/users/'+seller.id+'/credit').keys()
    for _ in range(3):
        oid=place(buyer,product(seller))['orderId']
        buyer.post('/orders/'+oid+'/cancel',{})
    assert any(x['orderId']==oid for x in buyer.get('/me/orders?side=buy&page=1')['items'])
    alerts=admin.get('/admin/alerts?rule=CANCEL_24H')
    target=next(x for x in alerts['items'] if x['subjectId']==buyer.id)
    response=admin.post('/admin/alerts/'+target['alertId']+'/actions',dict(action='DISMISS',reason='隔离环境三笔未付取消，已复核'))
    assert response['closed']
    pid=product(seller)
    case=buyer.post('/cases',dict(type='PRODUCT',targetRef=pid,reason='需要查验标注成色'))
    assert case['caseId'] in [c['caseId'] for c in buyer.get('/cases?scope=mine&page=1')['items']]
    assert buyer.delete('/sessions/current')['revoked']
    print('PASS 本人资料、预览不落库、信用摘要、订单及案件列表、告警结论、退出登录')

if __name__=='__main__':run()
