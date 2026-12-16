package com.example.mynpc.platform.config;

import java.util.List;

/**
 * 1.5 關係模板預設（config/mynpc/relations/*.json 的一條有向邊）。
 * to="*" 是情報站萬用邊，生成當下展開成對每個已知模板的邊，活體不存 *。
 */
public record RelationPreset(String from, String to, int affinity, String type,
                             List<String> tags, String note) {
    public RelationPreset clamped() {
        return new RelationPreset(
                from == null ? "" : from.strip(),
                to == null ? "" : to.strip(),
                Math.max(-100, Math.min(100, affinity)),
                type == null ? "" : type.substring(0, Math.min(20, type.length())),
                tags == null ? List.of() : List.copyOf(tags.subList(0, Math.min(4, tags.size()))),
                note == null ? "" : note.substring(0, Math.min(120, note.length())));
    }
}
