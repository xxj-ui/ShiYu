package com.shanyangcode.infintechatagent.ai;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.junit.jupiter.api.Tag;

@SpringBootTest
@Tag("integration")
class AiChatServiceTest {

    @Resource
    private AiChat aiChat;

    @Test
    void testAiChatService(){
        String chat = aiChat.chat("1", "你好，你可以帮我做什么");
        System.out.println(chat);
    }
}