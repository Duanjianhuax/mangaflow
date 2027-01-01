package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("script_version")
public class ScriptVersion {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long dramaId;
    private Integer versionNo;
    /** 剧本正文（分镜表结构）：JSON 数组，见 docs/script-schema.md */
    private String content;
    /** 生成时使用的提示词，保证可复现 */
    private String prompt;
    private String model;
    private Integer tokens;
    /** 1 = tokens 为估算值（上游未回 usage）；0 = 真实 usage */
    private Integer tokensEstimated;
    private Long createdBy;
    private LocalDateTime createdAt;
}
