package com.shanyangcode.infintechatagent.business.mock;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.config.BusinessProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 读取 data/mock 下的演示数据（订单 / 商品 / 工单）。
 *
 * <p>启动时一次性加载进内存：不监听文件变化、不热加载，改数据需重启。
 *
 * <p>数据缺失或解析失败立即启动失败（fail fast）：静默降级成空列表会伪装成"业务查不到"，
 * 比启动报错难查得多。
 */
@Component
@ConditionalOnProperty(name = "business.gateway", havingValue = "mock", matchIfMissing = true)
@Slf4j
public class MockDataStore {

    /**
     * USE_BIG_DECIMAL_FOR_FLOATS：保住 JSON 里 199.00 的小数位，否则读出来是 199.0，
     * 客服话术会显示「¥199.0」。
     */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final List<MockOrder> orders;
    private final List<ProductInfo> products;
    private final List<MockTicket> tickets;

    public MockDataStore(BusinessProperties properties) {
        Path dir = Paths.get(properties.getMock().getDataPath());
        this.orders = read(dir.resolve("orders.json"), new TypeReference<List<MockOrder>>() { });
        this.products = read(dir.resolve("products.json"), new TypeReference<List<ProductInfo>>() { });
        this.tickets = read(dir.resolve("tickets.json"), new TypeReference<List<MockTicket>>() { });
        log.info("[业务Mock] 演示数据已加载：{}（订单 {} 条 / 商品 {} 条 / 工单 {} 条）",
                dir.toAbsolutePath().normalize(), orders.size(), products.size(), tickets.size());
    }

    public List<MockOrder> orders() {
        return orders;
    }

    public List<ProductInfo> products() {
        return products;
    }

    public List<MockTicket> tickets() {
        return tickets;
    }

    private static <T> T read(Path file, TypeReference<T> type) {
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("业务演示数据缺失：" + file.toAbsolutePath().normalize()
                    + "；检查 business.mock.data-path，或确认 data/mock 已随仓库提交");
        }
        try {
            return MAPPER.readValue(file.toFile(), type);
        } catch (IOException e) {
            throw new IllegalStateException("业务演示数据解析失败：" + file.toAbsolutePath().normalize(), e);
        }
    }
}
