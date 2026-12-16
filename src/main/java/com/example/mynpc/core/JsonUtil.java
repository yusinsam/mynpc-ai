package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 最小 JSON 工具：只處理「扁平物件」（值是字串或整數），夠 NpcData 和模型回覆用。
 * 不引入外部函式庫，避免 core 層有依賴。複雜巢狀 JSON（Gemini API 回覆）另外用 extractAllText 處理。
 */
public final class JsonUtil {
    private JsonUtil() {}

    /** 把字串跳脫成可以放進 JSON 引號裡的形式。 */
    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 解析扁平 JSON 物件，回傳 key -> 原始值（字串已還原跳脫，數字保留文字）。解析失敗回傳空 Map。 */
    public static Map<String, String> parseFlatObject(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        if (json == null) return out;
        int[] pos = {0};
        skipWs(json, pos);
        if (!consume(json, pos, '{')) return out;
        skipWs(json, pos);
        if (consume(json, pos, '}')) return out;
        while (pos[0] < json.length()) {
            skipWs(json, pos);
            String key = parseString(json, pos);
            if (key == null) return new LinkedHashMap<>();
            skipWs(json, pos);
            if (!consume(json, pos, ':')) return new LinkedHashMap<>();
            skipWs(json, pos);
            String value;
            if (peek(json, pos) == '"') {
                value = parseString(json, pos);
                if (value == null) return new LinkedHashMap<>();
            } else if (peek(json, pos) == '[' || peek(json, pos) == '{') {
                // 巢狀陣列/物件（例如模板的 mechanics 說明）：整段跳過，不進扁平 Map。
                if (!skipNested(json, pos)) return new LinkedHashMap<>();
                value = "";
            } else {
                int start = pos[0];
                while (pos[0] < json.length() && "-0123456789.truefalsenull".indexOf(json.charAt(pos[0])) >= 0) pos[0]++;
                value = json.substring(start, pos[0]);
            }
            out.put(key, value);
            skipWs(json, pos);
            if (consume(json, pos, '}')) break;
            if (!consume(json, pos, ',')) return new LinkedHashMap<>();
        }
        return out;
    }

    /** 抓出 "key": ["a","b"] 這種字串陣列（閒置台詞 idleLines 用）。找不到回空清單。 */
    public static List<String> parseStringArray(String json, String key) {
        List<String> out = new ArrayList<>();
        if (json == null) return out;
        String needle = "\"" + key + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return out;
        int[] pos = {idx + needle.length()};
        skipWs(json, pos);
        if (!consume(json, pos, ':')) return out;
        skipWs(json, pos);
        if (!consume(json, pos, '[')) return out;
        while (pos[0] < json.length()) {
            skipWs(json, pos);
            if (consume(json, pos, ']')) break;
            String v = parseString(json, pos);
            if (v == null) break;
            out.add(v);
            skipWs(json, pos);
            if (consume(json, pos, ']')) break;
            if (!consume(json, pos, ',')) break;
        }
        return out;
    }

    /** 從任意 JSON 文字中抓出所有 "text": "..." 的值並串起來（Gemini 回覆用）。 */
    public static String extractAllText(String json) {
        if (json == null) return "";
        StringBuilder sb = new StringBuilder();
        String needle = "\"text\"";
        int idx = 0;
        while (true) {
            idx = json.indexOf(needle, idx);
            if (idx < 0) break;
            int[] pos = {idx + needle.length()};
            skipWs(json, pos);
            if (consume(json, pos, ':')) {
                skipWs(json, pos);
                String v = parseString(json, pos);
                if (v != null) sb.append(v);
            }
            idx = pos[0];
        }
        return sb.toString();
    }

    /** 跳過一個巢狀 [..] 或 {..}（字串內的括號不算），成功回 true。 */
    private static boolean skipNested(String s, int[] pos) {
        int depth = 0;
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c == '"') {
                if (parseString(s, pos) == null) return false;
                continue;
            }
            pos[0]++;
            if (c == '[' || c == '{') depth++;
            else if (c == ']' || c == '}') {
                depth--;
                if (depth == 0) return true;
            }
        }
        return false;
    }

    private static char peek(String s, int[] pos) {
        return pos[0] < s.length() ? s.charAt(pos[0]) : '\0';
    }

    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    private static boolean consume(String s, int[] pos, char c) {
        if (peek(s, pos) == c) { pos[0]++; return true; }
        return false;
    }

    /** 解析一個 JSON 字串（含跳脫還原），失敗回傳 null。 */
    static String parseString(String s, int[] pos) {
        if (!consume(s, pos, '"')) return null;
        StringBuilder sb = new StringBuilder();
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (pos[0] >= s.length()) return null;
                char e = s.charAt(pos[0]++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (pos[0] + 4 > s.length()) return null;
                        try {
                            sb.append((char) Integer.parseInt(s.substring(pos[0], pos[0] + 4), 16));
                        } catch (NumberFormatException ex) { return null; }
                        pos[0] += 4;
                        break;
                    default: return null;
                }
            } else {
                sb.append(c);
            }
        }
        return null; // 沒有結尾引號
    }
}
