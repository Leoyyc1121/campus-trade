"""商品与沟通的 HTTP 验收。仅在课程演示环境运行，保留生成的商品、消息及审计记录。"""
import os
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from io import BytesIO
from uuid import uuid4
from PIL import Image
from zlib import crc32, compress
from struct import pack
from urllib.parse import urlencode

from client import BASE, ApiError, Client


def rejected(code, action, *args):
    try:
        action(*args)
    except ApiError as e:
        assert e.code == code, (code, e.code)
    else:
        raise AssertionError(f"预期 {code}，请求却被接受")


def rows(client, path):
    """翻页时沿用原检索条件和查询标识。"""
    page = client.get(path)
    while True:
        assert len(page["items"]) <= 20
        yield from page["items"]
        if not page.get("nextCursor"):
            return
        args = {"page": page["page"] + 1, "queryId": page["queryId"], "cursor": page["nextCursor"]}
        page = client.get(path + ("&" if "?" in path else "?") + urlencode(args))


def sample_png(size):
    # 合规的 1×1 PNG，用辅助文本块精确控制文件总长。
    def chunk(name, payload=b""):
        return pack(">I", len(payload)) + name + payload + pack(">I", crc32(name + payload))
    header = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0))
    tail = chunk(b"IDAT", compress(b"\0\x22\x99\xCC")) + chunk(b"IEND")
    pad = size - len(header) - len(tail) - 12
    return header + chunk(b"tEXt", b"note\0" + b"X" * (pad - 5)) + tail


def raw_upload(user, data, purpose="LISTING"):
    return user.s.post(BASE + "/images", headers={"X-Request-Id": uuid4().hex},
                       files={"file": ("cover.png", data, "image/png")},
                       data={"purpose": purpose}, timeout=45)


def publish(seller, buyer):
    # 实际格式、5 MB 临界值、用途、所有权、张数上限、同图重复和封面顺序。
    maximum = 5 * 1024 * 1024
    limit = sample_png(maximum)
    assert len(limit) == maximum
    ok = raw_upload(seller, limit)
    assert ok.status_code == 200, ok.status_code
    first = ok.json()["data"]["imageId"]
    buf = BytesIO()
    Image.new("RGB", (32, 32), (46, 176, 82)).save(buf, format="JPEG")
    jpeg = buf.getvalue()
    # 文件名和 MIME 声称为 PNG，真实内容为 JPEG，以解码结果为准。
    actual = raw_upload(seller, jpeg)
    assert actual.status_code == 200
    jpeg_id = actual.json()["data"]["imageId"]
    assert seller.s.get(BASE + "/images/" + jpeg_id, timeout=10).headers["Content-Type"] == "image/jpeg"
    for data in (b"not an image", limit[:32], limit[:-12], jpeg[:-2], sample_png(maximum + 1)):
        error = raw_upload(seller, data)
        assert error.status_code == 422 and error.json()["field"] == "file", error.status_code
    assert raw_upload(seller, sample_png(128), "XYZ").status_code == 422
    assert buyer.s.get(BASE + "/images/" + first, timeout=10).status_code == 403
    title = "验收 ISBN-" + uuid4().hex[:12]
    draft = {"title": title, "categoryId": "K12", "priceFen": 6000, "campus": "东区",
             "conditionDescription": "九成新，少量划线", "deliveryArea": "图书馆南门", "imageIds": [first]}
    for bad in ({"categoryId": "K1"}, {"categoryId": "K999"}, {"title": "   "}, {"campus": "不存在"},
                {"priceFen": 0}, {"priceFen": 1.5}, {"priceFen": 10000000}, {"imageIds": []},
                {"imageIds": [first, first]}, {"imageIds": [first] * 7},
                {"imageIds": [buyer.upload()]}, {"imageIds": [seller.upload("EVIDENCE")]}):
        rejected("INVALID_FIELD", seller.post, "/products", {**draft, **bad})
    photos = [first, jpeg_id] + [seller.upload() for _ in range(4)]
    draft["imageIds"] = photos
    item = seller.post("/products", draft)
    pid = item["productId"]
    assert item["priceVersion"] == 1
    url = "/products/" + pid
    assert buyer.get(url)["imageIds"] == photos
    visitor = Client()
    assert visitor.get(url)["imageIds"] == photos
    rejected("SESSION_EXPIRED", visitor.put, "/me/favorites/" + pid, {"keep": True})
    assert buyer.s.get(BASE + "/images/" + first, timeout=15).content == limit
    rejected("INVALID_FIELD", seller.post, "/products", draft)
    rejected("FORBIDDEN", buyer.patch, url, {"priceFen": 1, "priceVersion": 1})
    seller.patch(url, {"imageIds": photos[::-1], "priceVersion": 1})
    assert buyer.get(url)["imageIds"] == photos[::-1]
    print(f"上传与发布边界通过  商品 {pid}  1 至 6 张、5 MB、顺序与归属")
    return pid, title, photos[-1]


