package com.shanyangcode.infintechatagent.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 基础装配。
 *
 * <p>注意配置前缀：MP 的配置项是顶级的 {@code mybatis-plus.*}，<b>不是</b>
 * {@code spring.mybatis-plus.*}。写错位置不会报错，只会静默不生效。
 *
 * <p>这里<b>没有</b>注册分页插件 {@code PaginationInnerInterceptor}，两个原因：
 * <ul>
 *   <li>本方案的三个历史查询都是游标分页（{@code seq < ?}），而它生成的是
 *       {@code LIMIT ? OFFSET ?}，语义冲突（见文档 7.4）；</li>
 *   <li>从 MP 3.5.9 起该插件被拆到独立模块 {@code mybatis-plus-jsqlparser}，
 *       为当前用不到的能力多引一个 SQL 解析器不划算。</li>
 * </ul>
 * 阶段二做运营后台的会话列表（{@code Page<T>}）时，再引
 * {@code com.baomidou:mybatis-plus-jsqlparser:3.5.18} 并在此注册拦截器。
 */
@Configuration
@MapperScan("com.shanyangcode.infintechatagent.persist.mapper")
public class MybatisPlusConfig {
}
