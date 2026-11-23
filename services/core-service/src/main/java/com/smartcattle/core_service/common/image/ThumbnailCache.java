package com.smartcattle.core_service.common.image;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Thumbnails already made, kept in memory up to a byte budget, the least recently used going first: a photo's
 * thumbnail is made once and then served without reading its picture from storage again. A key names the stored
 * object (its key holds the picture's digest, so it never changes) and the edge; access is checked before each read.
 */
@Component
public class ThumbnailCache {
    private final long budget;
    private long used;
    private final LinkedHashMap<String, byte[]> kept = new LinkedHashMap<>(64, 0.75f, true);

    public ThumbnailCache(@Value("${app.images.thumbnail-cache-bytes:33554432}") long budget) {
        this.budget = budget;
    }

    public synchronized byte[] get(String key) {
        return kept.get(key);
    }

    public synchronized void put(String key, byte[] bytes) {
        if (bytes == null || bytes.length > budget) return;
        byte[] before = kept.put(key, bytes);
        used += bytes.length - (before == null ? 0 : before.length);
        var oldest = kept.entrySet().iterator();
        while (used > budget && oldest.hasNext()) {
            Map.Entry<String, byte[]> gone = oldest.next();
            if (gone.getKey().equals(key)) continue;
            used -= gone.getValue().length;
            oldest.remove();
        }
    }
}