def catalog(seller, buyer, other, admin, pid, title, cover):
    assert any(row["categoryId"] == "K1" for row in rows(buyer, "/categories"))
    assert any(row["categoryId"] == "K12" for row in rows(buyer, "/categories?parentId=K1"))
    query = {"keyword": title.lower(), "categoryId": "K1", "campus": "东区",
             "sort": "price", "minPriceFen": 6000, "maxPriceFen": 6000}

    def search(**changes):
        return list(rows(buyer, "/products?" + urlencode({**query, **changes})))

    result = search()
    assert [r["productId"] for r in result] == [pid]
    assert result[0]["coverId"] == cover
    assert not search(campus="西区") and not search(minPriceFen=0, maxPriceFen=5999)
    for invalid in ("minPriceFen=3&maxPriceFen=2", "page=0", "sort=nosort", "categoryId=unknown"):
        rejected("INVALID_FIELD", buyer.get, "/products?" + invalid)
    fav = "/me/favorites/" + pid
    for _ in range(2):
        assert buyer.put(fav, {"keep": True})["favorite"]
    assert buyer.get("/products/" + pid)["favorite"]
    lookup = lambda who: [r for r in rows(who, "/me/favorites") if r["productId"] == pid]
    assert len(lookup(buyer)) == 1 and not lookup(other)
    url = "/products/" + pid + "/visibility"
    rejected("FORBIDDEN", other.put, url, {"action": "HIDE"})
    seller.put(url, {"action": "HIDE"})
    hidden = "/me/products?visibility=UNLISTED&productId=" + pid
    assert seller.get(hidden)["items"][0]["visibility"] == "HIDDEN"
    rejected("INVALID_FIELD", admin.put, url, {"action": "RESTRICT"})
    admin.put(url, {"action": "RESTRICT", "reason": "核对描述"})
    rejected("CONFLICT", seller.put, url, {"action": "RESTORE"})
    assert not search() and not lookup(buyer)[0]["available"]
    assert seller.get(hidden)["items"][0]["visibility"] == "RESTRICTED"
    restricted = admin.get("/admin/products?visibility=RESTRICTED&productId=" + pid)["items"]
    assert len(restricted) == 1 and restricted[0]["sellerHidden"]
    rejected("FORBIDDEN", other.get, "/admin/products?productId=" + pid)
    admin.put(url, {"action": "UNRESTRICT", "reason": "核对无误"})
    assert not search()
    assert lookup(buyer)[0]["reason"] == "已下架"
    rejected("CONFLICT", other.get, "/products/" + pid)
    for _ in range(2):
        assert not buyer.put(fav, {"keep": False})["favorite"]
    assert not lookup(buyer)
    assert seller.put(url, {"action": "RESTORE"})["visible"]
    assert search()[0]["productId"] == pid
    assert not seller.get(hidden)["items"]
    print(f"T09 通过  {pid}  一级分类、重复收藏、先自主后治理下架、分别恢复")


