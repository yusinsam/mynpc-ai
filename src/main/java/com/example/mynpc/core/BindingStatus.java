package com.example.mynpc.core;

/**
 * INVARIANT 沒載入的區塊只能回 UNKNOWN，不得當成失效（否則玩家一走遠就跳假警報）。
 * 一個綁定點（站位、床）現在能不能用（core 純 Java）。
 * 區塊沒載入時一律是 UNKNOWN，不能說成失效：看不到不等於壞了。
 */
public record BindingStatus(State state, String reason) {
    public enum State { NONE, OK, INVALID, OCCUPIED, UNKNOWN }

    public static final BindingStatus NONE = new BindingStatus(State.NONE, "");
    public static final BindingStatus OK = new BindingStatus(State.OK, "");
    public static final BindingStatus UNKNOWN = new BindingStatus(State.UNKNOWN, "");

    public static BindingStatus invalid(String reason) {
        return new BindingStatus(State.INVALID, reason);
    }

    public static BindingStatus occupied(String who) {
        return new BindingStatus(State.OCCUPIED, who == null || who.isBlank() ? "別人" : who);
    }

    /** 需要玩家處理的狀態。 */
    public boolean broken() {
        return state == State.INVALID || state == State.OCCUPIED;
    }

    /** 場所頁用的短字，狀態放最前面，窄視窗被截斷時也看得到。 */
    public String label(String what) {
        return switch (state) {
            case NONE -> what + "未指定";
            case OK -> what + "已綁定";
            case INVALID -> what + "已失效：" + reason;
            case OCCUPIED -> what + "被" + reason + "占用";
            case UNKNOWN -> what + "太遠，暫時看不到";
        };
    }
}
