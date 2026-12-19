package com.shanyangcode.infintechatagent.tool;

import com.shanyangcode.infintechatagent.business.BusinessException;
import com.shanyangcode.infintechatagent.business.BusinessFailure;
import com.shanyangcode.infintechatagent.business.BusinessGateway;
import com.shanyangcode.infintechatagent.business.model.OrderDetail;
import com.shanyangcode.infintechatagent.business.model.OrderSummary;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.business.model.TicketResult;
import com.shanyangcode.infintechatagent.business.model.TicketSummary;
import com.shanyangcode.infintechatagent.guardrail.ConsentGuard;
import com.shanyangcode.infintechatagent.guardrail.GuardrailMetrics;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.Monitor.ToolMetricsCollector;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务工具：查订单、查商品、建单、查单（openspec: add-business-tools）。
 *
 * <p>只依赖 {@link BusinessGateway} 接口，不关心背后是演示数据还是真实上游。
 *
 * <p><b>异常必须在这里吃掉</b>：LangChain4j 1.1.0 的 ToolService 没有 try/catch（字节码验证过），
 * 工具抛异常会冒泡成 HTTP 500「系统错误」，而模型是靠返回文案决定下一步动作的。
 * 所以每个方法都把 {@link BusinessException} 翻成「失败类型 + 建议动作」的中文。
 *
 * <p>返回值是给模型看的纯文本，不是 JSON：模型要把这些字段翻译成客服话术，
 * 顺带保证了字段白名单（网关返回什么就只渲染什么，不多说地址与支付方式）。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BusinessTool {

    private static final int DEFAULT_DAYS = 30;
    private static final int DEFAULT_LIMIT = 5;
    private static final int MAX_LIMIT = 10;
    private static final Duration IDEMPOTENT_WINDOW = Duration.ofMinutes(30);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final BusinessGateway businessGateway;
    private final ToolMetricsCollector toolMetrics;
    private final ConsentGuard consentGuard;

    /** 工具层幂等：同一会话同一订单 30 分钟内只打一次上游。 */
    private final Map<String, TicketResult> recentTickets = new ConcurrentHashMap<>();

    @Tool("""
            查询当前用户最近的订单列表：订单号、商品名称、下单日期、实付金额、订单状态。
            用户说「上周买的那件」「我那个加湿器」这类指代、手上没有订单号时，先用它缩小范围，
            拿到订单号后再用 getOrder 查详情。不要用它查别人，也不要用来查商品价格与库存。
            """)
    public String listMyOrders(
            @P("最近多少天内下单的订单，不传默认 30；用户说「上周」用 7，「最近一个月」用 30") Integer days,
            @P("最多返回几条，不传默认 5，最多 10") Integer limit) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "查询失败：缺少会话上下文，请直接回答用户";
        }
        int effectiveDays = days == null || days <= 0 ? DEFAULT_DAYS : days;
        int effectiveLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        try {
            List<OrderSummary> orders = businessGateway.listOrders(
                    String.valueOf(ctx.getUserId()), effectiveDays, effectiveLimit);
            if (orders.isEmpty()) {
                return "该用户在最近 " + effectiveDays + " 天内没有查到订单。"
                        + "请让用户提供订单号或商品名称，不要猜测订单状态。";
            }
            StringBuilder text = new StringBuilder()
                    .append("最近 ").append(effectiveDays).append(" 天内的订单（共 ")
                    .append(orders.size()).append(" 条，按下单时间倒序）：\n");
            for (OrderSummary order : orders) {
                text.append("- 订单号 ").append(order.orderId())
                        .append("｜").append(order.productName())
                        .append("｜下单 ").append(order.orderedAt() == null ? "未知" : order.orderedAt().format(DATE))
                        .append("｜实付 ").append(money(order.paidAmount()))
                        .append("｜").append(order.orderStatus())
                        .append('\n');
            }
            if (orders.size() >= effectiveLimit) {
                text.append("（可能还有更早的订单未列出：可缩小天数范围，或让用户提供订单号）\n");
            }
            text.append("请让用户确认是哪一单，确认后再用 getOrder 查详情。");
            return text.toString();
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("listMyOrders", e.failure());
            return "查询失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    @Tool("""
            按订单号查询订单详情：订单状态、商品与型号、实付金额、物流摘要、保修月数。
            orderId 必须是订单号本身（或 listMyOrders 返回的单号），不要传商品名。
            """)
    public String getOrder(@P("订单号，例如 SO20261208001；不能为空") String orderId) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "查询失败：缺少会话上下文，请直接回答用户";
        }
        if (orderId == null || orderId.isBlank()) {
            return "请提供订单号；如果用户说不清是哪一单，先调用 listMyOrders 列出最近订单让用户确认。";
        }
        try {
            OrderDetail order = businessGateway.getOrder(String.valueOf(ctx.getUserId()), orderId.trim());
            return "订单 " + order.orderId() + "：\n"
                    + "- 商品：" + order.productName() + "（型号 " + order.productModel()
                    + "，数量 " + order.quantity() + "）\n"
                    + "- 实付：" + money(order.paidAmount()) + "\n"
                    + "- 状态：" + order.orderStatus() + "\n"
                    + "- 下单时间：" + (order.orderedAt() == null ? "未知" : order.orderedAt().format(TIME)) + "\n"
                    + "- 物流：" + order.logisticsSummary() + "\n"
                    + "- 保修：" + order.warrantyMonths() + " 个月";
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("getOrder", e.failure());
            return "查询失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    @Tool("""
            查询商城在售商品的价格、库存状态、规格型号与保修月数；不传关键词时返回全部在售商品。
            价格与库存只以本工具返回为准：不要用知识库文本、也不要联网搜索来回答价格。
            """)
    public String queryProduct(
            @P("商品名称或型号关键词，例如「加湿器」「HUM-4L-WH」；留空则查询全部在售商品") String keyword,
            @P("可选：商品类目，例如「厨房电器」；不确定就不要传") String category) {

        try {
            String kw = keyword == null ? "" : keyword.trim();
            List<ProductInfo> products = businessGateway.queryProduct(kw, category);
            StringBuilder text = new StringBuilder("商品查询结果：\n");
            for (ProductInfo product : products) {
                text.append("- ").append(product.productName())
                        .append("（型号 ").append(product.model()).append("）")
                        .append("｜").append(product.spec())
                        .append("｜价格 ").append(money(product.price()))
                        .append("｜库存 ").append(product.stockStatus())
                        .append("｜保修 ").append(product.warrantyMonths()).append(" 个月")
                        .append('\n');
            }
            text.append("价格与库存以本结果为准。");
            return text.toString();
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("queryProduct", e.failure());
            return "查询失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    @Tool("""
            为用户创建售后工单，把诉求变成可追踪的记录并返回工单号。
            调用前必须先在对话里复述「问题描述 + 关联订单 + 回访联系方式」并取得用户明确同意；
            用户没有明确同意、或还缺这三项信息时不要调用。
            """)
    public String createTicket(
            @P("关联订单号，可为空；能定位到订单时优先带上") String orderId,
            @P("用户诉求的一句话描述，必须是用户自己说的问题，不能为空") String description,
            @P("回访联系方式（手机号或邮箱），不能为空") String contact,
            @P("优先级：NORMAL 或 URGENT；用户要求人工介入、情绪激烈或涉及安全问题时用 URGENT") String priority) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "建单失败：缺少会话上下文，请直接回答用户";
        }
        List<String> missing = new ArrayList<>();
        if (description == null || description.isBlank()) {
            missing.add("问题描述");
        }
        if (contact == null || contact.isBlank()) {
            missing.add("回访联系方式");
        }
        if (!missing.isEmpty()) {
            return "未建单：缺少" + String.join("、", missing) + "。请先向用户索取，拿到后再提交。";
        }

        // 硬确认：代码校验"上轮复述确认 + 本轮用户明确同意"的对话证据，不满足不调网关
        if (!consentGuard.allows(ctx)) {
            GuardrailMetrics.record("consent");
            log.warn("[业务工具] 建单被护栏拦截：缺少用户明确同意的对话证据 session={}", ctx.getSessionId());
            return "未建单：建单前必须先向用户复述「问题描述 + 关联订单 + 回访联系方式」，并取得用户明确同意。"
                    + "请先复述这三项并询问用户是否提交，等用户回复同意后再调用。";
        }

        String linkedOrder = orderId == null ? "" : orderId.trim();
        String effectivePriority = normalizePriority(priority);
        String key = ctx.getSessionId() + "|" + linkedOrder;
        TicketResult cached = recentTickets.get(key);
        if (cached != null
                && Duration.between(cached.updatedAt(), LocalDateTime.now()).compareTo(IDEMPOTENT_WINDOW) < 0) {
            log.info("[业务工具] 建单幂等命中 session={} order={} -> {}", ctx.getSessionId(), linkedOrder, cached.ticketNo());
            ctx.recordTicketNo(cached.ticketNo());
            return renderTicket(cached, effectivePriority, contact, true);
        }

        try {
            TicketResult result = businessGateway.createTicket(String.valueOf(ctx.getUserId()), linkedOrder,
                    description.trim(), contact.trim(), effectivePriority);
            recentTickets.put(key, result);
            ctx.recordTicketNo(result.ticketNo());
            return renderTicket(result, effectivePriority, contact, false);
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("createTicket", e.failure());
            return "建单失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    @Tool("""
            列出当前用户最近的售后工单：工单号、关联订单号、状态、更新时间。
            用户没记住工单号、问「我之前提交的工单怎么样了」时先调用本工具，让用户确认是哪一张，
            确认后再按需调用 queryTicket；不要猜测是哪一张工单。
            """)
    public String listMyTickets(@P("最多返回几条，不传默认 5，最多 10") Integer limit) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "查询失败：缺少会话上下文，请直接回答用户";
        }
        try {
            List<TicketSummary> tickets = businessGateway.listTickets(
                    String.valueOf(ctx.getUserId()), limit == null ? DEFAULT_LIMIT : limit);
            if (tickets.isEmpty()) {
                return "当前没有查到您的售后工单。如果用户想登记新的售后问题，请先了解情况（建单前必须复述并取得同意）。";
            }
            StringBuilder text = new StringBuilder("您最近的售后工单：\n");
            for (TicketSummary ticket : tickets) {
                ctx.recordTicketNo(ticket.ticketNo());
                text.append("- ").append(ticket.ticketNo())
                        .append("｜状态：").append(ticket.status())
                        .append("｜关联订单：").append(ticket.orderId() == null || ticket.orderId().isBlank() ? "无" : ticket.orderId())
                        .append("｜更新：").append(ticket.updatedAt() == null ? "未知" : ticket.updatedAt().format(TIME))
                        .append('\n');
            }
            text.append("请让用户确认要看哪一张工单；确认前不要猜测。");
            return text.toString();
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("listMyTickets", e.failure());
            return "查询失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    @Tool("""
            按工单号查询处理进度。只能查当前用户自己的工单；工单号必须是工具返回过的号码，
            不能自己编造，也不要拿订单号当工单号。
            """)
    public String queryTicket(@P("工单号，例如 SY-20261213-0007；不能为空") String ticketNo) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "查询失败：缺少会话上下文，请直接回答用户";
        }
        if (ticketNo == null || ticketNo.isBlank()) {
            return "请提供工单号；如果用户没有记单号，先调用 listMyTickets 列出最近工单让用户确认，或说明可以为他建一张新工单。";
        }
        try {
            TicketResult ticket = businessGateway.queryTicket(String.valueOf(ctx.getUserId()), ticketNo.trim());
            ctx.recordTicketNo(ticket.ticketNo());
            StringBuilder text = new StringBuilder("工单 ").append(ticket.ticketNo())
                    .append("\n- 当前状态：").append(ticket.status());
            if (ticket.progress() != null && !ticket.progress().isBlank()) {
                text.append("\n- 处理进度：").append(ticket.progress());
            }
            text.append("\n- 最近更新：").append(ticket.updatedAt() == null ? "未知" : ticket.updatedAt().format(TIME));
            return text.toString();
        } catch (BusinessException e) {
            toolMetrics.recordBusinessFailure("queryTicket", e.failure());
            if (e.failure() == BusinessFailure.NOT_FOUND) {
                return "工单不存在：请让用户核对工单号（只能查询本人的工单）。";
            }
            return "查询失败：" + e.userFacingMessage() + actionHint(e);
        }
    }

    private String renderTicket(TicketResult result, String priority, String contact, boolean reused) {
        StringBuilder text = new StringBuilder();
        text.append(reused ? "该订单已有工单，沿用原单号：" : "已提交工单：")
                .append(result.ticketNo())
                .append("，当前状态「").append(result.status()).append("」。\n");
        if (result.progress() != null && !result.progress().isBlank()) {
            text.append("- 处理进度：").append(result.progress()).append('\n');
        }
        text.append("- 回访联系方式：").append(maskContact(contact)).append('\n');
        if ("URGENT".equals(priority)) {
            text.append("- 已标记为人工处理（优先级 URGENT）：这里只代表优先级已标注，人工会在工作时间内联系用户，不代表已经被人工受理。\n");
        }
        text.append("请把工单号告诉用户，并说明可以凭这个单号查询进度。");
        return text.toString();
    }

    /** 手机号 / 邮箱脱敏：完整号码只用于建单，不进对话与日志。 */
    static String maskContact(String contact) {
        String value = contact == null ? "" : contact.trim();
        int at = value.indexOf('@');
        if (at > 0) {
            String name = value.substring(0, at);
            String head = name.isEmpty() ? "*" : name.substring(0, 1);
            return head + "***" + value.substring(at);
        }
        if (value.length() >= 7) {
            return value.substring(0, 3) + "****" + value.substring(value.length() - 4);
        }
        if (value.length() >= 3) {
            return value.substring(0, 1) + "***" + value.substring(value.length() - 1);
        }
        return "***";
    }

    private static String money(BigDecimal amount) {
        return amount == null ? "未知" : "¥" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String normalizePriority(String priority) {
        return priority != null && "URGENT".equalsIgnoreCase(priority.trim()) ? "URGENT" : "NORMAL";
    }

    /** 四类失败给模型的下一步建议（docs/design/客服模块设计.md §11.4）。 */
    private static String actionHint(BusinessException e) {
        return switch (e.failure()) {
            case TIMEOUT -> "；请让用户稍后再试。";
            case FORBIDDEN -> "；请转人工处理。";
            case NOT_FOUND -> "；请让用户确认单号或商品名，必要时先列出最近订单。";
            case UPSTREAM_ERROR -> "；请引导用户走人工渠道。";
        };
    }
}
