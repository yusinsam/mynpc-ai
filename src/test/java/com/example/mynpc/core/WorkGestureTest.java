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
  assertTrue(PlaceModel.atStandSpot(0.25,0.0));
  assertTrue(PlaceModel.atStandSpot(0.0,0.6));
  assertFalse(PlaceModel.atStandSpot(0.26,0.0)); // 貼櫃台旁 0.51 格不算站好
  assertFalse(PlaceModel.atStandSpot(1.0,0.0));  // 以前 1 格內算到站
  assertFalse(PlaceModel.atStandSpot(0.0,1.0));}
 @Test void nightIdleTalkBlocked(){
  assertTrue(Depth.idleTalkBlocked(Depth.Phase.SLEEP,false,false)); // 阿嬤半夜不講話
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.SLEEP,true,false)); // 夜哨站崗可講
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.SLEEP,false,true)); // 僱傭中跟僱主
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.REST,false,false)); // 傍晚休息可聊
  assertFalse(Depth.idleTalkBlocked(Depth.Phase.WORK,false,false));}
}