def messaging(seller, buyer, other, pid):
    enter = {"productId": pid}
    chat = buyer.post("/conversations", enter)["conversationId"]
    assert chat == buyer.post("/conversations", enter)["conversationId"]
    base = "/conversations/" + chat
    history = base + "/messages"
    msg = {"clientMessageId": "M01", "body": "有划线吗？"}
    sent = buyer.post(history, msg)
    repeated = buyer.post(history, msg)
    assert sent["messageId"] == repeated["messageId"]
    rejected("REPLAY_CONFLICT", buyer.post, history, {**msg, "body": "重试时正文被改动"})
    rejected("FORBIDDEN", other.get, history)
    rejected("FORBIDDEN", other.post, history, msg)
    assert len(seller.get(history)["items"]) == 1
    cards = [r for r in rows(seller, "/me/conversations") if r["conversationId"] == chat]
    assert len(cards) == 1 and cards[0]["unread"] == 1
    notices = [r for r in rows(seller, "/me/notifications") if r["ref"] == chat and r["eventType"] == "MESSAGE"]
    assert len(notices) == 1 and notices[0]["eventId"] == sent["messageId"]
    seller.put("/me/notifications/" + notices[0]["eventId"] + "/read", {})
    assert seller.get(history)["unread"] == 0
    buyer.put(base + "/fold", {"folded": True})
    assert not any(r["conversationId"] == chat for r in rows(buyer, "/me/conversations"))
    assert any(r["conversationId"] == chat for r in rows(seller, "/me/conversations"))
    assert seller.get(history)["items"][0]["body"] == msg["body"]
    print(f"T10 通过  {chat}  消息 {sent['messageId']} 一条、提醒一次、单侧折叠")

    # 双方可重用相同的客户端号。跨页回复应按各自页内时间升序呈现。
    assert buyer.post("/conversations", enter)["conversationId"] == chat
    for i in range(1, 22):
        seller.post(history, {"clientMessageId": f"M{i:02}", "body": str(i)})
    newest = buyer.get(history)
    assert [r["body"] for r in newest["items"]] == [str(i) for i in range(2, 22)]
    seller.post(history, {"clientMessageId": "M22", "body": "新增"})
    older = buyer.get(history + "?" + urlencode({"queryId": newest["queryId"],
                                                 "cursor": newest["nextCursor"], "page": 2}))
    assert [r["body"] for r in older["items"]] == [msg["body"], "1"]
    assert not older["nextCursor"]
    visibility = "/products/" + pid + "/visibility"
    seller.put(visibility, {"action": "HIDE"})
    rejected("CONFLICT", other.post, "/conversations", enter)
    assert buyer.get(history)["items"][-1]["body"] == "新增"
    seller.put(visibility, {"action": "RESTORE"})
    print("会话续查通过  新消息不挤占原查询页，双方同号可独立发送，历史可查")


def quotes(seller, buyer, other, pid):
    args = {"productId": pid, "amountFen": 4500, "priceVersion": 1}
    for amount in (0, -1, 6001):
        rejected("INVALID_FIELD", buyer.post, "/offers", {**args, "amountFen": amount})
    offer = buyer.post("/offers", args)["offerId"]
    rejected("CONFLICT", buyer.post, "/offers", args)
    url = "/offers/" + offer + "/responses"
    counter = {"action": "COUNTER", "amountFen": 4800, "roundNo": 1}
    rejected("FORBIDDEN", other.post, url, counter)
    rejected("FORBIDDEN", buyer.post, url, counter)
    assert seller.post(url, counter)["roundNo"] == 2
    rejected("STALE_VERSION", seller.post, url, counter)
    assert not other.get("/me/offers?offerId=" + offer)["items"]
    assert buyer.post(url, {"roundNo": 2, "action": "REJECT"})["status"] == "REJECTED"
    done = seller.get("/me/offers?side=received&offerId=" + offer)["items"][0]
    assert [r["amountFen"] for r in done["rounds"]] == [4500, 4800]
    assert done["status"] == "REJECTED" and not done.get("orderId")
    print(f"议价边界通过  {offer}  轮次、金额、接收人、不可改写历史")


