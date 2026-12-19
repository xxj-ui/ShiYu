package com.shanyangcode.infintechatagent.business.mock;

import com.shanyangcode.infintechatagent.business.BusinessException;
import com.shanyangcode.infintechatagent.business.BusinessFailure;
import com.shanyangcode.infintechatagent.business.BusinessGateway;
import com.shanyangcode.infintechatagent.business.model.OrderDetail;
import com.shanyangcode.infintechatagent.business.model.OrderSummary;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.business.model.TicketResult;
import com.shanyangcode.infintechatagent.business.model.TicketSummary;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务网关的演示实现：数据来自 data/mock，规则与真实上游保持一致（作用域、四类失败、建单幂等）。
 *
 * <p>上游就绪后新增 HTTP 实现并把 business.gateway 改成 http 即可，本类可以整体删除。
 */
@Component
@ConditionalOnProperty(name = "business.gateway", havingValue = "mock", matchIfMissing = true)
@Slf4j
public class MockBusinessGateway implements BusinessGateway {

    /** 保留的订单号 / 工单号，用于验收失败文案（docs/design/客服模块设计.md §11.7）。 */
    private static final String SIMULATE_TIMEOUT = "SO-TIMEOUT";
    private static final String SIMULATE_FORBIDDEN = "SO-FORBIDDEN";
    private static final String SIMULATE_UPSTREAM = "SO-ERROR";

    private static final Duration IDEMPOTENT_WINDOW = Duration.ofMinutes(30);
    private static final int DEFAULT_DAYS = 30;
    private static final int DEFAULT_LIMIT = 5;
    private static final int MAX_LIMIT = 10;
    private static final int MAX_PRODUCT_HITS = 5;
    private static final Set<String> PRIORITIES = Set.of("NORMAL", "URGENT");
    private static final DateTimeFormatter TICKET_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    /** 新工单的初始处理进度 */
    private static final String INITIAL_PROGRESS = "已提交，等待客服受理";

    private final MockDataStore store;
    private final List<MockTicket> tickets;
    private final Map<String, TicketResult> recentCreations = new ConcurrentHashMap<>();
    private int ticketSequence;

    public MockBusinessGateway(MockDataStore store) {
        this.store = store;
        this.tickets = new ArrayList<>(store.tickets());
        this.ticketSequence = tickets.stream()
                .map(MockTicket::ticketNo)
                .mapToInt(MockBusinessGateway::ticketSeqOf)
                .max()
                .orElse(0);
        log.info("[业务Mock] 网关已就绪：订单 {} 条，商品 {} 条，工单 {} 条",
                store.orders().size(), store.products().size(), tickets.size());
    }

    @Override
    public List<OrderSummary> listOrders(String userId, int days, int limit) {
        int effectiveDays = days <= 0 ? DEFAULT_DAYS : days;
        int effectiveLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        LocalDateTime since = LocalDate.now().minusDays(effectiveDays).atStartOfDay();
        return store.orders().stream()
                .filter(o -> o.userId().equals(userId))
                .filter(o -> !o.orderedAt().isBefore(since))
                .sorted(Comparator.comparing(MockOrder::orderedAt).reversed())
                .limit(effectiveLimit)
                .map(MockBusinessGateway::toSummary)
                .toList();
    }

    @Override
    public OrderDetail getOrder(String userId, String orderId) {
        simulateFailure(orderId, "订单");
        MockOrder order = findOwnedOrder(userId, orderId);
        return new OrderDetail(
                order.orderId(),
                order.productName(),
                order.productModel(),
                order.quantity(),
                order.paidAmount(),
                order.orderStatus(),
                order.orderedAt(),
                order.logisticsSummary(),
                order.warrantyMonths());
    }

