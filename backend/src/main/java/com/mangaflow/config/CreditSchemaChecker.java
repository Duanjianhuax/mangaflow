package com.mangaflow.config;

import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动自检：credits 相关表不存在时 fail-fast，报「请先执行 db/migrate-b2.sql」，
 * 不许带着空表跑起来（那样扣费会静默失效）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CreditSchemaChecker {

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void check() {
        requireTable("credit_ledger");
        requireTable("gen_idempotency");
        requireTable("recon_daily");
        requireColumn("script_version", "tokens_estimated");
        log.info("credits schema check passed (credit_ledger / gen_idempotency / recon_daily / script_version.tokens_estimated)");
    }

    private void requireTable(String table) {
        try {
            jdbcTemplate.queryForObject("SELECT 1 FROM " + table + " LIMIT 1", Integer.class);
        } catch (Exception e) {
            // 空表 queryForObject 会抛 EmptyResultDataAccessException，那说明表存在但没数据 —— 是正常的
            if (!isEmptyResult(e)) {
                throw new BizException(ResultCode.CREDIT_SCHEMA_MISSING,
                        "缺少积分相关表 " + table + "，请先执行 db/migrate-b2.sql");
            }
        }
    }

    private void requireColumn(String table, String column) {
        try {
            jdbcTemplate.queryForObject("SELECT " + column + " FROM " + table + " LIMIT 1", Integer.class);
        } catch (Exception e) {
            if (!isEmptyResult(e)) {
                throw new BizException(ResultCode.CREDIT_SCHEMA_MISSING,
                        "缺少列 " + table + "." + column + "，请先执行 db/migrate-b2.sql");
            }
        }
    }

    private boolean isEmptyResult(Exception e) {
        return e instanceof org.springframework.dao.EmptyResultDataAccessException;
    }
}