def concurrent_retries(seller, buyer, pid):
    # 两台设备同时发起相同操作，复用登录身份、隔离会话和请求号。
    other_device = Client("demo132")
    assert other_device.id == buyer.id

    def both(fn):
        barrier = Barrier(2)

        def submit(person):
            barrier.wait(timeout=10)
            return fn(person)

        with ThreadPoolExecutor(max_workers=2) as pool:
            return list(pool.map(submit, (buyer, other_device)))

    fav = "/me/favorites/" + pid
    for step in range(1, 4):
        buyer.put(fav, {"keep": False})
        answers = both(lambda c: c.put(fav, {"keep": True}))
        assert all(a["favorite"] for a in answers)
        assert sum(r["productId"] == pid for r in rows(buyer, "/me/favorites")) == 1
        conversations = both(lambda c: c.post("/conversations", {"productId": pid}))
        assert conversations[0] == conversations[1]
        chat = conversations[0]["conversationId"]
        path = "/conversations/" + chat + "/messages"
        message = {"clientMessageId": uuid4().hex, "body": f"并发重试 {step}"}
        keys = {buyer: uuid4().hex, other_device: uuid4().hex}
        sent = both(lambda c: c.post(path, message, keys[c]))
        assert sent[0] == sent[1]
        mid = sent[0]["messageId"]
        assert sum(m["messageId"] == mid for m in seller.get(path)["items"]) == 1
        assert sum(n["eventId"] == mid for n in rows(seller, "/me/notifications")) == 1
        print(f"并发 {step}  两个请求 {' '.join(keys.values())}  收藏 1 条，会话 {chat}，消息 {mid}，提醒 1 条")


def evidence(seller, buyer, other, admin, pid, title):
    chat = buyer.post("/conversations", {"productId": pid})["conversationId"]
    item = buyer.get("/conversations/" + chat + "/messages")["items"][-1]
    foreign = other.post("/conversations", {"productId": pid})["conversationId"]
    private = other.post(f"/conversations/{foreign}/messages",
                         {"clientMessageId": "M01", "body": "其他买家的独立咨询"})
    image = buyer.upload("EVIDENCE")
    wrong_owner = other.upload("EVIDENCE")
    attachment = BASE + "/images/" + image
    assert admin.s.get(attachment, timeout=10).status_code == 403
    report = buyer.post("/cases", {"type": "PRODUCT", "targetRef": pid, "reason": "请核对商品描述",
                                   "refs": [pid, chat + ":" + item["messageId"], image, wrong_owner,
                                            foreign + ":" + private["messageId"]], "requestKey": uuid4().hex})
    assert report["saved"] == 3 and report["deniedIndexes"] == [3, 4]
    path = "/cases/" + report["caseId"]
    assert buyer.s.get(attachment, timeout=10).status_code == 200
    assert seller.s.get(attachment, timeout=10).status_code == 200
    assert admin.s.get(attachment, timeout=10).status_code == 403
    assert other.s.get(attachment, timeout=10).status_code == 403
    assert buyer.post(path + "/evidence", {"refs": [image]})["deniedIndexes"] == [0]
    admin.put(path + "/handler", {"handlerId": admin.id})
    assert admin.s.get(attachment, timeout=10).status_code == 200
    # 资料更新后原有商品证据必须保持为提交时的内容。
    seller.patch("/products/" + pid, {"priceVersion": 1, "title": "补充说明 " + title})
    saved = {e["sourceType"]: e["content"] for e in admin.get(path)["evidence"]}
    assert set(saved) == {"IMAGE", "PRODUCT", "MESSAGE"}
    assert saved["PRODUCT"].startswith(title) and item["body"] in saved["MESSAGE"]
    assert saved["IMAGE"] == image
    admin.post(path + "/resolution", {"decision": "DISMISS", "reason": "核查后无违规"})
    assert admin.s.get(attachment, timeout=10).status_code == 200
    assert other.s.get(attachment, timeout=10).status_code == 403
    print(f"举证权限通过  {report['caseId']}  商品与会话固化，拒绝越权引用，承办及结案权限正确")


def run():
    if os.environ.get("CAMPUS_TEST_DB") != "isolated":
        raise RuntimeError("请在独立验收环境运行市场测试")
    seller, buyer, other, admin = [Client("demo" + n) for n in ("131", "132", "133", "902")]
    pid, title, cover = publish(seller, buyer)
    catalog(seller, buyer, other, admin, pid, title, cover)
    messaging(seller, buyer, other, pid)
    quotes(seller, buyer, other, pid)
    concurrent_retries(seller, buyer, pid)
    evidence(seller, buyer, other, admin, pid, title)


if __name__ == "__main__":
    run()
