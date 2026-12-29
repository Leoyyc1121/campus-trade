package campus.trade;

import java.util.*;
import static campus.common.Support.map;

/** 同一条汇总查询产生两个统计口径，均取已生效的时间和金额。 */
public final class TradeStatistics {
    long soldCount, totalFen;
    final Map<CancelReason,Long> cancelledByReason = new EnumMap<>(CancelReason.class);
    private final TradeMapper mapper;
    private Map<String,Object> totals;
    private List<Map<String,Object>> byCategory;

    TradeStatistics(TradeMapper mapper) {
        this.mapper = mapper;
    }

    void aggregateCompleted(StatisticsQuery q) {
        totals = mapper.summary(q);
        soldCount = ((Number) totals.get("soldCount")).longValue();
        totalFen = ((Number) totals.get("totalFen")).longValue();
        if ("school".equals(q.scope)) byCategory = mapper.categories(q);
    }

    void aggregateCancelled(StatisticsQuery q) {
        if (totals == null) totals = mapper.summary(q);
        for (CancelReason reason : CancelReason.values()) {
            cancelledByReason.put(reason, ((Number) totals.get(reason.name())).longValue());
        }
    }

    Map<String,Object> fields() {
        var result = map("soldCount", soldCount, "totalFen", totalFen, "cancelledByReason", cancelledByReason);
        if (byCategory != null) result.put("byCategory", byCategory);
        return result;
    }
}
