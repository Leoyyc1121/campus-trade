"""T16。只在隔离的验收库预装固定规模样本。30 个独立 TLS 会话每 5 秒同步发起一批请求。"""
import concurrent.futures as cf, json, math, statistics, time, sys
from client import Client, sql, product
from datetime import datetime, timezone
from pathlib import Path

def fixture():
    seller=Client('demo105')
    buyer=Client('demo104')
    if not int(sql("SELECT count(*) n FROM product WHERE product_id='Pbench1'")[0]['n']):
        p=product(seller)
        sql(f"""
        SET SESSION cte_max_recursion_depth=10001;
        SET @seller='{seller.id}', @buyer='{buyer.id}', @ts='2021-05-01 08:00:00';
        START TRANSACTION;
        CREATE TEMPORARY TABLE seq AS WITH RECURSIVE seq(n) AS
          (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<10000) SELECT * FROM seq;
        INSERT INTO product
        SELECT concat('Pbench',n),@seller,'K12',concat('容量验收教材 ',n),'附笔记','东区','图书馆',6000,1,'AVAILABLE','PUBLIC',0,
        DATE_ADD(@ts,INTERVAL n SECOND) FROM seq;
        INSERT INTO upload
        SELECT concat('Ibench',n),@seller,'LISTING',u.file_path,NULL FROM seq CROSS JOIN
        product_image x JOIN upload u ON x.image_id=u.image_id WHERE x.product_id='{p}' AND x.position_no=1;
        INSERT INTO product_image
        SELECT concat('Ibench',n),concat('Pbench',n),concat('/api/v1/images/Ibench',n),1 FROM seq CROSS JOIN product_image x WHERE x.product_id='{p}' AND position_no=1;
        INSERT INTO trade_order(order_id,product_id,buyer_id,seller_id,request_key,agreed_fen,rule_version_id,created_at,pay_deadline,status,cancelled_at,cancel_reason)
        SELECT concat('Obench',n),concat('Pbench',n),@buyer,@seller,concat('Kbench',n),6000,'RV1','2022-05-01 08:00:00','2022-05-01 08:15:00','CANCELLED','2022-05-01 08:15:00','TIMEOUT'
        FROM seq WHERE n<=5000;
        INSERT INTO order_snapshot
        SELECT concat('Obench',n),concat('Pbench',n),@seller,concat('容量验收教材 ',n),'附笔记',json_array(concat('/api/v1/images/Ibench',n)),6000,6000,'K12',1
        FROM seq WHERE n<=5000;
        COMMIT
        """)
    return sql('SELECT (SELECT COUNT(*) FROM product) products,(SELECT COUNT(*) FROM trade_order) orders')[0]

def take(args):
    c,i=args
    paths=['/products?keyword=容量验收','/orders/Obench125','/me/orders?side=buy','/statistics?scope=buy&from=2022-01-01&to=2022-12-31']
    t=time.perf_counter()
    v=c.get(paths[i])
    dur=time.perf_counter()-t
    if i in (0,2):assert len(v['items'])==20,v.keys()
    if i==1:assert v['orderId']=='Obench125'
    if i==3:assert v['cancelledByReason']['TIMEOUT']==5000
    return dur

if __name__=='__main__':
    info=fixture()
    print(info,flush=True)
    duration=300
    with cf.ThreadPoolExecutor(max_workers=30) as pool:
        clients=list(pool.map(lambda _:Client('demo104'),range(30)))
        assert len({c.s.cookies['CAMPUS'] for c in clients})==30
        list(pool.map(take,[(c,i%4) for i,c in enumerate(clients)]))
        print("warmup ok",flush=True)
        start=time.perf_counter()
        info['started']=datetime.now(timezone.utc).isoformat()
        samples=[[] for _ in range(4)]
        for n in range(60):
            jobs=[(c,(i+n)%4) for i,c in enumerate(clients)]
            for (_,k),seconds in zip(jobs,pool.map(take,jobs)):samples[k].append(round(seconds*1000,3))
            if n%6==0:print(n,[max(row) for row in samples],flush=True)
            time.sleep(max(0,start+5*(n+1)-time.perf_counter()))
        info['seconds']=time.perf_counter()-start
        info['sessions']=30
        for name,row in zip(['search','order','list','statistics'],samples):
            info[name]=dict(n=len(row),p95_ms=sorted(row)[math.ceil(.95*len(row))-1],max_ms=max(row))
        Path('load-results.json').write_text(json.dumps({'result':info,'raw_ms':samples},indent=2),encoding='utf8')
        print(info)
        assert all(info[n]['n']>=100 and info[n]['p95_ms']<=2000 for n in ['search','order','list','statistics'])
        assert info['statistics']['max_ms']<=5000
