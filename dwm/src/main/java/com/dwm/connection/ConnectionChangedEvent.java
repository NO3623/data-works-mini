package com.dwm.connection;

/** 连接被修改或删除时发布，供元数据缓存等只读模块失效本地缓存（connection 不反向依赖 catalog）。 */
public record ConnectionChangedEvent(Long connectionId) {
}
