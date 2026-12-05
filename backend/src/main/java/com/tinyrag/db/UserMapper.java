package com.tinyrag.db;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

public interface UserMapper extends BaseMapper<UserRow> {
    @Select("SELECT * FROM app_users WHERE lower(email)=lower(#{email})")
    UserRow byEmail(String email);
}
