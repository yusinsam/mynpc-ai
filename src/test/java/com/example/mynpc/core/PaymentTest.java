package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PaymentTest {
    @Test void takesExactlyWhatIsNeededAcrossStacks() {
        assertArrayEquals(new int[]{3, 2, 0}, Payment.plan(new int[]{3, 5, 9}, 5));
        assertArrayEquals(new int[]{4}, Payment.plan(new int[]{4}, 4));
    }

    @Test void shortageTakesNothingAtAll() {
        assertEquals(0, Payment.plan(new int[]{3, 1}, 5).length);
        assertEquals(0, Payment.plan(new int[0], 1).length);
        assertEquals(0, Payment.plan(new int[]{5}, -1).length);
    }

    @Test void shortageSaysNeedHaveAndGap() {
        String s = Payment.shortOf("綠寶石", 10, 3);
        assertTrue(s.contains("10") && s.contains("3") && s.contains("還差 7"), s);
    }
}
