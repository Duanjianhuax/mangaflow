package com.mangaflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mangaflow.entity.AdDailyStat;
import com.mangaflow.entity.DayAgg;
import com.mangaflow.entity.PlatformAgg;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface AdDailyStatMapper extends BaseMapper<AdDailyStat> {

    /** 按天聚合：聚合下推到数据库，避免把明细拉进内存再算（数据量上来后是致命问题）。 */
    @Select("""
            SELECT stat_date, SUM(spend) AS spend, SUM(revenue) AS revenue, SUM(conversions) AS conversions
            FROM ad_daily_stat
            WHERE stat_date >= #{from} AND stat_date <= #{to}
            GROUP BY stat_date
            ORDER BY stat_date
            """)
    List<DayAgg> sumByDay(LocalDate from, LocalDate to);

    /** 按平台聚合：投放渠道对比。 */
    @Select("""
            SELECT platform,
                   SUM(spend) AS spend, SUM(revenue) AS revenue,
                   SUM(impressions) AS impressions, SUM(clicks) AS clicks, SUM(conversions) AS conversions
            FROM ad_daily_stat
            WHERE stat_date >= #{from} AND stat_date <= #{to}
            GROUP BY platform
            """)
    List<PlatformAgg> sumByPlatform(LocalDate from, LocalDate to);
}
