package com.shanyangcode.infintechatagent.tool;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class EmailTool {

    @Resource
    private JavaMailSender mailSender;

    // 从配置文件读取发件人，避免硬编码
    @Value("${spring.mail.username}")
    private String fromEmail;

    /** 发送纯文本邮件；参数含义见 {@code @P} 注解 */
    @Tool("给指定邮箱发送一封纯文本邮件，发出后不可撤回；仅在用户明确要求发邮件时调用。")
    public String sendEmail(
            @P("收件人邮箱，如 user@example.com") String targetEmail,
            @P("邮件标题") String subject,
            @P("邮件正文，纯文本") String content) {
        try {
            log.info("Tool 调用: 正在发送邮件 -> To: {}, Subject: {}", targetEmail, subject);
            
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromEmail);
            message.setTo(targetEmail);
            message.setSubject(subject);
            message.setText(content);

            mailSender.send(message);
            
            log.info("邮件发送成功");
            return "邮件已成功发送给 " + targetEmail;
        } catch (Exception e) {
            log.error("邮件发送失败", e);
            return "邮件发送失败: " + e.getMessage();
        }
    }
}