    @Override
    public List<ProductInfo> queryProduct(String keyword, String category) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String categoryFilter = category == null ? "" : category.trim();
        List<ProductInfo> hits = store.products().stream()
                .filter(p -> categoryFilter.isEmpty() || categoryFilter.equals(p.category()))
                .filter(p -> p.productName().toLowerCase(Locale.ROOT).contains(kw)
                        || p.model().toLowerCase(Locale.ROOT).contains(kw))
                .limit(MAX_PRODUCT_HITS)
                .toList();
        if (hits.isEmpty()) {
            throw new BusinessException(BusinessFailure.NOT_FOUND, "商品");
        }
        return hits;
    }

    @Override
    public TicketResult createTicket(String userId, String orderId, String description, String contact, String priority) {
        String linkedOrder = orderId == null ? "" : orderId.trim();
        if (!linkedOrder.isEmpty()) {
            findOwnedOrder(userId, linkedOrder);
        }

        String key = userId + "|" + linkedOrder;
        TicketResult existing = recentCreations.get(key);
        if (existing != null
                && Duration.between(existing.updatedAt(), LocalDateTime.now()).compareTo(IDEMPOTENT_WINDOW) < 0) {
            log.info("[业务Mock] 建单命中 {} 分钟幂等：{} -> {}", IDEMPOTENT_WINDOW.toMinutes(), key, existing.ticketNo());
            return existing;
        }

        String effectivePriority = PRIORITIES.contains(priority) ? priority : "NORMAL";
        LocalDateTime now = LocalDateTime.now();
        TicketResult result = new TicketResult(nextTicketNo(now), "待处理", INITIAL_PROGRESS, now);
        tickets.add(new MockTicket(userId, result.ticketNo(), linkedOrder, description, contact,
                result.status(), effectivePriority, INITIAL_PROGRESS, now));
        recentCreations.put(key, result);
        log.info("[业务Mock] 已建单：{} -> {}（priority={}）", key, result.ticketNo(), effectivePriority);
        return result;
    }

    @Override
    public TicketResult queryTicket(String userId, String ticketNo) {
        simulateFailure(ticketNo, "工单");
        return tickets.stream()
                .filter(t -> t.ticketNo().equals(ticketNo) && t.userId().equals(userId))
                .findFirst()
                .map(t -> new TicketResult(t.ticketNo(), t.status(), t.progress(), t.updatedAt()))
                .orElseThrow(() -> new BusinessException(BusinessFailure.NOT_FOUND, "工单"));
    }

    @Override
    public List<TicketSummary> listTickets(String userId, int limit) {
        int effectiveLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        return tickets.stream()
                .filter(t -> t.userId().equals(userId))
                .sorted(Comparator.comparing(MockTicket::updatedAt).reversed())
                .limit(effectiveLimit)
                .map(t -> new TicketSummary(t.ticketNo(), t.orderId(), t.status(), t.updatedAt()))
                .toList();
    }

    /** 作用域过滤：不存在与不属于当前用户一律按"查不到"处理，不泄露存在性。 */
    private MockOrder findOwnedOrder(String userId, String orderId) {
        return store.orders().stream()
                .filter(o -> o.orderId().equals(orderId) && o.userId().equals(userId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(BusinessFailure.NOT_FOUND, "订单"));
    }

    private void simulateFailure(String key, String subject) {
        if (SIMULATE_TIMEOUT.equals(key)) {
            log.info("[业务Mock] 命中失败模拟：超时（{}）", subject);
            throw new BusinessException(BusinessFailure.TIMEOUT);
        }
        if (SIMULATE_FORBIDDEN.equals(key)) {
            log.info("[业务Mock] 命中失败模拟：无权限（{}）", subject);
            throw new BusinessException(BusinessFailure.FORBIDDEN);
        }
        if (SIMULATE_UPSTREAM.equals(key)) {
            log.info("[业务Mock] 命中失败模拟：上游异常（{}）", subject);
            throw new BusinessException(BusinessFailure.UPSTREAM_ERROR);
        }
    }

    private synchronized String nextTicketNo(LocalDateTime now) {
        ticketSequence = ticketSequence + 1;
        return "SY-" + now.format(TICKET_DATE) + "-" + String.format("%04d", ticketSequence);
    }

    private static int ticketSeqOf(String ticketNo) {
        int dash = ticketNo == null ? -1 : ticketNo.lastIndexOf('-');
        if (dash < 0) {
            return 0;
        }
        try {
            return Integer.parseInt(ticketNo.substring(dash + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static OrderSummary toSummary(MockOrder order) {
        return new OrderSummary(
                order.orderId(),
                order.productName(),
                order.orderedAt().toLocalDate(),
                order.paidAmount(),
                order.orderStatus());
    }
}
