package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DutyTabsTest {
    @Test
    void opensOnThePrimaryDuty() {
        DutyTabs t = new DutyTabs();
        t.show("a", "NIGHT_WATCH");
        assertEquals(DutyTabs.Tab.NIGHT, t.tab());
        t.show("b", "OWNER");
        assertEquals(DutyTabs.Tab.WORK, t.tab());
    }

    @Test
    void refreshNeverStealsTheTabThePlayerPicked() {
        DutyTabs t = new DutyTabs();
        t.show("a", "CLERK");
        t.pick(DutyTabs.Tab.SLEEP);
        for (int i = 0; i < 5; i++) t.show("a", "CLERK");
        assertEquals(DutyTabs.Tab.SLEEP, t.tab());
    }

    @Test
    void changedDutyJumpsOnceThenStaysPut() {
        DutyTabs t = new DutyTabs();
        t.show("a", "CLERK");
        t.pick(DutyTabs.Tab.SOCIAL);
        t.show("a", "NIGHT_WATCH");
        assertEquals(DutyTabs.Tab.NIGHT, t.tab());
        t.pick(DutyTabs.Tab.WORK);
        t.show("a", "NIGHT_WATCH");
        assertEquals(DutyTabs.Tab.WORK, t.tab());
    }

    @Test
    void missingRoleFallsBackToWork() {
        DutyTabs t = new DutyTabs();
        t.show("a", null);
        assertEquals(DutyTabs.Tab.WORK, t.tab());
    }
}
