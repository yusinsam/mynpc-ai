package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LocalSkinPolicyTest {
    private static byte[] png(int w, int h) throws Exception {
        var out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }

    @Test void ordinaryNamesPass() {
        for (String ok : new String[]{"knight.png", "我的騎士 2.PNG", "a-b_c.png"}) assertEquals(ok, LocalSkinPolicy.safeName(ok));
    }

    @Test void nothingOutsideTheFolder() {
        for (String bad : new String[]{null, "", ".png", "../options.txt", "../a.png", "..\\a.png", "/etc/a.png",
                "C:\\a.png", "sub/a.png", ".hidden.png", "a.png\n", "a\u0000.png", "a.jpg", "a.png.exe", " a.png",
                "x".repeat(80) + ".png"})
            assertEquals("", LocalSkinPolicy.safeName(bad), String.valueOf(bad));
    }

    @Test void onlySixtyFourSquarePng() throws Exception {
        assertEquals("", LocalSkinPolicy.problem(png(64, 64)));
        assertTrue(LocalSkinPolicy.problem(png(64, 32)).contains("64×32"));
        assertTrue(LocalSkinPolicy.problem(png(128, 128)).contains("128×128"));
        assertTrue(LocalSkinPolicy.problem("not a picture, just text....".getBytes()).contains("不是 PNG"));
        assertTrue(LocalSkinPolicy.problem(new byte[0]).contains("空的"));
        assertTrue(LocalSkinPolicy.problem(new byte[LocalSkinPolicy.MAX_BYTES + 1]).contains("太大"));
        assertFalse(LocalSkinPolicy.problem(Arrays.copyOf(png(64, 64), 10)).isEmpty());
    }
}
