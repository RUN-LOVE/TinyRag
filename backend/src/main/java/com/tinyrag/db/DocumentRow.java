package com.tinyrag.db;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

@TableName("documents")
public class DocumentRow {
    @TableId public String id;
    public String workspaceId;
    public String uploaderId;
    public String name;
    public String kind;
    public Long sizeBytes;
    public String sha256;
    public String storagePath;
    public String status;
    public Integer chunkCount;
    public Long processingAttempt;
    public Integer retryCount;
    public String errorMessage;
    public OffsetDateTime createdAt;
}
