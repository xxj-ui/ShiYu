package com.shanyangcode.infintechatagent.business;

/**
 * 上游业务调用失败。
 *
 * <p>约定：业务网关的实现只在失败时抛本异常，工具层（BusinessTool）负责捕获并用
 * {@link #userFacingMessage()} 转成给模型看的文字。不能让异常冒泡——LangChain4j 1.1.0 的
 * ToolService 没有 try/catch（字节码验证），异常会一路到 GlobalExceptionHandler，
 * 用户只会看到「系统错误」，四类失败语义全丢。
 */
public class BusinessException extends RuntimeException {

    private final BusinessFailure failure;
    private final String subject;

    public BusinessException(BusinessFailure failure) {
        this(failure, null);
    }

    /**
     * @param subject 失败对象，如「订单」「商品」「工单」，用于把 NOT_FOUND 说得具体
     */
    public BusinessException(BusinessFailure failure, String subject) {
        super(failure.name() + (subject == null ? "" : "(" + subject + ")"));
        this.failure = failure;
        this.subject = subject;
    }

    public BusinessFailure failure() {
        return failure;
    }

    /** 给模型看的文案：模型据此决定重试 / 追问 / 转人工。 */
    public String userFacingMessage() {
        if (failure == BusinessFailure.NOT_FOUND) {
            return "未找到对应的" + (subject == null ? "记录" : subject);
        }
        return failure.defaultMessage();
    }
}
