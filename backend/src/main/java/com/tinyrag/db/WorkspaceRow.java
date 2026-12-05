package com.tinyrag.db;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("workspaces")
public class WorkspaceRow {
    @TableId public String id;
    public String ownerId;
    public String name;
    public String description;
}
