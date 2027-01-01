package com.mangaflow.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 内置模拟大模型：没有 API Key 也能把「生成剧本 → 落库 → 前端流式渲染」整条链路跑通。
 * 输出遵循 docs/script-schema.md 的分镜 JSON 结构，直接落库，前端可直接渲染成表格。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "mock", matchIfMissing = true)
public class MockLlmClient implements LlmClient {

    private final ObjectMapper objectMapper;

    @Override
    public String providerName() {
        return "mock-llm";
    }

    @Override
    public String chat(String systemPrompt, String userPrompt) {
        // 模拟模型也要按角色区分：剧本场景输出分镜 JSON，问答场景输出带引用的运营建议
        if (systemPrompt != null && systemPrompt.contains("分镜编剧")) {
            return buildScript(userPrompt);
        }
        return buildAnswer(userPrompt);
    }

    /**
     * 模拟 RAG 作答：把检索到的资料首句抽出来做成结论 + 建议 + 引用编号，
     * 让「检索是否生效」在界面上肉眼可见（资料没命中时答案是空的，一眼能看出召回问题）。
     */
    private String buildAnswer(String userPrompt) {
        String context = userPrompt == null ? "" : userPrompt;
        int idx = context.indexOf("【参考资料】");
        int qIdx = context.indexOf("【问题】");
        String refs = idx >= 0 ? context.substring(idx + 6, qIdx > idx ? qIdx : context.length()) : "";
        String question = qIdx >= 0 ? context.substring(qIdx + 4).trim() : "";

        List<String> points = new ArrayList<>();
        String[] blocks = refs.split("\\[资料\\d+\\]");
        int no = 0;
        for (String block : blocks) {
            if (block.isBlank()) {
                continue;
            }
            no++;
            String clean = block.replaceAll("\\s+", " ").trim();
            // 去掉开头的资料标题行，取正文第一句
            int split = clean.indexOf(' ');
            String body = split > 0 && split < 30 ? clean.substring(split + 1) : clean;
            String firstSentence = body.split("[。；]")[0];
            if (firstSentence.length() > 70) {
                firstSentence = firstSentence.substring(0, 70) + "…";
            }
            points.add("- " + firstSentence + " [资料" + no + "]");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("结论：针对「").append(question).append("」，知识库里的可执行口径如下。\n\n");
        sb.append("可执行建议\n");
        points.forEach(p -> sb.append(p).append("\n"));
        sb.append("\n执行提醒：以上结论只基于检索到的 ").append(points.size())
                .append(" 段资料；如需覆盖更多平台，请补充对应平台的投放规则文档。");
        return sb.toString();
    }

    @Override
    @SneakyThrows
    public LlmUsage streamChat(String systemPrompt, String userPrompt, Consumer<String> onDelta) {
        String full = (systemPrompt != null && systemPrompt.contains("分镜编剧"))
                ? buildScript(userPrompt)
                : buildAnswer(userPrompt);
        // 按 14 字符切片模拟 token 流，让前端 SSE 打字机效果真实可感
        int step = 14;
        for (int i = 0; i < full.length(); i += step) {
            String piece = full.substring(i, Math.min(full.length(), i + step));
            onDelta.accept(piece);
            Thread.sleep(25);
        }
        // 模拟模型不产出真实 usage：返回 unknown，由调用方按内容估算并打 estimated=1
        return LlmUsage.unknown();
    }

    /** 根据提示词里的题材/角色，生成 8 个分镜（确定性输出，便于演示与回归测试） */
    @SneakyThrows
    public String buildScript(String prompt) {
        String genre = pick(prompt, "都市", "玄幻", "悬疑", "甜宠", "逆袭");
        String hero = pick(prompt, "林晚", "沈砚", "顾清和", "苏禾");
        String rival = pick(prompt, "顾北辰", "白露", "赵四爷", "陈默");

        String[] scenes = {
                "雨夜霓虹街头，主角独自撑着黑伞",
                "逼仄出租屋，桌上是泡面和一叠催债短信",
                "写字楼顶层会议室，落地窗外城市灯海",
                "地下拳场，人群嘶吼，铁笼泛着冷光",
                "旧工厂仓库，尘埃在光柱中浮动",
                "豪华宴会厅，水晶灯下觥筹交错",
                "天台边缘，风吹起衣角，城市在脚下",
                "清晨地铁站，人潮推着主角向前"
        };
        String[] lines = {
                "我说过，这一单我不会接。",
                "三年前你们把我踢出去的时候，怎么没想到今天？",
                "把合同放下，人可以先走。",
                "你以为你赢了？这只是第一集。",
                "别拿我妈的医药费来要挟我。",
                "这条项链，你从哪弄来的？",
                "从今天起，规则由我来定。",
                "下一站，我们重新开始。"
        };
        String[] shotTypes = {"EXTREME_LONG", "MEDIUM", "CLOSE_UP", "EXTREME_CLOSE_UP"};

        List<Map<String, Object>> shots = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Map<String, Object> shot = new LinkedHashMap<>();
            shot.put("shot", i + 1);
            shot.put("shotType", shotTypes[i % shotTypes.length]);
            shot.put("scene", scenes[i]);
            shot.put("visual", "[" + genre + "·" + "电影感构图] " + scenes[i] + "，冷暖对比光，浅景深，胶片颗粒");
            shot.put("dialogue", i % 2 == 0 ? hero + "：" + lines[i] : rival + "：" + lines[i]);
            shot.put("durationSec", 3 + (i % 3));
            shot.put("characters", List.of(hero, rival));
            shots.add(shot);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("title", hero + "·" + genre + "漫剧");
        result.put("logline", hero + "在" + scenes[0] + "被卷入一场关于" + rival + "的资本与身世漩涡。");
        result.put("hook", "第 3 秒必须出现冲突点：催债短信 + 神秘项链。");
        result.put("shots", shots);
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result);
    }

    private String pick(String prompt, String... candidates) {
        if (prompt == null || prompt.isEmpty()) {
            return candidates[0];
        }
        int h = Math.abs(prompt.hashCode());
        for (String c : candidates) {
            if (prompt.contains(c)) {
                return c;
            }
        }
        return candidates[h % candidates.length];
    }
}
