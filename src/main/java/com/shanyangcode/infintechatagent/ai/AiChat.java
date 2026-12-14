package com.shanyangcode.infintechatagent.ai;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.UserMessage;
import reactor.core.publisher.Flux;


//langchain的chat接口，通过工厂模式创建实现类

public interface AiChat {

    String chat(@MemoryId String memoryId, @UserMessage String prompt);

    Flux<String> streamChat(@MemoryId String memoryId, @UserMessage String prompt);
}
