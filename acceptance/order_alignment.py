"""T07 × T12 联合验收。仅在隔离的测试数据库和专用模拟支付服务中单独运行。"""
import datetime as dt
import json
import os
import time

from client import BASE, ApiError, Client, product
from trade_test import CALLBACK, PAY, UTC8, attempt, detail, fails, log, paid, place, row, setting
from trade_test import external


def check_callback():
    if os.environ.get("CAMPUS_TEST_DB") != "isolated" or CALLBACK != BASE + "/callbacks/payments":
        raise RuntimeError("回调地址和隔离实例不一致")
    seller, buyer = Client("demo123"), Client("demo124")
    oid = place(buyer, product(seller))["orderId"]
    with setting("mode.txt", "MISMATCH"):
        fails({"AMOUNT_MISMATCH"}, lambda: attempt(buyer, oid))
        view = detail(buyer, oid)
        original, = view["attempts"]
        aid = original["attemptId"]
        assert view["status"] == "PENDING_PAYMENT" and original["result"] == "PENDING"
        assert attempt(buyer, oid)["attemptId"] == aid
        # 仅从模拟服务取回原流水，再向隔离平台重复推送。期间保持轮询看到的异常不变。
        with setting("mode.txt", "SUCCESS"):
            raw = external(PAY + "/mock/v1/payments/" + aid)
        for _ in range(3):
            answer = json.loads(external(CALLBACK, raw))["data"]
            assert answer["accepted"] and answer["status"] == "PENDING_DELIVERY"
    success = detail(buyer, oid)["attempts"][0]
    audit = row("SELECT actor_type,source_ref FROM audit_log WHERE object_type='ORDER' "
                f"AND object_id='{oid}' AND action='PENDING_DELIVERY'")
    log("T04-callback", order=oid, attempt=aid, mismatch=original.get("amountMismatch"),
        recovered=success["result"], actor=audit["actor_type"], source=audit["source_ref"])
    assert original.get("amountMismatch") and not success.get("amountMismatch")
    assert success["accepted"] and success["result"] == "SUCCESS"
    assert audit == {"actor_type": "SYSTEM", "source_ref": aid}


def check():
    if os.environ.get("CAMPUS_TEST_DB") != "isolated":
        raise RuntimeError("仅可在隔离验收环境运行")
    seller, buyer, admin = [Client("demo" + str(number)) for number in (121, 122, 901)]
    oid = paid(seller, buyer)
    path = "/orders/" + oid
    day = (dt.datetime.now(UTC8) + dt.timedelta(days=1)).date().isoformat()

    def propose(hm):
        return buyer.post(path + "/meetings", {
            "venue": "图书馆南门", "scheduledAt": day + "T" + hm + ":00+08:00"
        })

    def confirm(m):
        return seller.post("/meetings/" + m["meetingId"] + "/confirm", {"version": m["version"]})

    def count_notices():
        return int(row("SELECT COUNT(*) n FROM notification "
                       f"WHERE event_type='MEETING' AND target_id='{oid}'")["n"])

    first = propose("17:30")
    confirm(first)
    second = propose("18:00")
    confirm(second)
    try:
        confirm(first)
    except ApiError as exc:
        assert exc.code == "STALE_VERSION"
        stale = exc.result
    else:
        raise AssertionError("旧版预约不可再次确认")
    unrelated = Client("demo125")
    try:
        unrelated.post("/meetings/" + first["meetingId"] + "/confirm", {"version": 1})
    except ApiError as exc:
        assert exc.code == "FORBIDDEN" and "第 2 版" not in exc.result["message"]
    else:
        raise AssertionError("无关账号不能查询或确认预约")
    original = detail(buyer, oid)["meetings"]
    assert [m["status"] for m in original] == ["CONFIRMED", "REPLACED"]
    before = count_notices()

    case = buyer.post("/cases", {"type": "TRADE", "targetRef": oid, "reason": "双方确认实物与描述不符，取消面交"})
    case_path = "/cases/" + case["caseId"]
    admin.put(case_path + "/handler", {"handlerId": admin.id})
    fails({"LOCKED"}, lambda: propose("19:00"))
    decision = {"decision": "CANCEL_REFUND", "reason": "已核实未完成交付，按原流水退款"}
    with setting("mode.txt", "REFUND_PENDING"):
        ruling = admin.post(case_path + "/resolution", decision)
        fid = ruling["refundId"]
        check_path = "/refunds/" + fid + "/check"
        assert not admin.post(check_path)["closed"]
        pending = detail(seller, oid)
        assert pending["locked"] and pending["status"] == "CANCELLING"
        assert pending["meetings"] == original
        assert count_notices() == before

    for _ in range(30):
        if admin.post(check_path)["closed"]:
            break
        time.sleep(0.2)
    else:
        raise AssertionError("模拟退款未完成")
    for _ in range(3):
        assert admin.post(case_path + "/resolution", decision)["refundId"] == fid
        assert admin.post(check_path)["closed"]
    seller_view = detail(seller, oid)
    view = detail(buyer, oid)
    assert view["status"] == "CANCELLED" and not view["locked"] and view["cancelReason"] == "DECISION"
    assert len(view["refunds"]) == 1 and view["refunds"][0]["status"] == "SUCCESS"
    assert seller_view["meetings"] == view["meetings"]
    result = [m["status"] for m in view["meetings"]]
    log("T07-T12", order=oid, refund=fid, before=[m["status"] for m in original],
        after=result, meetingNotices=count_notices()-before, oldVersionMessage=stale["message"])
    assert result == ["CANCELLED", "REPLACED"], result
    assert stale.get("field") == "version" and "第 2 版" in stale["message"]
    for old, current in zip(original, view["meetings"]):
        for k in ("meetingId", "version", "venue", "scheduledAt", "proposerId"):
            assert current[k] == old[k]
    assert count_notices() == before + 2
    assert row("SELECT COUNT(DISTINCT recipient_id) n FROM notification "
               f"WHERE event_type='MEETING' AND target_id='{oid}'")["n"] == "2"
    assert row(f"SELECT COUNT(*) n FROM meeting WHERE order_id='{oid}' AND active_slot=2")["n"] == "0"
    assert row(f"SELECT source_ref FROM audit_log WHERE object_type='ORDER' AND object_id='{oid}' "
               "AND action='CANCELLED_DECISION'")["source_ref"] == fid
    assert row(f"SELECT source_ref FROM audit_log WHERE object_type='MEETING' AND object_id='{second['meetingId']}' "
               "AND action='CANCELLED'")["source_ref"] == oid
    fails({"CONFLICT"}, lambda: propose("19:00"))


if __name__ == "__main__":
    check()
    check_callback()
