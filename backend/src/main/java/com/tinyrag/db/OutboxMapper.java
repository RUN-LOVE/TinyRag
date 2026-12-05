package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface OutboxMapper extends BaseMapper<OutboxRow> {
    @Select("SELECT * FROM ingest_outbox WHERE state='PENDING' ORDER BY created_at LIMIT 20")
    List<OutboxRow> pending();

    @Update("UPDATE ingest_outbox SET state='PUBLISHED',published_at=now() WHERE id=#{id} AND state='PENDING'")
    int published(String id);
}
