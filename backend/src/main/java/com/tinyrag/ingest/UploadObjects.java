package com.tinyrag.ingest;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

@Component
public class UploadObjects {
    static final String PREFIX = "minio:";
    private final MinioClient client;
    private final String bucket;
    private volatile boolean ready;

    public UploadObjects(@Value("${tinyrag.minio.endpoint}") String endpoint,
                         @Value("${tinyrag.minio.bucket}") String bucket,
                         @Value("${tinyrag.minio.access-key}") String access,
                         @Value("${tinyrag.minio.secret-key}") String secret) {
        this.bucket = bucket;
        this.client = MinioClient.builder().endpoint(endpoint).credentials(access, secret).build();
        client.setTimeout(TimeUnit.SECONDS.toMillis(3), 15000, 15000);
    }

    // 仅分片功能使用 MinIO。未启动对象存储时，原有本地文档仍可继续处理。
    private synchronized void ensureBucket() throws Exception {
        if (ready) return;
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            } catch (ErrorResponseException e) {
                if (!"BucketAlreadyOwnedByYou".equals(e.errorResponse().code())) throw e;
            }
        }
        ready = true;
    }

    public void put(String key, byte[] bytes) throws IOException {
        try {
            if (!ready) ensureBucket();
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1).build());
        } catch (Exception e) {
            throw new IOException("对象写入失败", e);
        }
    }

    public InputStream open(String key) throws IOException {
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) throw new java.io.FileNotFoundException();
            throw new IOException("对象读取失败", e);
        } catch (Exception e) {
            throw new IOException("对象读取失败", e);
        }
    }

    public void remove(String key) throws IOException {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (ErrorResponseException e) {
            if (!"NoSuchBucket".equals(e.errorResponse().code()) && !"NoSuchKey".equals(e.errorResponse().code())) {
                throw new IOException("对象删除失败", e);
            }
        } catch (Exception e) {
            throw new IOException("对象删除失败", e);
        }
    }
}
