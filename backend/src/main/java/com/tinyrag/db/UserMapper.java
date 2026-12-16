package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface UserMapper extends BaseMapper<UserRow> {
    @Select("SELECT * FROM app_users WHERE lower(email)=lower(#{email})")
    UserRow byEmail(String email);

    // 显示名允许重复。最多取两条就能判断是否需要用户改用邮箱确认身份。
    @Select("""
            SELECT id, name, email FROM app_users
            WHERE name = #{name} OR lower(email) = lower(#{email})
            LIMIT 2
            """)
    List<MemberAccount> findMemberAccounts(@Param("name") String name, @Param("email") String email);

    record MemberAccount(String id, String name, String email) {
    }
}
