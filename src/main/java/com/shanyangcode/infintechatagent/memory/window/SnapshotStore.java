package com.shanyangcode.infintechatagent.memory.window;

/**
 * 窗口快照的底层键值存储。抽出来是为了让缓存逻辑（版本/指纹/过期）能脱离 Redis 单测，
 * 同时把"拒绝降级写"这条语义固定成一个契约。
 */
public interface SnapshotStore {

    /** 读原始值；不存在或读取失败返回 null（失败不抛异常，缓存故障不能影响回答） */
    String get(String key);

    /**
     * 写入，但已有更高版本时放弃。
     *
     * @param version 20 位定宽十进制版本号，同时作为比较依据与值的前缀
     * @return true 已写入；false 因已有更高版本而放弃
     */
    boolean setIfNotOlder(String key, String version, String value, long ttlSeconds);

    void delete(String key);
}
