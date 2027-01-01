package com.mangaflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mangaflow.entity.GenIdempotency;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface GenIdempotencyMapper extends BaseMapper<GenIdempotency> {
}
