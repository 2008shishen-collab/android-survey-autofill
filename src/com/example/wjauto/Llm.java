package com.example.wjauto;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 题库未命中时的大模型兜底模块（兼容 OpenAI Chat Completions 协议，默认 DeepSeek）。
 * 支持三次采样投票，票数不一致时自动升级推理模型。
 */
public class Llm {

    public static final String DEFAULT_ENDPOINT = "https://api.deepseek.com/chat/completions";
    public static final String DEFAULT_CHAT_MODEL = "deepseek-chat";
    public static final String DEFAULT_REASONER_MODEL = "deepseek-reasoner";

    private static final String SYSTEM =
            "你是一个精准的中文选择题答题助手。\n"
                    + "请严格按照以下规则作答：\n"
                    + "1) 只输出正确选项对应的字母串（如 B 或 ABCD），不要输出任何解释、标点或多余文字。\n"
                    + "2) 若用户提供了「参考资料」，优先以参考资料中的事实和数据为准。\n"
                    + "3) 单选题仅输出 1 个最符合题干要求的选项字母。\n"
                    + "4) 否定题（题干含「不包括」「不属于」「错误的是」「不是」等）请仔细甄别反选。\n"
                    + "5) 多选题请按 A-H 顺序连续输出所有正确选项字母。";

    private static final String[][] FEWSHOT = {
            {"标准大气压下，纯水的沸点是多少（）？", "A、50℃ B、100℃ C、150℃ D、200℃", "B"},
            {"以下哪些属于太阳系八大行星（）？【多选题】", "A、地球 B、火星 C、木星 D、月球", "ABC"},
    };

    public static String key(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        String k = sp.getString("apiKey", "");
        return k == null ? "" : k.trim();
    }

    public static String endpoint(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        String ep = sp.getString("apiBase", "");
        return ep == null || ep.trim().isEmpty() ? DEFAULT_ENDPOINT : ep.trim();
    }

    public static String chatModel(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        String m = sp.getString("chatModel", "");
        return m == null || m.trim().isEmpty() ? DEFAULT_CHAT_MODEL : m.trim();
    }

    public static String reasonerModel(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        String m = sp.getString("reasonerModel", "");
        return m == null || m.trim().isEmpty() ? DEFAULT_REASONER_MODEL : m.trim();
    }

    public static String material(Context ctx) {
        String m = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("material", "");
        return m == null ? "" : m;
    }

    /** payload: {"q":"题干","o":["A、xx","B、yy"],"m":true}  返回 "B" / "ABCDE" / "" */
    public static String answer(Context ctx, String payload) {
        String apiKey = key(ctx);
        if (apiKey.isEmpty()) return "";

        try {
            JSONObject p = new JSONObject(payload);
            String q = p.optString("q", "");
            JSONArray o = p.optJSONArray("o");
            boolean multi = p.optBoolean("m", false);
            List<String> opts = new ArrayList<>();
            if (o != null) for (int i = 0; i < o.length(); i++) opts.add(o.optString(i));

            String user = buildUser(q, opts, multi);
            String sys = SYSTEM + "\n\n" + fewshot();
            String ep = endpoint(ctx);
            String model = chatModel(ctx);
            String reasoner = reasonerModel(ctx);

            // 三票取多数；不一致时升级到推理模型（支持最多 8 个选项 A-H）
            int[] cnt = new int[8];
            String first = "";
            int votes = 0;
            for (int v = 0; v < 3; v++) {
                String c = chat(ep, apiKey, model, sys, user, 0.7);
                String ls = pickLetters(c == null ? "" : c);
                if (ls.isEmpty()) continue;
                if (first.isEmpty()) first = ls;
                votes++;
                for (char ch : ls.toCharArray()) {
                    int idx = ch - 'A';
                    if (idx >= 0 && idx < 8) cnt[idx]++;
                }
            }
            String letters = null;
            int bestCnt = 0;
            for (int i = 0; i < 8; i++) if (cnt[i] > bestCnt) bestCnt = cnt[i];
            if (votes >= 2 && bestCnt >= 2) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < 8; i++) if (cnt[i] >= 2) sb.append((char) ('A' + i));
                letters = sb.length() > 0 ? sb.toString() : first;
            }
            if ((letters == null || letters.isEmpty()) && !reasoner.isEmpty()) {
                String c = chat(ep, apiKey, reasoner, sys, user, 0.0);
                letters = pickLetters(c == null ? "" : c);
            }
            if (letters == null) return "";

            // 仅保留当前题目中真实存在的选项字母
            StringBuilder sb = new StringBuilder();
            for (char c : letters.toCharArray()) {
                for (String op : opts) {
                    if (!op.isEmpty() && Character.toUpperCase(op.trim().charAt(0)) == c) {
                        if (sb.indexOf(String.valueOf(c)) < 0) sb.append(c);
                        break;
                    }
                }
            }
            if (sb.length() == 0) return "";
            if (!multi && sb.length() > 1) return String.valueOf(sb.charAt(0));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String fewshot() {
        StringBuilder sb = new StringBuilder("示例：\n");
        for (String[] f : FEWSHOT) {
            sb.append("题干：").append(f[0]).append("\n选项：").append(f[1])
                    .append("\n答案：").append(f[2]).append("\n---\n");
        }
        return sb.toString();
    }

    private static String buildUser(String q, List<String> opts, boolean multi) {
        StringBuilder sb = new StringBuilder();
        sb.append("题干：").append(q).append("\n选项：");
        for (String s : opts) sb.append(s).append("  ");
        sb.append("\n题型：").append(multi ? "多选题（可能多个正确）" : "单选题（只有一个正确）");
        sb.append("\n只输出字母").append(multi ? "，多选按 A-H 顺序连写" : "").append("。");
        return sb.toString();
    }

    private static String pickLetters(String s) {
        String up = s.toUpperCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < up.length(); i++) {
            char c = up.charAt(i);
            if (c >= 'A' && c <= 'H' && sb.indexOf(String.valueOf(c)) < 0) sb.append(c);
            if (sb.length() >= 8) break;
        }
        return sb.toString();
    }

    private static String chat(String endpoint, String key, String model, String system, String user, double temp) {
        HttpURLConnection c = null;
        try {
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", system));
            msgs.put(new JSONObject().put("role", "user").put("content", user));
            JSONObject body = new JSONObject()
                    .put("model", model)
                    .put("messages", msgs)
                    .put("temperature", temp)
                    .put("max_tokens", 200);

            c = (HttpURLConnection) new URL(endpoint).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(12000);
            c.setReadTimeout(30000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + key);
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.close();

            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            if (code != 200) return null;

            JSONObject resp = new JSONObject(sb.toString());
            return resp.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content").trim();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
