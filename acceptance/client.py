"""仅用于隔离演示库。每个 Client 都经真正的 IF-01 建立 HTTPS 会话。"""
import os, io, uuid
import requests
from PIL import Image
BASE=os.getenv("CAMPUS_BASE","https://localhost:8443/api/v1")
def key():
    return uuid.uuid4().hex

class ApiError(Exception):
    def __init__(self,result):
        self.code=result.get("code")
        self.result=result
        super().__init__(str(result))

class Client:
    def __init__(self,account=None,nickname=None):
        self.s=requests.Session()
        self.s.trust_env=False
        self.s.verify=os.environ['CAMPUS_CERT']
        self.s.headers.update({'Origin':BASE.split('/api/')[0]})
        self.s.get(BASE+'/me/profile',timeout=10)
        self.id=None
        if account:
            self.login(account,nickname)

    def login(self,account,nickname=None):
        v=self.post('/sessions',dict(account=account,credential=os.environ['CAMPUS_DEMO_PASSWORD'],nickname=nickname or '校园同学'))
        self.id=v['userId']
        return v

    def call(self,method,path,body=None,key=None,files=None):
        if 'XSRF-TOKEN' in self.s.cookies:
            self.s.headers['X-CSRF-Token']=self.s.cookies.get('XSRF-TOKEN')
        trace=key or (body or {}).get('requestKey') or uuid.uuid4().hex
        res=self.s.request(method,BASE+path,headers={'X-Request-Id':trace},json=None if files else body,
                           files=files,data=body if files else None,timeout=20)
        if 'XSRF-TOKEN' in self.s.cookies:
            self.s.headers['X-CSRF-Token']=self.s.cookies.get('XSRF-TOKEN')
        if res.status_code not in (200,202):
            try: raise ApiError(res.json())
            except ValueError: raise AssertionError((res.status_code,path,res.text[:200]))
        return res.json()['data']

    def get(self,p):return self.call('GET',p)
    def post(self,p,body=None,key=None):return self.call('POST',p,body,key)
    def patch(self,p,body=None,key=None):return self.call('PATCH',p,body,key)
    def put(self,p,body=None,key=None):return self.call('PUT',p,body,key)
    def delete(self,p,body=None,key=None):return self.call('DELETE',p,body,key)
    def upload(self,purpose='LISTING',path=None):
        if path:
            with open(path,'rb') as f:data=f.read()
        else:
            buf=io.BytesIO()
            Image.new('RGB',(16,16),(30,125,113)).save(buf,format='PNG')
            data=buf.getvalue()
        return self.call('POST','/images',{'purpose':purpose},files={'file':('sample.png',data,'image/png')})['imageId']

def listing(images,price=6000):
    return dict(title="软件工程教材",categoryId="K12",conditionDescription="九成新，扉页有笔记",
                campus="东区",deliveryArea="图书馆南门",priceFen=price,imageIds=images)

def product(seller,price=6000):
    return seller.post('/products',listing([seller.upload()],price))['productId']

def sql(stmt):
    """独立测试库的夹具与核验。每次建立本机连接，保留原有字符串结果约定。"""
    if os.getenv("CAMPUS_TEST_DB")!='isolated':raise RuntimeError('只允许在隔离验收环境运行')
    import pymysql
    from pymysql.constants import CLIENT
    from pathlib import Path
    ca=Path(os.environ['CAMPUS_HOME'])/'data'/'ca.pem'
    if not ca.is_file():raise RuntimeError('隔离库的 CA 文件不存在')
    port=int(os.getenv('DB_PORT','13316'))
    if port==13326:raise RuntimeError('禁止在演示端口运行测试夹具')
    with pymysql.connect(host='127.0.0.1',port=port,user='root',password=os.environ['MYSQL_PWD'],
                         database=os.getenv('DB_NAME','campus_trade'),charset='utf8mb4',
                         ssl_ca=str(ca),ssl_verify_cert=True,ssl_verify_identity=False,
                         connect_timeout=10,read_timeout=90,autocommit=True,
                         client_flag=CLIENT.MULTI_STATEMENTS,
                         cursorclass=pymysql.cursors.DictCursor) as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT @@datadir AS folder")
            if Path(cur.fetchone()['folder']).resolve()!=ca.parent.resolve():
                raise RuntimeError('数据库目录与当前隔离实例不符')
            cur.execute("SET time_zone='+00:00'")
            cur.execute(stmt)
            rows=[]
            while True:
                if cur.description:
                    rows.extend({k:'NULL' if v is None else str(v) for k,v in row.items()} for row in cur.fetchall())
                if not cur.nextset():return rows
