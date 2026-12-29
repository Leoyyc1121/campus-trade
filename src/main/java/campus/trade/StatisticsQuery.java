package campus.trade;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import static campus.common.Support.*;

public final class StatisticsQuery {
    final String scope, userId, categoryId;
    Instant fromTime, toTime;
    private final LocalDate from, to;

    StatisticsQuery(Map<String, Object> values) {
        scope = (String) values.get("scope");
        userId = (String) values.get("userId");
        categoryId = (String) values.get("categoryId");
        fromTime = (Instant) values.get("fromTime");
        toTime = (Instant) values.get("toTime");
        from = fromTime == null ? LocalDate.parse(values.get("from").toString()) : null;
        to = toTime == null ? LocalDate.parse(values.get("to").toString()) : null;
    }

    boolean validate(String user) {
        return fromTime != null && toTime != null && fromTime.isBefore(toTime)
                && (("school".equals(scope) && admin())
                || (("buy".equals(scope) || "sell".equals(scope)) && user.equals(userId)));
    }

    void normalizeInterval(ZoneId zone) {
        if (from != null) fromTime = from.atStartOfDay(zone).toInstant();
        if (to != null) toTime = to.plusDays(1).atStartOfDay(zone).toInstant();
    }
}
