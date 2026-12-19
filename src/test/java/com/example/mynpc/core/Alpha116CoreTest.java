package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.*;import java.io.*;import java.nio.charset.StandardCharsets;import java.util.*;
class Alpha116CoreTest{
 NpcStateMachine.Inputs in(boolean hired,boolean nw,NpcStateMachine.DutyPhase ph,boolean home,boolean bed){
  return new NpcStateMachine.Inputs(true,false,hired,false,nw,false,ph,home,bed);}
 @Test void priorityCrisisHiredInteract(){
  assertEquals(NpcStateMachine.PrimaryState.CRISIS,NpcStateMachine.decide(
   new NpcStateMachine.Inputs(true,true,true,true,false,false,NpcStateMachine.DutyPhase.SLEEP,true,true)));
  assertEquals(NpcStateMachine.PrimaryState.HIRED,NpcStateMachine.decide(
   in(true,false,NpcStateMachine.DutyPhase.SLEEP,true,true))); // 僱傭壓作息不睡
  assertEquals(NpcStateMachine.PrimaryState.GUARD_POST,NpcStateMachine.decide(
   in(false,true,NpcStateMachine.DutyPhase.WORK,false,false)));
  assertEquals(NpcStateMachine.PrimaryState.OFF_DUTY,NpcStateMachine.decide(
   in(false,true,NpcStateMachine.DutyPhase.SLEEP,false,false))); // 夜哨不入睡
  assertEquals(NpcStateMachine.PrimaryState.OFF_DUTY,NpcStateMachine.decide(
   in(false,false,NpcStateMachine.DutyPhase.SLEEP,false,false))); // 住家無不睡商店
  assertEquals(NpcStateMachine.PrimaryState.SLEEPING,NpcStateMachine.decide(
   in(false,false,NpcStateMachine.DutyPhase.SLEEP,true,true)));}
 @Test void canDoMatrix(){
  var S=NpcStateMachine.PrimaryState.class;var A=NpcStateMachine.Action.class;
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.SLEEPING,NpcStateMachine.Action.SPEAK_IDLE));
  assertTrue(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.SLEEPING,NpcStateMachine.Action.SPEAK_CRITICAL));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.CRISIS,NpcStateMachine.Action.TRADE));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.GUARD_POST,NpcStateMachine.Action.HIRE));
  assertFalse(NpcStateMachine.blockReason(NpcStateMachine.PrimaryState.GUARD_POST,
   NpcStateMachine.Action.HIRE).isBlank());}
 @Test void trackerDwellAndEpoch(){
  var t=new NpcStateMachine.Tracker();
  assertTrue(t.transition(NpcStateMachine.PrimaryState.WORK,0,false));
  assertFalse(t.transition(NpcStateMachine.PrimaryState.OFF_DUTY,10,false)); // 最小駐留
  assertTrue(t.transition(NpcStateMachine.PrimaryState.OFF_DUTY,10,true));   // 人工強切
  assertEquals(1,t.epoch());}
 @Test void daySimulation(){
  var r=NpcStateMachine.simulateDay();
  assertTrue(r.ok(),r.timeline());assertEquals(0,r.illegal());
  assertEquals(0,r.silent(),r.timeline());assertEquals(0,r.failures(),r.timeline());
  assertTrue(r.blocked()>100,"逐小時ShouldNOT應大量被擋且有原因:"+r.blocked());
  assertTrue(r.maxFlipsPerMinute()<=21,"翻轉駐留失效:"+r.maxFlipsPerMinute());
  assertTrue(r.timeline().contains("夜哨"));assertTrue(r.timeline().contains("凱@0=HIRED"));
  assertTrue(r.timeline().contains("店員@22=GO_HOME"),r.timeline()); // 住家無走去找床
  assertTrue(r.timeline().contains("店員@23=SLEEPING"),r.timeline()); // 就近床躺下
  assertTrue(r.timeline().contains("夜哨@18=GUARD_POST"),r.timeline());
  assertTrue(r.timeline().contains("店長@6=WORK"),r.timeline());}
 @Test void canDoTrueBehaviorMatrix(){
  var S=NpcStateMachine.PrimaryState.class;var A=NpcStateMachine.Action.class;
  // 每個狀態每個動作：擋下必有白話原因（silent=0 的查表保證）
  for(var st:S.getEnumConstants())for(var a:A.getEnumConstants())
   assertEquals(NpcStateMachine.canDo(st,a),NpcStateMachine.blockReason(st,a).isBlank(),
    st+" "+a);
  // 僱傭/站崗/危機上班時段也不交易不接僱傭；對話面板可交易可僱傭不可移動
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.HIRED,NpcStateMachine.Action.TRADE));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.GUARD_PATROL,NpcStateMachine.Action.TRADE));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.CRISIS,NpcStateMachine.Action.HIRE));
  assertTrue(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.INTERACTING,NpcStateMachine.Action.HIRE));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.INTERACTING,NpcStateMachine.Action.MOVE));
  assertTrue(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.GO_HOME,NpcStateMachine.Action.MOVE));
  assertFalse(NpcStateMachine.canDo(NpcStateMachine.PrimaryState.SLEEPING,NpcStateMachine.Action.MOVE));}
 @Test void illegalObservedTrueBehavior(){
  var S=NpcStateMachine.PrimaryState.class;
  assertTrue(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.HIRED,false,true,true,false,false)); // 合約中躺床
  assertTrue(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.GUARD_POST,true,false,true,false,false)); // 站崗躺床
  assertTrue(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.INTERACTING,false,false,true,true,false)); // 躺著交易
  assertTrue(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.SLEEPING,false,false,true,false,true)); // 躺著鎖目標
  assertFalse(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.SLEEPING,false,false,true,false,false));
  assertFalse(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.INTERACTING,false,false,false,true,false));
  assertFalse(NpcStateMachine.illegalObserved(NpcStateMachine.PrimaryState.HIRED,false,true,false,false,true));}
 @Test void trackerEventDrivenNoDwellAndFlipCounts(){
  var t=new NpcStateMachine.Tracker();
  assertTrue(t.transition(NpcStateMachine.PrimaryState.WORK,0,false));
  assertTrue(t.transition(NpcStateMachine.PrimaryState.GO_HOME,10,false)); // 回家不吃駐留
  assertTrue(t.transition(NpcStateMachine.PrimaryState.SLEEPING,20,false));
  assertTrue(t.transition(NpcStateMachine.PrimaryState.WORK,30,false)); // 出睡立刻上班
  assertFalse(t.transition(NpcStateMachine.PrimaryState.OFF_DUTY,40,false)); // 作息邊界吃駐留
  assertEquals(4,t.totalFlips());assertEquals(4,t.maxFlipsPerMinute());
  assertEquals(4,t.flipsLastMinute(30));assertEquals(0,t.flipsLastMinute(5000));}
 @Test void migrationFixtures()throws Exception{
  for(String f:new String[]{"npc-1.16.6.json","npc-alpha1.json"}){
   try(InputStream is=getClass().getResourceAsStream("/migrations/"+f)){
    assertNotNull(is,f);
    Map<String,Object> m=new Gson().fromJson(new String(is.readAllBytes(),StandardCharsets.UTF_8),
     new com.google.gson.reflect.TypeToken<Map<String,Object>>(){}.getType());
    var r=SchemaMigration.migrateNpc(m);
    assertEquals(2,((Number)r.data().get("schemaVersion")).intValue());
    assertTrue(((Number)r.data().get("maxHealth")).doubleValue()>0);
    assertNotNull(r.data().get("dutyMode"));
    var again=SchemaMigration.migrateNpc(r.data()); // 冪等
    assertTrue(again.applied().isEmpty());assertEquals(r.data(),again.data());}}
  var keep=SchemaMigration.migrateNpc(Map.of("custom","keep","maxHealth",40.0,"priority",5));
  assertEquals("keep",keep.data().get("custom"));assertEquals(5,keep.data().get("priority"));}
 @Test void actionResultNeverSilent(){
  assertFalse(ActionResult.fail("x","").userMessage().isBlank());}
}
