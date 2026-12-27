package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库文档：运营 SOP、爆款拆解、平台投放规则等，供 RAG 检索。 */
@Data
@TableName("kb_doc")
public class KbDoc {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String content;
    private String source;
    private Integer chunks;
    private LocalDateTime createdAt;
}
