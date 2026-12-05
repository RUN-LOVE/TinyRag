package com.tinyrag.db;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.time.OffsetDateTime;

public interface TokenMapper {
    @Insert("INSERT INTO auth_tokens(token_hash,user_id,expires_at) VALUES(#{hash},#{userId},#{expiresAt})")
    void insert(@Param("hash") String hash, @Param("userId") String userId, @Param("expiresAt") OffsetDateTime expiresAt);

    @Select("SELECT user_id FROM auth_tokens WHERE token_hash=#{hash} AND expires_at > now()")
    String findUserId(String hash);

    @Delete("DELETE FROM auth_tokens WHERE token_hash=#{hash}")
    void delete(String hash);
}
