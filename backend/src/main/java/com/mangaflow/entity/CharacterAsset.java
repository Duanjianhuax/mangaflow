package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 角色资产：漫剧工业化的关键——让同一个角色在多集、多分镜里保持形象一致。
 */
@Data
@TableName("character_asset")
public class CharacterAsset {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long dramaId;
    private String name;
    /** 人设：性格、年龄、服饰、标志性特征 */
    private String description;
    /** 固化后的生图提示词（角色一致性靠它 + seed + 参考图） */
    private String prompt;
    private String refImageUrl;
    private Integer seed;
    private LocalDateTime createdAt;
}
