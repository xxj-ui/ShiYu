package com.shanyangcode.infintechatagent.business;

import com.shanyangcode.infintechatagent.business.model.OrderDetail;
import com.shanyangcode.infintechatagent.business.model.OrderSummary;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.business.model.TicketResult;
import com.shanyangcode.infintechatagent.business.model.TicketSummary;

import java.util.List;

/**
 * 上游业务能力的端口（Ports &amp; Adapters 的 Port）。
 *
 * <p>业务数据与业务动作都在上游主系统，本模块不持有任何业务表。工具层只依赖本接口：
 * <ul>
 *   <li>本轮实现：business.mock.MockBusinessGateway（读 data/mock 下的演示数据）</li>
 *   <li>上游就绪：新增 HTTP 实现，用 business.gateway=http 切换，工具签名与提示词不动</li>
 * </ul>
 *
 * <p><b>失败约定</b>：只在失败时抛 {@link BusinessException}，四类语义见 {@link BusinessFailure}。
 * 不要用 null 或空集合表达失败——那会让模型把"查不到"和"出错了"混为一谈。
 *
 * <p><b>作用域约定</b>：userId 是查询作用域，跨用户一律按"查不到"处理，
 * 不区分"不存在"与"无权访问"，避免泄露其他用户的数据是否存在。
 */
public interface BusinessGateway {

    /**
     * 查当前用户的订单摘要列表，按时间倒序。
     *
     * @param userId 调用方用户（由主系统传入，本模块视为可信）
     * @param days   只看最近多少天内下单的
     * @param limit  最多返回几条
     * @return 可能为空列表（没有订单不是错误）；字段见 {@link OrderSummary}
     */
    List<OrderSummary> listOrders(String userId, int days, int limit);

    /**
     * 按订单号取详情。
     *
     * @throws BusinessException 订单不存在或不属于该用户（{@link BusinessFailure#NOT_FOUND}）
     */
    OrderDetail getOrder(String userId, String orderId);

    /**
     * 按关键词查商品，名称或型号包含即命中；类目可选。
     *
     * @throws BusinessException 无命中（{@link BusinessFailure#NOT_FOUND}）
     */
    List<ProductInfo> queryProduct(String keyword, String category);

    /**
     * 创建工单，归属当前用户。
     *
     * @param orderId     关联订单号，可为空（如还没下单的咨询）
     * @param description 问题描述，由工具层保证非空
     * @param contact     回访联系方式，由工具层保证非空；对外展示时脱敏
     * @param priority    NORMAL / URGENT，URGENT 表示需要人工介入
     * @throws BusinessException 关联订单不属于该用户（{@link BusinessFailure#NOT_FOUND}）
     */
    TicketResult createTicket(String userId, String orderId, String description, String contact, String priority);

    /**
     * 按工单号查进度（含处理进度文字）。
     *
     * @throws BusinessException 工单不存在或不属于该用户（{@link BusinessFailure#NOT_FOUND}）
     */
    TicketResult queryTicket(String userId, String ticketNo);

    /**
     * 列出当前用户最近的工单摘要，按更新时间倒序。
     *
     * @param limit 最多返回几条
     * @return 可能为空列表（没有工单不是错误）
     */
    List<TicketSummary> listTickets(String userId, int limit);
}
