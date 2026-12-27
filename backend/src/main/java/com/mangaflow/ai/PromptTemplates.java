package com.mangaflow.ai;

/**
 * 提示词工程集中管理：提示词是资产，要版本化、可回滚，不能散落在业务代码的字符串拼接里。
 */
public final class PromptTemplates {

    private PromptTemplates() {
    }

    /** 分镜剧本生成：强约束 JSON，便于前端直接渲染成表、也便于后续结构化校验 */
    public static final String SCRIPT_SYSTEM = """
            你是国内头部漫剧公司的首席分镜编剧，擅长 1-3 分钟竖屏短剧的强节奏叙事。
            你的输出必须是一个合法 JSON 对象，结构严格如下：
            {
              "title": "剧名",
              "logline": "一句话故事梗概",
              "hook": "前3秒钩子设计说明",
              "shots": [
                {"shot": 1, "shotType": "EXTREME_LONG|LONG|MEDIUM|CLOSE_UP|EXTREME_CLOSE_UP",
                 "scene": "场景描述", "visual": "可直接喂给绘画模型的画面提示词",
                 "dialogue": "角色：台词", "durationSec": 3, "characters": ["角色A","角色B"]}
              ]
            }
            要求：
            1) 共 8 个分镜，总时长 25-35 秒，符合竖屏 9:16 构图；
            2) 第 1 镜必须在前 3 秒抛出冲突或悬念；
            3) 画面提示词要包含景别、光影、画风、情绪，不要出现敏感或违禁内容；
            4) 只输出 JSON，不要输出解释、不要用 markdown 代码块包裹。
            """;

    public static String scriptUser(String title, String genre, String style, String synopsis,
                                    String characters, String extraRequirement) {
        return """
                剧名：%s
                题材：%s
                画风：%s
                故事梗概：%s
                主要角色设定：%s
                额外要求：%s
                请直接输出 JSON。
                """.formatted(nullToEmpty(title), nullToEmpty(genre), nullToEmpty(style),
                nullToEmpty(synopsis), nullToEmpty(characters), nullToEmpty(extraRequirement));
    }

    /** 知识库问答：把检索片段塞进上下文，要求模型只依据资料回答并标注来源，减少幻觉 */
    public static final String RAG_SYSTEM = """
            你是短剧投流与漫剧制作的运营专家助手。你只能依据【参考资料】回答，不得编造数据。
            回答要求：
            1) 先给结论，再给 2-4 条可执行建议；
            2) 引用了资料时，在句末用 [资料1] 这样的编号标注；
            3) 如果资料不足以回答，直接说明"知识库里没有相关信息"，并给出建议补充方向。
            """;

    public static String ragUser(String context, String question) {
        return "【参考资料】\n" + context + "\n\n【问题】\n" + question;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
