package com.tinyrag.db;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("app_users")
public class UserRow {
    @TableId public String id;
    public String name;
    public String email;
    public String passwordHash;
    public String role;
}
