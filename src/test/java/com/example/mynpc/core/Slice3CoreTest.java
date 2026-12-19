package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
class Slice3CoreTest{
 private EncounterPolicy.PlayerState ok(long sinceLast,long sinceType){
  return new EncounterPolicy.PlayerState(true,false,false,false,false,false,false,false,
   EncounterPolicy.RESPAWN_PROTECT_TICKS,sinceLast,sinceType,0,false,true);}
 @Test void contextAndSpawn(){
  assertEquals(EncounterPolicy.Context.CITY,EncounterPolicy.context(20,false,false,false));
  assertEquals(EncounterPolicy.Context.WILDERNESS,EncounterPolicy.context(200,false,false,false));
  assertEquals(EncounterPolicy.Context.BLOCKED,EncounterPolicy.context(20,true,false,false));
  assertEquals(EncounterPolicy.Context.BLOCKED,EncounterPolicy.context(200,false,true,false));
  assertEquals(EncounterPolicy.Context.BLOCKED,EncounterPolicy.context(200,false,false,true));
  assertTrue(EncounterPolicy.spawnDistOk(EncounterPolicy.Context.CITY,20));
  assertFalse(EncounterPolicy.spawnDistOk(EncounterPolicy.Context.CITY,40));
  assertTrue(EncounterPolicy.spawnDistOk(EncounterPolicy.Context.WILDERNESS,36));
  assertFalse(EncounterPolicy.spawnDistOk(EncounterPolicy.Context.BLOCKED,20));
  assertTrue(EncounterPolicy.footprintOk(64,66));assertFalse(EncounterPolicy.footprintOk(64,67));}
 @Test void cooldownAndGuards(){
  assertEquals("",EncounterPolicy.blockReason(ok(EncounterPolicy.PLAYER_COOLDOWN_TICKS,
   EncounterPolicy.SAME_TYPE_COOLDOWN_TICKS)));
  assertFalse(EncounterPolicy.blockReason(ok(0,EncounterPolicy.SAME_TYPE_COOLDOWN_TICKS)).isEmpty());
  assertFalse(EncounterPolicy.blockReason(ok(EncounterPolicy.PLAYER_COOLDOWN_TICKS,0)).isEmpty());
  var gui=new EncounterPolicy.PlayerState(true,false,false,true,false,false,false,false,
   Long.MAX_VALUE/2,Long.MAX_VALUE/2,Long.MAX_VALUE/2,0,false,true);
  assertFalse(EncounterPolicy.blockReason(gui).isEmpty());
  var cap=new EncounterPolicy.PlayerState(true,false,false,false,false,false,false,false,
   Long.MAX_VALUE/2,Long.MAX_VALUE/2,Long.MAX_VALUE/2,EncounterPolicy.MAX_ACTIVE_SERVER,false,true);
  assertFalse(EncounterPolicy.blockReason(cap).isEmpty());
  var opt=new EncounterPolicy.PlayerState(true,false,false,false,false,false,false,true,
   Long.MAX_VALUE/2,Long.MAX_VALUE/2,Long.MAX_VALUE/2,0,false,true);
  assertFalse(EncounterPolicy.blockReason(opt).isEmpty());}
 @Test void skeletonPickAvoidsRecent(){
  assertEquals(EncounterPolicy.Skeleton.DISPUTE,
   EncounterPolicy.pickSkeleton(EncounterPolicy.Context.CITY,List.of(),0.0));
  assertEquals(EncounterPolicy.Skeleton.AMBUSH_RESCUE,
   EncounterPolicy.pickSkeleton(EncounterPolicy.Context.WILDERNESS,List.of(),0.0));
  // 最近兩場都是爭執 -> 城內 roll 落爭執區間也順延
  assertNotEquals(EncounterPolicy.Skeleton.DISPUTE,EncounterPolicy.pickSkeleton(
   EncounterPolicy.Context.CITY,
   List.of(EncounterPolicy.Skeleton.DISPUTE,EncounterPolicy.Skeleton.DISPUTE),0.0));}
 @Test void lifecycleAndRewardAndPromote(){
  assertEquals(EncounterPolicy.Phase.ACTING,EncounterPolicy.nextPhase(
   EncounterPolicy.Phase.ACTING,100,30,0,false,0));
  assertEquals(EncounterPolicy.Phase.ENGAGED,EncounterPolicy.nextPhase(
   EncounterPolicy.Phase.ACTING,100,10,0,false,0));
  assertEquals(EncounterPolicy.Phase.DEPARTING,EncounterPolicy.nextPhase(
   EncounterPolicy.Phase.ENGAGED,100,10,0,true,0));
  assertEquals(EncounterPolicy.Phase.DEPARTING,EncounterPolicy.nextPhase(
   EncounterPolicy.Phase.ACTING,EncounterPolicy.MAX_LIFETIME_TICKS,30,0,false,0));
  assertEquals(EncounterPolicy.Phase.DONE,EncounterPolicy.nextPhase(
   EncounterPolicy.Phase.DEPARTING,100,50,0,true,0));
  assertEquals(3,EncounterPolicy.rewardEmeralds(3,0,0));
  assertEquals(2,EncounterPolicy.rewardEmeralds(5,10,1));
  assertEquals(0,EncounterPolicy.rewardEmeralds(5,0,EncounterPolicy.DAILY_REWARDED_EVENTS));
  assertEquals("",EncounterPolicy.promoteBlockReason(true,true,true,false));
  assertFalse(EncounterPolicy.promoteBlockReason(false,true,true,false).isEmpty());
  assertFalse(EncounterPolicy.promoteBlockReason(true,true,false,false).isEmpty());
  assertFalse(EncounterPolicy.promoteBlockReason(true,false,true,false).isEmpty());}
}
