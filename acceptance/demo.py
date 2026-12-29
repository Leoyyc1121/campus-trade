"""课程展示专用。仅在刚完成 schema.sql、bootstrap.sql 的空白演示库运行一次。

所有示例均通过公开的 HTTPS 业务接口写入，和浏览器操作遵守相同的权限与状态条件。
不直接写表，不伪造回执。图片是 demo-assets 中标有“演示插图”的原创示意图。
"""
from pathlib import Path
from time import sleep
from urllib.parse import urlparse

from client import BASE, Client, key

ASSETS = Path(__file__).with_name("demo-assets")


def ensure(condition, error):
    if not condition:
        raise RuntimeError(error)


def publish(owner, title, category, price, picture, description, area="图书馆南门"):
    image_id = owner.upload(path=ASSETS / (picture + ".png"))
    item = owner.post("/products", {
        "title": title,
        "categoryId": category,
        "conditionDescription": description,
        "priceFen": price,
        "campus": owner.get("/me/profile")["campus"],
        "deliveryArea": area,
        "imageIds": [image_id],
    })
    return item["productId"]


def send(user, chat, message):
    sent = user.post("/conversations/" + chat + "/messages",
                     {"clientMessageId": key(), "body": message})
    return chat + ":" + sent["messageId"]


def pay(buyer, order_id):
    endpoint = "/orders/" + order_id
    attempt = buyer.post(endpoint + "/attempts", {"requestKey": key()})
    # 支付未决只能查原号，不重新发起付款。
    for _ in range(15):
        if buyer.get(endpoint)["status"] == "PENDING_DELIVERY":
            return
        ensure(attempt["result"] == "PENDING", "请检查模拟支付配置与付款流水")
        sleep(1)
        attempt = buyer.post("/attempts/" + attempt["attemptId"] + "/check")
    raise RuntimeError("模拟付款未确认，保留原尝试 " + attempt["attemptId"])


def completed_sale(seller, buyer):
    pid = publish(seller, "《软件工程》教材 · 上学期用书", "K12", 6000, "software",
                  "九成新，封面右下角有轻微折痕，内页完整。")
    chat = buyer.post("/conversations", {"productId": pid})["conversationId"]
    send(buyer, chat, "请问内页有笔记吗？")
    send(seller, chat, "没有笔记，封面有折痕。我们现在可以在图书馆南门面交。")
    quote = buyer.post("/offers", {"productId": pid, "priceVersion": 1, "amountFen": 4500})
    endpoint = "/offers/" + quote["offerId"]
    counter = seller.post(endpoint + "/responses",
                          {"roundNo": quote["roundNo"], "action": "COUNTER", "amountFen": 4800})
    order = buyer.post(endpoint + "/accept",
                       {"roundNo": counter["roundNo"], "requestKey": key()})
    oid = order["orderId"]
    ensure(order["agreedFen"] == 4800, "成交金额与报价轮次不一致")
    pay(buyer, oid)
    url = "/orders/" + oid
    seller.post(url + "/delivery")
    buyer.post(url + "/receipt")
    buyer.post(url + "/reviews", {"rating": 5, "body": "面交准时，书本和描述一致。"})
    seller.post(url + "/reviews", {"rating": 5, "body": "当面核对仔细，沟通顺利。"})
    view = buyer.get(url)
    ensure(view["status"] == "COMPLETED" and len(view["reviews"]) == 2, "交付或互评未完成")
    print("已完成议价单", quote["offerId"], "订单", oid, "标价 60 元，第二轮成交 48 元，已互评")


