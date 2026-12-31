package com.mangaflow.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 演示模式（app.ai.provider=mock）下的本地占位图：不依赖任何外部图床，进程内合成一张 SVG。
 * MockGenProvider 返回 /placeholders/{taskId}.svg，前端 &lt;img src&gt; 直接加载这张图。
 *
 * 注意：这是真实上游缺位时的显式演示兜底，不是「伪造经网关」——URL 指向本机 /placeholders，
 * 一眼可见是占位产物（图上有 DEMO 字样），不会被误认作真实生成结果。
 */
@RestController
public class PlaceholderController {

    @GetMapping(value = "/placeholders/{id}.svg", produces = "image/svg+xml")
    public void placeholder(@PathVariable String id,
                            @RequestParam(defaultValue = "IMAGE") String type,
                            @RequestParam(required = false) String p,
                            HttpServletResponse resp) throws IOException {
        resp.setContentType("image/svg+xml");
        resp.setHeader("Cache-Control", "no-store");
        String label = (p == null || p.isBlank()) ? ("任务 " + id) : p;
        String svg = svg(id, type, label);
        resp.getOutputStream().write(svg.getBytes(StandardCharsets.UTF_8));
    }

    /** 漫剧封面 / 角色参考图的本地占位：种子数据不再指向外部图床 */
    @GetMapping(value = "/covers/{name}.svg", produces = "image/svg+xml")
    public void cover(@PathVariable String name, HttpServletResponse resp) throws IOException {
        resp.setContentType("image/svg+xml");
        resp.setHeader("Cache-Control", "no-store");
        String svg = svg(name, "COVER", name);
        resp.getOutputStream().write(svg.getBytes(StandardCharsets.UTF_8));
    }

    private String svg(String id, String type, String label) {
        // 只需一张可辨识的占位图：深色背景 + DEMO 角标 + 任务号与提示词摘要
        String safeLabel = escape(label);
        String safeType = escape(type);
        return """
                <svg xmlns="http://www.w3.org/2000/svg" width="720" height="1280" viewBox="0 0 720 1280">
                  <defs>
                    <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
                      <stop offset="0" stop-color="#1f2937"/>
                      <stop offset="1" stop-color="#111827"/>
                    </linearGradient>
                  </defs>
                  <rect width="720" height="1280" fill="url(#g)"/>
                  <rect x="0" y="0" width="720" height="64" fill="#f59e0b"/>
                  <text x="24" y="42" font-family="monospace" font-size="28" fill="#111827">DEMO · 本地占位图</text>
                  <text x="360" y="560" text-anchor="middle" font-family="sans-serif" font-size="120" fill="#374151">%s</text>
                  <text x="360" y="720" text-anchor="middle" font-family="monospace" font-size="40" fill="#9ca3af">task #%s</text>
                  <text x="360" y="800" text-anchor="middle" font-family="sans-serif" font-size="30" fill="#6b7280">%s</text>
                  <text x="360" y="1220" text-anchor="middle" font-family="sans-serif" font-size="26" fill="#4b5563">AI_PROVIDER=mock · 未接真实图像模型</text>
                </svg>
                """.formatted(safeType, escape(id), safeLabel);
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
