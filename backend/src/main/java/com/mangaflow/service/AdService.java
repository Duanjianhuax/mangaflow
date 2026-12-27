package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.cache.CacheService;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.AdCampaign;
import com.mangaflow.entity.DayAgg;
import com.mangaflow.entity.PlatformAgg;
import com.mangaflow.mapper.AdCampaignMapper;
import com.mangaflow.mapper.AdDailyStatMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 投流看板：多平台 ROI 汇总。
 * 缓存策略：按「天数」维度缓存 5 分钟——看板是典型读多写少，且允许 5 分钟延迟。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdService {

    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final AdDailyStatMapper statMapper;
    private final AdCampaignMapper campaignMapper;
    private final CacheService cacheService;

    public Dtos.DashboardVO dashboard(int days) {
        int d = Math.min(Math.max(days, 1), 90);
        String key = "ad:dashboard:" + d;
        Dtos.DashboardVO cached = cacheService.get(key, Dtos.DashboardVO.class);
        if (cached != null) {
            return cached;
        }
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(d - 1L);

        List<DayAgg> dayAggs = statMapper.sumByDay(from, to);
        List<PlatformAgg> platformAggs = statMapper.sumByPlatform(from, to);

        BigDecimal spend = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        long conversions = 0;
        long impressions = 0;
        long clicks = 0;
        List<Dtos.DayPoint> trend = new ArrayList<>();
        for (DayAgg a : dayAggs) {
            BigDecimal s = nz(a.getSpend());
            BigDecimal r = nz(a.getRevenue());
            spend = spend.add(s);
            revenue = revenue.add(r);
            conversions += a.getConversions() == null ? 0 : a.getConversions();
            trend.add(new Dtos.DayPoint(a.getStatDate().toString(), s, r, ratio(r, s),
                    a.getConversions() == null ? 0 : a.getConversions()));
        }

        List<Dtos.PlatformStat> platforms = new ArrayList<>();
        for (PlatformAgg p : platformAggs) {
            impressions += p.getImpressions() == null ? 0 : p.getImpressions();
            clicks += p.getClicks() == null ? 0 : p.getClicks();
            BigDecimal s = nz(p.getSpend());
            BigDecimal r = nz(p.getRevenue());
            platforms.add(new Dtos.PlatformStat(p.getPlatform(), s, r, ratio(r, s),
                    p.getImpressions() == null ? 0 : p.getImpressions(),
                    p.getClicks() == null ? 0 : p.getClicks(),
                    p.getConversions() == null ? 0 : p.getConversions(),
                    percent(p.getClicks(), p.getImpressions()),
                    percent(p.getConversions(), p.getClicks())));
        }

        Dtos.Kpi kpi = new Dtos.Kpi(spend, revenue, ratio(revenue, spend), conversions,
                conversions == 0 ? BigDecimal.ZERO : spend.divide(BigDecimal.valueOf(conversions), 2, RoundingMode.HALF_UP),
                percent(clicks, impressions),
                impressions == 0 ? BigDecimal.ZERO
                        : spend.multiply(BigDecimal.valueOf(1000)).divide(BigDecimal.valueOf(impressions), 2, RoundingMode.HALF_UP));

        Dtos.DashboardVO vo = new Dtos.DashboardVO(kpi, trend, platforms);
        cacheService.set(key, vo, CACHE_TTL);
        return vo;
    }

    public List<AdCampaign> campaigns() {
        return campaignMapper.selectList(Wrappers.<AdCampaign>lambdaQuery().orderByDesc(AdCampaign::getId));
    }

    private BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        if (denominator == null || denominator.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        return numerator.divide(denominator, 2, RoundingMode.HALF_UP);
    }

    private BigDecimal percent(Long numerator, Long denominator) {
        if (numerator == null || denominator == null || denominator == 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(numerator).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }
}