def pending_dispute(seller, buyer, dispatcher):
    pid = publish(seller, "《高等数学》上册", "K11", 2600, "calculus",
                  "八成新，只有少量划线，页面完整。")
    chat = buyer.post("/conversations", {"productId": pid})["conversationId"]
    send(buyer, chat, "课后习题页齐全吗？")
    message_ref = send(seller, chat, "我翻过一遍了，没有缺页。")
    oid = buyer.post("/orders", {
        "productId": pid, "priceVersion": 1, "requestKey": key()
    })["orderId"]
    pay(buyer, oid)
    url = "/orders/" + oid
    seller.post(url + "/delivery")
    photo = buyer.upload(purpose="EVIDENCE", path=ASSETS / "notes.png")
    result = buyer.post("/cases", {
        "type": "TRADE", "targetRef": oid, "requestKey": key(),
        "reason": "核对实物时发现习题页有撕痕，部分习题缺失，申请退货退款。",
        "refs": [message_ref, photo],
    })
    cid = result["caseId"]
    ensure(result["locked"] and result["denied"] == 0, "案件锁或证据接收异常")
    seller.post("/cases/" + cid + "/evidence", {
        "statement": "买家指出后发现确有缺损，已当面收回书本，同意退款。", "refs": []
    })
    # 留在待分派阶段，便于使用任意一名管理员现场演示分派、改派及裁决。
    queue = dispatcher.get("/cases?scope=pending")
    ensure(any(c["caseId"] == cid for c in queue["items"]), "管理端没有收到待办案件")
    ensure(buyer.get(url)["locked"], "受理后未能锁定订单")
    print("待处理案件", cid, "订单", oid, "已锁定履约，可登录管理端分派核查")


def catalog(seller, first, second):
    ids = [
        publish(seller, "《软件工程》学习笔记", "K12", 1200, "software",
                "整理了用例、类图和组件设计的复习笔记，装订角有磨痕。"),
        publish(first, "护眼阅读台灯", "K31", 3200, "lamp",
                "可调角度，三档亮度均正常，底座有轻微划痕。", "教学楼大厅"),
        publish(second, "头戴式耳机", "K21", 7500, "headphones",
                "蓝牙连接正常，耳罩有轻微使用痕迹，附充电线。", "学生中心"),
        publish(seller, "三色中性笔套装", "K41", 800, "pens",
                "紫、绿、橙三支，均已试写，剩余墨量约八成。"),
        publish(first, "科学计算器", "K23", 3900, "calculator",
                "按键和屏幕显示正常，外壳背面有贴纸痕迹。", "教学楼大厅"),
        publish(second, "羽毛球拍和球", "K42", 4200, "racket",
                "球拍无裂痕，手胶有磨损，送一只练习球。", "体育馆门口"),
        publish(seller, "《高等数学》下册", "K11", 2400, "calculus",
                "书角轻微磨损，内页有铅笔标记，可以面交时核对。"),
    ]
    first.put("/me/favorites/" + ids[0], {"keep": True})
    first.put("/me/favorites/" + ids[2], {"keep": True})
    chat = first.post("/conversations", {"productId": ids[2]})["conversationId"]
    send(first, chat, "耳机能试戴一下吗？")
    send(second, chat, "可以，到学生中心见面时可以先试听。")
    first.post("/offers", {"productId": ids[2], "priceVersion": 1, "amountFen": 6500})
    visible = first.get("/products")["items"]
    ensure(set(ids) <= {p["productId"] for p in visible}, "存在未正常展示的示例商品")
    print("在售示例", len(ids), "件。耳机有一笔待响应的报价，未占用商品。")


def main():
    url = urlparse(BASE)
    ensure(url.scheme == "https" and url.hostname in {"localhost", "127.0.0.1", "::1"},
           "初始化仅限本机 HTTPS 演示服务")
    ensure(not Client().get("/products")["items"], "演示库已有商品，已停止以免重复创建。")
    seller = Client("demo101", "陈同学")
    first = Client("demo102", "林同学")
    second = Client("demo103", "周同学")
    dispatcher = Client("demo901")
    handler = Client("demo902")
    users = [seller, first, second, dispatcher, handler]
    try:
        ensure(all(u.get("/me/profile")["role"] == "ADMIN" for u in [dispatcher, handler]),
               "请先运行 bootstrap.sql 初始化两名管理员")
        for u in [seller, first, second]:
            ensure(not u.get("/me/products")["items"], "演示用户已有发布记录，停止重复初始化")
        seller.put("/me/profile", {"nickname": "陈同学", "campus": "东区"})
        first.put("/me/profile", {"nickname": "林同学", "campus": "西区"})
        second.put("/me/profile", {"nickname": "周同学", "campus": "南区"})
        completed_sale(seller, first)
        pending_dispute(seller, second, dispatcher)
        catalog(seller, first, second)
    finally:
        for u in users:
            u.delete("/sessions/current")


if __name__ == "__main__":
    main()
