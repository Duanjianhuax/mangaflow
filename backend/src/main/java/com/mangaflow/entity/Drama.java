package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("drama")
public class Drama {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 多租户隔离键：所有业务查询必须带 workspaceId */
    private Long workspaceId;
    private String title;
    /** 都市 / 玄幻 / 悬疑 / 甜宠 */
    private String genre;
    /** 画风：国漫赛璐璐 / 韩系厚涂 / 日系线稿 */
    private String style;
    /** DRAFT / WRITING / PRODUCING / LAUNCHED */
    private String status;
    private String synopsis;
    private String coverUrl;
    private Integer episodeCount;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
}
