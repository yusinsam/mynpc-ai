package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class Slice2CoreTest{
 @Test void orgSquadRank(){var o=OrgModel.decodeOrg(OrgModel.encodeOrg(new OrgModel.Org("Kingdom","王國","red",1)));
  assertEquals("kingdom",o.id());var q=OrgModel.decodeSquad(OrgModel.encodeSquad(new OrgModel.Squad("s1","kingdom","一隊","uuid","STAY")));
  assertEquals("STAY",q.order());assertTrue(OrgModel.canCommand(70,20));assertFalse(OrgModel.canCommand(20,70));
  assertEquals(100,new OrgModel.Rank(999,"x").clamped().value());}
 @Test void batchAuraMagicPose(){assertEquals(30,OrgModel.clampBatch(99));assertEquals(1,OrgModel.clampBatch(0));
  assertTrue(OrgModel.auraRadius(70)>0);assertEquals(0,OrgModel.auraRadius(20));
  assertTrue(OrgModel.magicFriendlyExempt("a","a","",""));assertFalse(OrgModel.magicFriendlyExempt("a","b","",""));
  assertTrue(OrgModel.isMage("mage",""));assertTrue(OrgModel.isMage("","魔法師"));
  assertEquals(OrgModel.Pose.CAST_TWO_HANDS,OrgModel.pose(true,true,true,true));
  assertEquals(OrgModel.Pose.SHIELD_GUARD,OrgModel.pose(false,true,true,true));
  assertEquals(OrgModel.Pose.WORK_SWING,OrgModel.pose(false,false,true,true));
  assertEquals(OrgModel.Pose.NOD,OrgModel.pose(false,false,false,true));
  assertTrue(OrgModel.unitSkipsLlm(OrgModel.Tier.UNIT));}
}
