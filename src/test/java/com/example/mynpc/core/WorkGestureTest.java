package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class WorkGestureTest{
 // alpha5.2 招手降頻/夜哨不招手/先站點位
 @Test void nightWatchNeverGestures(){
  for(long t=0;t<2000;t++)assertFalse(PlaceModel.workGestureActive("NIGHT_WATCH",true,true,false,t,7));
  assertFalse(PlaceModel.workGestureActive("GUARD",true,true,false,0,0));}
 @Test void mustStandAtSpotAndNotBusy(){
  // 找一個窗口內 tick（hash=0 時 phase=tick%480）
  assertTrue(PlaceModel.workGestureActive("OWNER",true,true,false,0,0));
  assertFalse(PlaceModel.workGestureActive("OWNER",true,false,false,0,0)); // 沒站到點位
  assertFalse(PlaceModel.workGestureActive("OWNER",true,true,true,0,0));   // 忙（對話/交易/移動）
  assertFalse(PlaceModel.workGestureActive("OWNER",false,true,false,0,0)); // 非工作時段
  assertTrue(PlaceModel.workGestureActive("",true,true,false,0,0));       // 舊存檔空職位=店員
  assertTrue(PlaceModel.workGestureActive("CLERK",true,true,false,39,0));
  assertFalse(PlaceModel.workGestureActive("CLERK",true,true,false,40,0));}
 @Test void gestureIsOccasionalNotContinuous(){
  int on=0;for(long t=0;t<4800;t++)if(PlaceModel.workGestureActive("WORKER",true,true,false,t,123))on++;
  assertEquals(400,on); // 10 個週期 * 40 tick 窗口 = 8.3% 時間，其餘安靜站著
  // 不同 NPC 錯開：同一 tick 不是全員一起擺
  int together=0;for(int h=0;h<20;h++)if(PlaceModel.workGestureActive("OWNER",true,true,false,0,h*97))together++;
  assertTrue(together<20);}
 @Test void standSpotTolerance(){
  assertTrue(PlaceModel.atStandSpot(0.1225,0.0)); // 0.35 格整算站好
  assertTrue(PlaceModel.atStandSpot(0.0,0.6));
  assertFalse(PlaceModel.atStandSpot(0.45*0.45,0.0)); // 林好實測 0.45 不算站好，須修進 0.35
  assertTrue(PlaceModel.standRecoveryNeeded(0.45*0.45,0.0,true)); // navDone 在 0.45 要最後接近
  assertFalse(PlaceModel.standCommuteExempt(0.45*0.45,0.0));
  assertFalse(PlaceModel.atStandSpot(1.0,0.0));  // 以前 1 格內算到站
  assertFalse(PlaceModel.atStandSpot(0.0,1.0));}
 @Test void standOffsetRecoveryNotExempt()throws Exception{
  // 林好實測：離站位中心約1.5格、navDone=true，舊版2格內通勤豁免永不修
  double distSq=1.5*1.5;
  assertFalse(PlaceModel.atStandSpot(distSq,0.0));
  assertTrue(PlaceModel.standRecoveryNeeded(distSq,0.0,true));
  assertFalse(PlaceModel.standRecoveryNeeded(distSq,0.0,false)); // 導航進行中不插手
  assertFalse(PlaceModel.standCommuteExempt(distSq,0.0)); // 1.5格不是到崗
  assertTrue(PlaceModel.standCommuteExempt(0.1225,0.0));
  assertFalse(PlaceModel.standRecoveryNeeded(0.1225,0.0,true)); // 已站好不恢復
  String npc=java.nio.file.Files.readString(java.nio.file.Path.of(
   "src/main/java/com/example/mynpc/platform/entity/CustomNpc.java"));
  assertTrue(npc.contains("StandNav.moveToStand(this, level, stallPos"));
  assertTrue(npc.contains("standCommuteExempt("));
  String nav=java.nio.file.Files.readString(java.nio.file.Path.of(
   "src/main/java/com/example/mynpc/platform/entity/StandNav.java"));
  assertTrue(nav.contains("final-approach")&&nav.contains("waypoint="));}
 @Test void standSettleBufferAndUnboundHint(){
  // 收斂目標 0.20 格：0.34 已過門檻但未收斂，要繼續往中心收
  assertTrue(PlaceModel.atStandSpot(0.34*0.34,0.0));
  assertFalse(PlaceModel.standSettled(0.34*0.34,0.0));
  assertTrue(PlaceModel.standSettled(0.20*0.20,0.0));
  assertFalse(PlaceModel.standSettled(0.0,1.0));
  // 未綁 Place 白話：有職位沒綁才提示，已綁/自由 NPC 不吵
  assertTrue(PlaceModel.unboundPlaceHint("OWNER","","").contains("還沒綁場所"));
  assertTrue(PlaceModel.unboundPlaceHint("OWNER","","").contains("派他上班"));
  assertEquals("",PlaceModel.unboundPlaceHint("OWNER","","place_1"));
  assertEquals("",PlaceModel.unboundPlaceHint("","",""));
  assertTrue(PlaceModel.unboundPlaceHint("","廚師","").contains("廚師"));
  // 人卡診斷行同步白話，不再靜默顯示工作中
  String line=Diagnosis.line(new Diagnosis.State("林好","",false,false,
   false,false,false,false,false,"工作中",false,"店主"));
  assertTrue(line.contains("還沒綁場所"),line);
  String bound=Diagnosis.line(new Diagnosis.State("林好","雜貨店",false,false,
   false,false,false,false,false,"工作中",false,"店主"));
  assertEquals("林好・店主：工作中（雜貨店）",bound);
  // 正常解綁清職位且無站位=自由人，不提示；有站位沒綁場所才提示
  assertEquals("",PlaceModel.unboundPlaceHint("","","",false));
  assertTrue(PlaceModel.unboundPlaceHint("","","",true).contains("還沒綁場所"));
  String standOnly=Diagnosis.line(new Diagnosis.State("林好","",false,false,
   false,false,false,false,false,"工作中",false,"",true));
  assertTrue(standOnly.contains("還沒綁場所"),standOnly);
  // 站崗保護：0.42/0.55 還沒站準也算站崗，社交不准拖離
  assertTrue(PlaceModel.onDutyStandGuard(0.55*0.55,0.0));
  assertFalse(PlaceModel.onDutyStandGuard(4.0*4.0,0.0));}
 @Test void bedOccupiedHudAndSettleSemantics(){
  // 米米實測：兩床被占滿，HUD不得只寫睡覺時間
  String occ=Diagnosis.line(new Diagnosis.State("米米","",false,false,
   false,false,false,false,false,"睡覺時間",false,"村民",true,"occupied"));
  assertTrue(occ.contains("找不到空床"),occ);assertTrue(occ.contains("床被占滿"),occ);
  String none=Diagnosis.line(new Diagnosis.State("米米","",false,false,
   false,false,false,false,false,"睡覺時間",false,"村民",true,"notFound"));
  assertTrue(none.contains("附近沒有床"),none);
  // settle語意：夜間11.705格不得沿用白天settle舊標籤
  assertEquals("off-duty",PlaceModel.standDiagLabel(11.705,false,"settle dist=0.190"));
  assertEquals("away",PlaceModel.standDiagLabel(2.300,true,"settle dist=0.190"));
  assertEquals("settled",PlaceModel.standDiagLabel(0.190,true,"none"));
  assertEquals("settle dist=0.300",PlaceModel.standDiagLabel(0.300,true,"settle dist=0.300"));}
 @Test void nightIdleTalkBlocked(){
  assertTrue(Depth.idleTalkBlocked(Depth.Phase.SLEEP,false,false)); // 阿嬤半夜不講話
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.SLEEP,true,false)); // 夜哨站崗可講
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.SLEEP,false,true)); // 僱傭中跟僱主
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.REST,false,false)); // 傍晚休息可聊
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.WORK,false,false));}
}
