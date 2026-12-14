package com.shanyangcode.infintechatagent.tool;

import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import com.shanyangcode.infintechatagent.persist.service.ProfileService;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 用户档案卡工具。
 *
 * <p>写入完全由模型自主决定：什么算"关于用户的长期信息"是语义判断，规则式抽取准确率太低。
 * 后端负责三件事：kind 归并与白名单、敏感信息拒绝、单轮写入次数上限。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ProfileTool {

    private final ProfileService profileService;
    private final MemoryProperties memoryProperties;

    @Tool("""
            保存或更新一条用户偏好。只能在用户明确表达过自己的偏好时调用，
            包括：希望怎么被称呼、答复风格、沟通偏好、忌讳话题、语言与用词习惯。
            不要保存本轮问题的内容、不要保存推断信息、不要保存密码与联系方式
            （订单相关联系方式由工单承载）。
            """)
    public String saveProfile(
            @P("类别，取值只能是：称呼 / 答复风格 / 沟通偏好 / 忌讳 / 语言用词") String kind,
            @P("内容，一句话，例如「称呼我王女士」「回答尽量简短，先说结论」") String content) {

        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "保存失败：缺少会话上下文，请直接回答用户";
        }
        int limit = memoryProperties.getProfile().getMaxWritesPerTurn();
        if (!ctx.canWriteProfile(limit)) {
            log.info("档案卡本轮写入达上限 session={} limit={}", ctx.getSessionId(), limit);
            return "本轮已保存 " + limit + " 条，达到上限；请基于已有信息继续回答";
        }

        ProfileService.WriteResult result = profileService.save(
                ctx.getUserId(), kind, content, ctx.getUserMessageId());
        if (result.ok()) {
            ctx.incrementProfileWrites();
        }
        log.info("Tool 调用 save_profile session={} kind={} ok={} msg={}",
                ctx.getSessionId(), kind, result.ok(), result.message());
        return result.message();
    }

    @Tool("删除一条已保存的用户长期信息；用户明确要求忘记某事时调用。")
    public String deleteProfile(@P("类别，取值只能是：称呼 / 答复风格 / 沟通偏好 / 忌讳 / 语言用词") String kind) {
        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "删除失败：缺少会话上下文";
        }
        ProfileService.WriteResult result = profileService.delete(ctx.getUserId(), kind);
        log.info("Tool 调用 delete_profile session={} kind={} ok={}", ctx.getSessionId(), kind, result.ok());
        return result.message();
    }

    @Tool("列出当前已保存的用户长期信息；用户问「你还记得我什么」时调用。")
    public String listProfile() {
        TurnContext ctx = TurnContextHolder.get();
        if (ctx == null) {
            return "读取失败：缺少会话上下文";
        }
        List<UserProfileEntity> items = profileService.list(ctx.getUserId());
        if (items.isEmpty()) {
            return "当前没有任何已保存的用户信息";
        }
        StringBuilder sb = new StringBuilder("已保存的用户信息：");
        for (UserProfileEntity item : items) {
            sb.append("\n- ").append(item.getKind()).append("：").append(item.getContent())
                    .append("（第 ").append(item.getRevision()).append(" 版）");
        }
        return sb.toString();
    }
}
