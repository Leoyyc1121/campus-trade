package campus.trade;

import java.time.Instant;
import static campus.common.Support.*;

enum MeetingState { PENDING, CONFIRMED, REJECTED, WITHDRAWN, REPLACED, CANCELLED }

record MeetCommand(String orderId, String venue, Instant scheduledAt, int version, String proposerId) {}
record MeetingAction(String meetingId, int version, String action) {}

final class Meeting {
    public String meetingId, orderId, proposerId, venue;
    public Instant scheduledAt, updatedAt;
    public MeetingState status;
    public int version;
    MeetingState expectedStatus;

    static Meeting propose(MeetCommand cmd) {
        Meeting m = new Meeting();
        m.orderId = cmd.orderId();
        m.meetingId = id("M");
        m.version = cmd.version();
        m.venue = cmd.venue();
        m.proposerId = cmd.proposerId();
        m.scheduledAt = cmd.scheduledAt();
        m.updatedAt = now();
        field(m.scheduledAt.isAfter(m.updatedAt), "scheduledAt", "请选择未来的面交时间");
        m.status = MeetingState.PENDING;
        return m;
    }

    void confirm(String actor) {
        require(!proposerId.equals(actor), "FORBIDDEN", "提议人不能自行确认");
        field(scheduledAt.isAfter(now()), "scheduledAt", "原面交时间已过，请重新约定");
        transition(MeetingState.PENDING, MeetingState.CONFIRMED);
    }

    void reject(String actor) {
        require(!proposerId.equals(actor), "FORBIDDEN", "仅对方可拒绝提议");
        transition(MeetingState.PENDING, MeetingState.REJECTED);
    }

    void withdraw(String actor) {
        require(proposerId.equals(actor), "FORBIDDEN", "仅提议人可撤回");
        transition(MeetingState.PENDING, MeetingState.WITHDRAWN);
    }

    void replace(Meeting next) {
        require(orderId.equals(next.orderId) && version < next.version
                        && next.status == MeetingState.CONFIRMED, "STALE_VERSION", "预约版本已变化");
        transition(MeetingState.CONFIRMED, MeetingState.REPLACED);
    }

    void cancel(String actor) {
        require(actor != null, "FORBIDDEN", "仅订单当事人可取消预约");
        transition(MeetingState.CONFIRMED, MeetingState.CANCELLED);
    }

    /** 已生效的取消裁决使原约失效，不能把管理人员当作预约的一方。 */
    void cancelWithOrder(Order order) {
        require(orderId.equals(order.orderId) && order.status == OrderState.CANCELLED
                        && order.cancelReason == CancelReason.DECISION,
                "CONFLICT", "关联订单尚未按裁决取消");
        transition(MeetingState.CONFIRMED, MeetingState.CANCELLED);
    }

    private void transition(MeetingState from, MeetingState to) {
        require(status == from, "STALE_VERSION", "预约已更新，请刷新后再操作");
        expectedStatus = from;
        status = to;
        updatedAt = now();
    }
}
