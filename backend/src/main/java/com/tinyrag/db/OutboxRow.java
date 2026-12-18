package com.tinyrag.db;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("ingest_outbox")
public class OutboxRow {
    @TableId public String id;
    public String documentId;
    public String state;
    public Long expectedAttempt;
    public String failureId;
    public Integer sourcePartition;
}
