package com.mangaflow.service;

import com.mangaflow.ai.gen.GenErrorCode;
import com.mangaflow.ai.rag.KbService;
import com.mangaflow.entity.AdCampaign;
import com.mangaflow.entity.AdDailyStat;
import com.mangaflow.entity.CharacterAsset;
import com.mangaflow.entity.Drama;
import com.mangaflow.entity.GenTask;
import com.mangaflow.entity.GenTaskAttempt;
import com.mangaflow.entity.SysUser;
import com.mangaflow.mapper.AdCampaignMapper;
import com.mangaflow.mapper.AdDailyStatMapper;
import com.mangaflow.mapper.CharacterAssetMapper;
import com.mangaflow.mapper.DramaMapper;
import com.mangaflow.mapper.GenTaskAttemptMapper;
import com.mangaflow.mapper.GenTaskMapper;
import com.mangaflow.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 演示数据初始化：首次启动灌入账号、漫剧、角色、任务、30 天投放数据与知识库语料。
 * 幂等：已有用户则跳过，避免重复插入。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private static final String WORKSPACE_DEMO = "演示工作区 · 漫剧一部";
    private static final List<String> PLATFORMS = List.of("抖音", "快手", "微信小程序", "番茄短剧");

    private final SysUserMapper userMapper;
    private final DramaMapper dramaMapper;
    private final CharacterAssetMapper characterMapper;
    private final GenTaskMapper taskMapper;
    private final GenTaskAttemptMapper attemptMapper;
    private final AdCampaignMapper campaignMapper;
    private final AdDailyStatMapper statMapper;
    private final PasswordEncoder passwordEncoder;
    private final KbService kbService;
    private final CreditService creditService;
    private final com.mangaflow.config.CreditProperties creditProps;

    @Override
    public void run(String... args) {
        if (userMapper.selectCount(null) > 0) {
            log.info("demo data exists, skip init");
            // B 期：给 B 期上线前就存在的老账号补发初始积分（幂等，已有 GRANT 则跳过）
            backfillGrants();
            // 重要：RAG 索引在内存中，进程重启即丢失。库里已有数据时也必须重建索引，
            // 否则会出现「库里有知识库文档，但检索永远返回空、AI 助手答不出引用」的线上问题。
            kbService.reindexFromDb();
            return;
        }
        log.info("initializing demo data for {}", WORKSPACE_DEMO);
        SysUser admin = user("admin", "123456", "运营管理员", "ADMIN");
        user("producer", "123456", "分镜制作人", "PRODUCER");
        user("buyer", "123456", "投流优化师", "BUYER");

        Drama d1 = drama("重生之我在顶楼签合同", "都市", "国漫赛璐璐", "PRODUCING", admin.getId(),
                "被合伙人踢出局的林晚，用三年前的一纸合同重回顶楼顶层。");
        Drama d2 = drama("暗夜回声", "悬疑", "韩系厚涂", "WRITING", admin.getId(),
                "连环失踪案背后，法医沈砚听见了死者最后的回声。");
        Drama d3 = drama("退婚后她成了首富", "甜宠", "日系线稿", "LAUNCHED", admin.getId(),
                "被退婚的苏禾，用三年把一纸协议做成了百亿生意。");

        character(d1, "林晚", "28岁，冷感精英，黑色高领+长款风衣，眼神冷静克制");
        character(d1, "顾北辰", "35岁，资本掌门人，深灰西装，笑面虎");
        character(d2, "沈砚", "30岁，法医，白大褂+银边眼镜，疲惫但目光锐利");
        character(d3, "苏禾", "26岁，创业新贵，米白针织+短发，笑容有攻击性");

        // 生成任务：覆盖各种状态，前端一进来就有内容
        for (int i = 0; i < 8; i++) {
            task(d1.getId(), "IMAGE", i % 3 == 0 ? "SUCCESS" : "SUCCESS",
                    "第" + (i + 1) + "镜 雨夜霓虹街头，冷调逆光，电影感构图", admin.getId());
        }
        task(d1.getId(), "VIDEO", "RUNNING", "第9镜 推近至主角侧脸，雨丝划过", admin.getId());
        task(d1.getId(), "VIDEO", "FAILED", "第10镜 铁笼拳场快速摇镜", admin.getId());
        // 一条不可重试的失败（鉴权失败）：用于演示「不可重试」灰字与 diagnosis 的 retryable=false
        taskFailedAuth(d1.getId(), "第11镜 天台边缘风吹衣角", admin.getId());
        task(d2.getId(), "IMAGE", "PENDING", "第1镜 解剖室冷白光，器械台特写", admin.getId());

        // 投放计划 + 30 天 * 4 平台 的日报
        String[] names = {"《重生》抖音起量", "《暗夜回声》快手测试", "《退婚后》微信小程序拉新", "《重生》番茄追投"};
        Long[] dramaIds = {d1.getId(), d2.getId(), d3.getId(), d1.getId()};
        for (int i = 0; i < PLATFORMS.size(); i++) {
            AdCampaign c = new AdCampaign();
            c.setDramaId(dramaIds[i]);
            c.setName(names[i]);
            c.setPlatform(PLATFORMS.get(i));
            c.setBudget(BigDecimal.valueOf(30000 + i * 10000L));
            c.setStatus(i == 2 ? "PAUSED" : "ON");
            c.setCreatedAt(LocalDateTime.now().minusDays(30));
            campaignMapper.insert(c);

            for (int day = 29; day >= 0; day--) {
                AdDailyStat s = new AdDailyStat();
                s.setCampaignId(c.getId());
                s.setDramaId(dramaIds[i]);
                s.setStatDate(LocalDate.now().minusDays(day));
                s.setPlatform(PLATFORMS.get(i));
                double base = 800 + i * 260 + (29 - day) * 18;
                BigDecimal spend = BigDecimal.valueOf(base).setScale(2, java.math.RoundingMode.HALF_UP);
                // 让 ROI 呈缓慢上升，便于讲「投手调优」的故事
                double roi = 0.85 + (29 - day) * 0.012 + ThreadLocalRandom.current().nextDouble(-0.08, 0.08);
                s.setSpend(spend);
                s.setRevenue(spend.multiply(BigDecimal.valueOf(roi)).setScale(2, java.math.RoundingMode.HALF_UP));
                s.setImpressions((long) (base * 46));
                s.setClicks((long) (base * 46 * (0.021 + ThreadLocalRandom.current().nextDouble(0.004))));
                s.setConversions((long) Math.max(1, s.getClicks() * (0.06 + ThreadLocalRandom.current().nextDouble(0.02))));
                s.setCompleteRate(BigDecimal.valueOf(38 + ThreadLocalRandom.current().nextDouble(12))
                        .setScale(2, java.math.RoundingMode.HALF_UP));
                statMapper.insert(s);
            }
        }

        // 知识库：运营 SOP / 投放规则 / 爆款拆解
        kbService.ingest("短剧投流起量 SOP",
                "冷启动阶段单计划预算控制在 3000 元以内，先跑 48 小时观察完播率。"
                        + "完播率低于 25% 说明前 3 秒钩子不够，优先改开头而不是加预算。"
                        + "点击率高于 3% 且转化成本低于 12 元时，可放量测试，每次加价幅度不超过 20%。"
                        + "ROI 连续两天低于 0.9 的计划应暂停，避免消耗账户权重。", "运营SOP");
        kbService.ingest("抖音 vs 快手 投放差异",
                "抖音用户更吃强冲突开头和人物爽感，前 3 秒必须出现身份反转或羞辱场景。"
                        + "快手用户偏好生活流与东北方言，节奏可略慢，但单集必须收在高潮前。"
                        + "抖音适合短周期高频起量，快手适合长线沉淀私域。"
                        + "同一部剧要按平台重剪开头，不要一套素材全平台通投。", "平台规则");
        kbService.ingest("AI 漫剧工业化生产流程",
                "标准流程：剧本分镜 → 角色设定固化 → 关键帧生成 → 视频生成 → 配音与剪辑 → 合规审核 → 投流。"
                        + "角色一致性靠三步：固定的角色提示词、固定 seed、参考图约束。"
                        + "单个 1 分钟漫剧约 40-60 个分镜，图片生成失败率控制在 5% 以内，视频生成需预留 3 倍重试额度。"
                        + "生成成本按 credits 核算，图片 1 credit/张，视频 5 credits/段。", "生产流程");

        log.info("demo data ready: admin/123456");
    }

    /** B 期：为已存在但无 GRANT 的老账号补发初始积分（幂等） */
    private void backfillGrants() {
        int n = 0;
        for (SysUser u : userMapper.selectList(null)) {
            if (u.getId() != null) {
                creditService.grantIfAbsent(u.getId(), creditProps.getGrantOnRegister(),
                        "REG-" + u.getId(), "注册赠送(回填)");
                n++;
            }
        }
        if (n > 0) {
            log.info("credits grant backfill checked for {} existing users", n);
        }
    }

    private SysUser user(String username, String rawPassword, String nickname, String role) {
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(rawPassword));
        u.setNickname(nickname);
        u.setRole(role);
        u.setWorkspaceId(1L);
        u.setCreatedAt(LocalDateTime.now());
        userMapper.insert(u);
        // 演示账号同样赠初始积分，保证开箱即有余额可扣（与注册口径一致）
        creditService.grant(u.getId(), creditProps.getGrantOnRegister(), "REG-" + u.getId(), "注册赠送(种子)");
        return u;
    }

    private Drama drama(String title, String genre, String style, String status, Long createdBy, String synopsis) {
        Drama d = new Drama();
        d.setWorkspaceId(1L);
        d.setTitle(title);
        d.setGenre(genre);
        d.setStyle(style);
        d.setStatus(status);
        d.setSynopsis(synopsis);
        d.setCoverUrl(placeholder("/covers/" + d.getId() + ".svg"));
        d.setEpisodeCount(12);
        d.setCreatedBy(createdBy);
        d.setCreatedAt(LocalDateTime.now().minusDays(10));
        d.setUpdatedAt(LocalDateTime.now());
        d.setDeleted(0);
        dramaMapper.insert(d);
        return d;
    }

    private void character(Drama d, String name, String description) {
        CharacterAsset c = new CharacterAsset();
        c.setDramaId(d.getId());
        c.setName(name);
        c.setDescription(description);
        c.setPrompt("[" + d.getStyle() + "] " + name + "，" + description + "，全身立绘，干净背景");
        c.setSeed(Math.abs(name.hashCode()) % 100000);
        c.setRefImageUrl(placeholder("/covers/character-" + Math.abs(name.hashCode() % 500) + ".svg"));
        c.setCreatedAt(LocalDateTime.now());
        characterMapper.insert(c);
    }

    private void task(Long dramaId, String type, String status, String prompt, Long createdBy) {
        GenTask t = new GenTask();
        t.setDramaId(dramaId);
        t.setEpisodeNo(1);
        t.setType(type);
        t.setStatus(status);
        t.setPrompt(prompt);
        t.setParamsJson("{\"ratio\":\"9:16\",\"steps\":30,\"style\":\"manga\"}");
        t.setProvider("mock-gen");
        t.setCreditCost("VIDEO".equals(type) ? 5 : 1);
        t.setRetryCount(0);
        t.setCreatedBy(createdBy);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(ThreadLocalRandom.current().nextInt(5, 300)));
        if ("SUCCESS".equals(status)) {
            t.setFinishedAt(LocalDateTime.now().minusMinutes(1));
        }
        if ("FAILED".equals(status)) {
            t.setErrorMsg(GenErrorCode.AI_UPSTREAM_5XX.hint());
            t.setFinishedAt(LocalDateTime.now().minusMinutes(2));
        }
        taskMapper.insert(t);
        if ("SUCCESS".equals(status)) {
            // 演示种子：给已完成任务补一条成功 attempt，结果指向本地占位图（插入后才有 id）
            t.setResultUrl(placeholder("/placeholders/" + t.getId() + ".svg?type=" + type + "&p=seed"));
            taskMapper.updateById(t);
            GenTaskAttempt a = new GenTaskAttempt();
            a.setTaskId(t.getId());
            a.setAttemptNo(1);
            a.setProvider("mock-gen");
            a.setStatus("SUCCEEDED");
            a.setHttpStatus(200);
            a.setLatencyMs(0);
            a.setStartedAt(t.getCreatedAt());
            a.setFinishedAt(t.getFinishedAt());
            attemptMapper.insert(a);
        } else if ("FAILED".equals(status)) {
            GenTaskAttempt a = new GenTaskAttempt();
            a.setTaskId(t.getId());
            a.setAttemptNo(1);
            a.setProvider("mock-gen");
            a.setStatus("FAILED");
            a.setErrorCode(GenErrorCode.AI_UPSTREAM_5XX.name());
            a.setHttpStatus(502);
            a.setLatencyMs(0);
            a.setStartedAt(t.getCreatedAt());
            a.setFinishedAt(t.getFinishedAt());
            attemptMapper.insert(a);
        }
    }

    /** 本地占位图地址：不出外网，指向本服务 /covers 与 /placeholders 端点 */
    private static String placeholder(String path) {
        return path;
    }

    /** 演示用：一条因 AI_AUTH 失败、不可重试的任务，方便面试时展示「不可重试」的灰字与诊断 */
    private void taskFailedAuth(Long dramaId, String prompt, Long createdBy) {
        GenTask t = new GenTask();
        t.setDramaId(dramaId);
        t.setEpisodeNo(1);
        t.setType("IMAGE");
        t.setStatus("FAILED");
        t.setPrompt(prompt);
        t.setParamsJson("{\"ratio\":\"9:16\",\"steps\":30,\"style\":\"manga\"}");
        t.setProvider("mock-gen");
        t.setCreditCost(1);
        t.setRetryCount(0);
        t.setCreatedBy(createdBy);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(40));
        t.setErrorMsg(GenErrorCode.AI_AUTH.hint());
        t.setFinishedAt(LocalDateTime.now().minusMinutes(39));
        taskMapper.insert(t);
        GenTaskAttempt a = new GenTaskAttempt();
        a.setTaskId(t.getId());
        a.setAttemptNo(1);
        a.setProvider("mock-gen");
        a.setStatus("FAILED");
        a.setErrorCode(GenErrorCode.AI_AUTH.name());
        a.setHttpStatus(401);
        a.setLatencyMs(0);
        a.setStartedAt(t.getCreatedAt());
        a.setFinishedAt(t.getFinishedAt());
        attemptMapper.insert(a);
    }
}
