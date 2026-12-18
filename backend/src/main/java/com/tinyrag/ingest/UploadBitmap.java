package com.tinyrag.ingest;

import com.tinyrag.db.UploadSession;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Component
class UploadBitmap {
    // 原子设置位和有效期，避免进程在 SETBIT 后中断留下永久键。
    private static final DefaultRedisScript<Long> MARK = new DefaultRedisScript<>("""
            redis.call('SETBIT', KEYS[1], ARGV[1], ARGV[2])
            return redis.call('EXPIRE', KEYS[1], 86400)
            """, Long.class);
    private final StringRedisTemplate redis;

    UploadBitmap(StringRedisTemplate redis) {
        this.redis = redis;
    }

    private String key(UploadSession session) {
        return "tinyrag:upload:" + session.workspaceId() + ":" + session.uploaderId() + ":" + session.id();
    }

    void mark(UploadSession session, int index) {
        redis.execute(MARK, List.of(key(session)), Integer.toString(index), "1");
    }

    void clear(UploadSession session) {
        redis.delete(key(session));
    }

    void missing(UploadSession session, int index) {
        redis.execute(MARK, List.of(key(session)), Integer.toString(index), "0");
    }

    List<Integer> uploaded(UploadSession session, int count) {
        // 一次 GET 读取二进制位图。Redis 每个字节的首个偏移对应最高位。
        byte[] key = key(session).getBytes(StandardCharsets.UTF_8);
        byte[] bits = redis.execute((RedisCallback<byte[]>) c -> c.stringCommands().get(key));
        return decode(bits, count);
    }

    static List<Integer> decode(byte[] bits, int count) {
        List<Integer> done = new ArrayList<>();
        for (int i = 0; bits != null && i < count && i / 8 < bits.length; i++) {
            if ((bits[i / 8] & (128 >> (i % 8))) != 0) done.add(i);
        }
        return done;
    }
}
