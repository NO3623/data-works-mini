package com.dwm.catalog;

import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 元数据 60 秒缓存（TTL 来自 dwm.catalog.metadata-cache-ttl-sec）。
 * key 必须包含 connectionId + 对象；连接修改/删除由 ConnectionChangedEvent 触发失效。
 */
@Component
public class MetadataCache {

    private final ClockProvider clockProvider;
    private final DwmProperties properties;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public MetadataCache(ClockProvider clockProvider, DwmProperties properties) {
        this.clockProvider = clockProvider;
        this.properties = properties;
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        Instant now = clockProvider.now();
        Entry cached = entries.get(key);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return (T) cached.value();
        }
        T value = loader.get();
        long ttl = properties.getCatalog().getMetadataCacheTtlSec();
        entries.put(key, new Entry(value, now.plusSeconds(ttl)));
        return value;
    }

    /** 失效指定连接下的全部元数据缓存（连接修改/删除后调用）。 */
    public void invalidateConnection(Long connectionId) {
        if (connectionId == null) {
            return;
        }
        String prefix = "conn:" + connectionId + ":";
        entries.keySet().removeIf(key -> key.startsWith(prefix));
    }

    public void clear() {
        entries.clear();
    }

    public static String key(Long connectionId, String object) {
        return "conn:" + connectionId + ":" + object;
    }

    private record Entry(Object value, Instant expiresAt) {
    }
}
