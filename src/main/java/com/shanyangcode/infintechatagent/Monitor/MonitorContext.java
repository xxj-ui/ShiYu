package com.shanyangcode.infintechatagent.Monitor;

import java.io.Serial;
import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;


@Data
@Builder
@AllArgsConstructor
public class MonitorContext implements Serializable {

    private String requestId;
    private Long sessionId;
    private Long userId;
    private Long startTime;
    /** 本轮链路的父 span（不序列化）：模型回调线程上挂 llm span 时当父节点用 */
    private transient io.micrometer.tracing.Span traceParent;

    @Serial
    private static final long serialVersionUID = 1L;
}