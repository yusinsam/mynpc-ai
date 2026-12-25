package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 第三輪修掉的問題，各留一條回歸測試。 */
class Round3FixesTest {
    @Test void squadRemembersLatestOrderForAbsentMembers() {
        var q = new OrgModel.Squad("s1", "kingdom", "一隊", "cap", "STAY");
        assertFalse(q.unseenBy(0), "舊存檔沒有命令時間，不可以突然翻舊帳");
        var after = OrgModel.decodeSquad(OrgModel.encodeSquad(q.ordered("PATROL", 500, "owner")));
        assertEquals("PATROL", after.order());
        assertEquals("owner", after.orderBy());
        assertTrue(after.unseenBy(499));
        assertFalse(after.unseenBy(500));
    }

    @Test void oldSquadSaveStillLoads() {
        var q = OrgModel.decodeSquad("s1|kingdom|一隊|cap|FOLLOW");
        assertEquals("FOLLOW", q.order());
        assertEquals(0, q.orderAt());
    }

    @Test void batchLookFollowsOrganisation() {
        assertEquals("保全", OrgModel.batchLook("賽博保全").soldier());
        assertTrue(OrgModel.batchLook("賽博保全").mage().isEmpty(), "賽博保全不會冒出魔法師");
        assertEquals("士兵", OrgModel.batchLook("王國軍").soldier());
    }

    @Test void behaviorAfterHireGoesBackToOldLife() {
        assertEquals("PATROL", HireGuardPolicy.behaviorAfterHire("PATROL"));
        assertEquals("", HireGuardPolicy.behaviorAfterHire("FOLLOW"));
        assertEquals("", HireGuardPolicy.behaviorAfterHire(null));
    }

    @Test void truncatedAiReplyShowsOnlyTheSentence() {
        assertEquals("今天的麵包剛出爐", PromptBuilder.parseReply("{\"say\":\"今天的麵包剛出爐").say());
        assertEquals("他說\"好\"", PromptBuilder.parseReply("{\"say\":\"他說\\\"好\\\"\",\"act").say());
        assertEquals("", PromptBuilder.parseReply("{\"sa").say());
        assertEquals("直接講話也可以", PromptBuilder.parseReply("直接講話也可以").say());
    }

    @Test void mockSpeaksAsTheRightPerson() {
        String baker = "名字：阿梅\n職業：烘焙師\n";
        assertTrue(MockProvider.reply("你是誰", baker).contains("阿梅"));
        assertFalse(MockProvider.reply("你是誰", baker).contains("凱"));
        assertFalse(MockProvider.reply("要去河邊", baker).contains("戰術"));
        assertTrue(MockProvider.reply("要去河邊", "名字：凱\n職業：雇傭兵\n他怕水").contains("岸邊"));
        assertTrue(MockProvider.reply("別跟著我", baker).contains("STOP"));
    }
}
