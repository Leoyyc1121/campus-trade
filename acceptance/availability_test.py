"""隔离环境，运行 load_test.py 后使用。只读检查分页及核验中断时的降级行为。"""
from urllib.parse import urlencode
import os
import sys
from client import Client, ApiError, BASE, key


def denied(fn, expected):
    try:
        fn()
    except ApiError as e:
        assert e.code == expected, e.code
        return
    raise AssertionError("拒绝条件没有生效")


def offline():
    visitor = Client()
    denied(lambda: visitor.login("demo104"), "UNAVAILABLE")
    page = visitor.get("/products?keyword=容量验收")
    assert len(page["items"]) == 20
    denied(lambda: visitor.post("/orders", {
        "productId": "Pbench125", "priceVersion": 1, "requestKey": key()
    }), "SESSION_EXPIRED")
    print("IF-01 中断时核验不可用，返回公开商品 20 条，未认证提交订单被拒绝。")


def restored():
    user = Client("demo104")
    other = Client("demo105")
    products = set()
    params = {"keyword": "容量验收"}
    for index in range(1, 6):
        page = user.get("/products?" + urlencode(params))
        assert page["page"] == index and len(page["items"]) == 20
        for product in page["items"]:
            pid = product["productId"]
            assert pid not in products
            products.add(pid)
        params = {"keyword": "容量验收", "queryId": page["queryId"],
                  "cursor": page["nextCursor"], "page": index + 1}
    denied(lambda: other.get("/products?" + urlencode(params)), "STALE_VERSION")
    denied(lambda: user.get("/products?" + urlencode(dict(params,keyword="不同条件"))), "STALE_VERSION")
    img = user.s.get(BASE + "/images/Ibench125", timeout=10)
    assert img.ok and img.headers.get('Content-Type','').startswith('image/')
    assert img.content.startswith(b"\x89PNG")
    print("IF-01 恢复后认证成功。五页 100 件商品无重复，跨用户与改条件复用游标均被拒绝，容量样本图片读取成功。")


if __name__ == "__main__":
    if not __debug__ or os.environ.get("CAMPUS_TEST_DB") != "isolated":
        raise RuntimeError("仅限独立测试环境，不能关闭断言。")
    {"offline":offline, "restored":restored}[sys.argv[1]]()
