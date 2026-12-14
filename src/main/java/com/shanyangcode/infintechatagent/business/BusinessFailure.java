package com.shanyangcode.infintechatagent.business;

/**
 * 上游业务调用失败的四类语义（设计见 docs/design/客服模块设计.md §11.4）。
 *
 * <p>模型是靠工具返回的文案决定下一步的（重试 / 追问 / 转人工），所以四类必须分开，
 * 笼统回一句"查询失败"会让模型只能道歉。
 */
public enum BusinessFailure {

    /** 上游超时：建议稍后重试。 */
    TIMEOUT("查询超时，可稍后重试"),

    /** 无权限：转人工。 */
    FORBIDDEN("无权限访问该类信息"),

    /** 查不到：向用户索取更准确的信息。 */
    NOT_FOUND("未找到对应记录"),

    /** 上游异常：给人工渠道。 */
    UPSTREAM_ERROR("服务暂不可用");

    private final String defaultMessage;

    BusinessFailure(String defaultMessage) {
        this.defaultMessage = defaultMessage;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
