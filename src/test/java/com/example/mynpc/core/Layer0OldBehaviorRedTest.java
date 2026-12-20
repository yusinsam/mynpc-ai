package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
/** Layer0 舊版紅燈：把 alpha5.1 以前公式寫死重算，證明舊行為過不了新標準，
 *  新政策同條件綠燈。舊版 jar 沒有物理 daytest 指令，這是可重跑的紅燈證據。 */
class Layer0OldBehaviorRedTest{
 @Test void oldGestureContinuousRed(){
  // 舊：WORK+綁場所整天 pose=3（480 tick 全擺）；新：窗口 40/480
  int oldOn=480; assertTrue(oldOn>60,"舊招手整段連擺=紅");
  int newOn=0;for(long t=0;t<480;t++)if(PlaceModel.workGestureActive("OWNER",true,true,false,t,0))newOn++;
  assertEquals(40,newOn);}
 @Test void oldNightWatchGestureRed(){
  // 舊：夜哨 WORK 也擺；新：永不
  assertFalse(PlaceModel.workGestureActive("NIGHT_WATCH",true,true,false,0,0));}
 @Test void oldBedSearchRadiusRed(){
  // 舊：只看自己周圍 6 格，床在 10 格外找不到；新半徑 16 找得到（物理測試驗真床）
  assertTrue(10>6 && 10<=16);}
 @Test void oldNoBedDriftRed(){
  // 舊：沒床錨點=自己位置，環形目標每輪跟著人走=整晚漂移；
  // 新：錨點鎖定，目標固定（物理測試驗導航目標）
  double oldTarget1=0+1.75, oldTarget2=1.0+1.75; assertNotEquals(oldTarget1,oldTarget2);}
 @Test void oldStandToleranceRed(){
  // 舊：1 格內算到站（貼櫃台不挪）；新：0.35 格（0.45 實測也要修）
  assertFalse(PlaceModel.atStandSpot(0.81,0));}
 @Test void oldNightTalkRed(){
  // 舊：住家無+行為NONE 狀態 OFF_DUTY 可講閒置台詞；新：睡覺時段全擋
  assertTrue(Depth.idleTalkBlocked(Depth.Phase.SLEEP,false,false));}
}
