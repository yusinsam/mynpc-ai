package com.example.mynpc.core;

/** 一句對話。role 只用 "user"（玩家）或 "model"（NPC）；speaker 記說話者名字（多人守口用）。 */
public record Message(String role, String text, String speaker) {
    public Message(String role, String text) { this(role, text, ""); }
    public static Message user(String text) { return new Message("user", text == null ? "" : text, ""); }
    public static Message user(String text, String speaker) {
        return new Message("user", text == null ? "" : text, speaker == null ? "" : speaker);
    }
    public static Message model(String text) { return new Message("model", text == null ? "" : text, ""); }
}
