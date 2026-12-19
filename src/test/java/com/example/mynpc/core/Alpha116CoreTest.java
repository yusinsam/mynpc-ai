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
  assertTrue(r.timeline().contains("夜哨"));assertTrue(r.timeline().contains("凱@0=HIRED"));}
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
