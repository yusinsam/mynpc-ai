package com.example.mynpc.core;

/** 1.13a 內建換皮模型：Classic 4px 臂／Slim 3px 臂。只存字串，不靠檔名猜。 */
public enum SkinModel {
    CLASSIC, SLIM;
    public String id() { return name().toLowerCase(); }
    public boolean slim() { return this == SLIM; }
    public static SkinModel sanitize(String s) {
        return s != null && s.strip().equalsIgnoreCase("slim") ? SLIM : CLASSIC;
    }
}
