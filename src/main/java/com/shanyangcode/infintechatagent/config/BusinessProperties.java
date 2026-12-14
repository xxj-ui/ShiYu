package com.shanyangcode.infintechatagent.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * 业务工具与上游适配配置（openspec: add-business-tools）。
 *
 * <p>business.gateway 决定用哪个实现：mock（演示数据，上游未就绪时）或 http（真实接口，待实现）。
 */
@Configuration
@ConfigurationProperties(prefix = "business")
@Data
@Slf4j
public class BusinessProperties {

    /** 网关实现：mock / http */
    private String gateway = "mock";

    private static final Set<String> SUPPORTED_GATEWAYS = Set.of("mock", "http");

    private Mock mock = new Mock();

    @Data
    public static class Mock {
        /** 演示数据目录；相对路径以启动时的工作目录为基准 */
        private String dataPath = "./data/mock";
    }

    @PostConstruct
    public void init() {
        if (!SUPPORTED_GATEWAYS.contains(gateway)) {
            throw new IllegalStateException("business.gateway 只能是 " + SUPPORTED_GATEWAYS + "，当前为：" + gateway);
        }
        if (!"mock".equals(gateway)) {
            throw new IllegalStateException("business.gateway=" + gateway + " 尚未实现：上游接口就绪后新增 HttpBusinessGateway");
        }
        log.info("=== 业务工具配置已加载：gateway={}，mock.data-path={} ===", gateway, mock.getDataPath());
    }
}
