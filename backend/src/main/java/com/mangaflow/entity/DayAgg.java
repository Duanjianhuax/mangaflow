package com.mangaflow.entity;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 按天聚合结果（看板折线图用）。 */
@Data
public class DayAgg {
    private LocalDate statDate;
    private BigDecimal spend;
    private BigDecimal revenue;
    private Long conversions;
}
