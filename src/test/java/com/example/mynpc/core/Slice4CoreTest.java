package com.example.mynpc.core;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class Slice4CoreTest{
 @Test void followThresholds(){
  // <=4 待命、>4 導航、>32 且可安全傳送才傳送（邊界值含在下層）
  assertEquals(MountPolicy.Action.STAY,MountPolicy.decide(0,false,false,false,true));
  assertEquals(MountPolicy.Action.STAY,MountPolicy.decide(4.0,false,false,false,true));
  assertEquals(MountPolicy.Action.FOLLOW,MountPolicy.decide(4.01,false,false,false,true));
  assertEquals(MountPolicy.Action.FOLLOW,MountPolicy.decide(32.0,false,false,false,true));
  assertEquals(MountPolicy.Action.TELEPORT,MountPolicy.decide(32.01,false,false,false,true));
  assertEquals(MountPolicy.Action.TELEPORT,MountPolicy.decide(100,false,false,false,true));
  // >32 但落點不安全/目標飛行中：退回導航追，絕不硬傳摔死
  assertEquals(MountPolicy.Action.FOLLOW,MountPolicy.decide(100,false,false,false,false));
  // 異常距離不亂跑不亂傳
  assertEquals(MountPolicy.Action.STAY,MountPolicy.decide(Double.NaN,false,false,false,true));
  assertEquals(MountPolicy.Action.STAY,
   MountPolicy.decide(Double.POSITIVE_INFINITY,false,false,false,true));}
 @Test void dismountConditions(){
  // 戰鬥/睡覺/下水任一成立就下馬，優先於距離與傳送
  assertTrue(MountPolicy.shouldDismount(true,false,false));
  assertTrue(MountPolicy.shouldDismount(false,true,false));
  assertTrue(MountPolicy.shouldDismount(false,false,true));
  assertFalse(MountPolicy.shouldDismount(false,false,false));
  assertEquals(MountPolicy.Action.DISMOUNT,MountPolicy.decide(100,true,false,false,true));
  assertEquals(MountPolicy.Action.DISMOUNT,MountPolicy.decide(1,false,true,false,true));
  assertEquals(MountPolicy.Action.DISMOUNT,MountPolicy.decide(10,false,false,true,true));}
 @Test void canRideGate(){
  assertTrue(MountPolicy.canRide(false,false,false,false));
  assertFalse(MountPolicy.canRide(true,false,false,false));
  assertFalse(MountPolicy.canRide(false,true,false,false));
  assertFalse(MountPolicy.canRide(false,false,true,false));
  assertFalse(MountPolicy.canRide(false,false,false,true));} // 臨時 NPC 不上馬
 @Test void followSpeedTiers(){
  assertEquals(1.0,MountPolicy.followSpeed(4));
  assertEquals(1.0,MountPolicy.followSpeed(6));
  assertEquals(1.15,MountPolicy.followSpeed(6.01));
  assertEquals(1.15,MountPolicy.followSpeed(12));
  assertEquals(1.35,MountPolicy.followSpeed(12.01));
  assertEquals(1.0,MountPolicy.followSpeed(Double.NaN));}
 @Test void orphanSweep(){
  // 無騎手＋主人找不到＋超過寬限才掃；寬限內/主人還在/有人騎都不掃
  assertFalse(MountPolicy.shouldSweepOrphan(false,false,0));
  assertFalse(MountPolicy.shouldSweepOrphan(false,false,
   MountPolicy.ORPHAN_GRACE_TICKS-1));
  assertTrue(MountPolicy.shouldSweepOrphan(false,false,
   MountPolicy.ORPHAN_GRACE_TICKS));
  assertFalse(MountPolicy.shouldSweepOrphan(false,true,100000));
  assertFalse(MountPolicy.shouldSweepOrphan(true,false,100000));}
 @Test void teleportAntiFallSharedWithHire(){
  // 與僱傭跟隨同一套防摔判定：目標飛行/鞘翅/水中/落點不安全都不傳
  assertTrue(HireGuardPolicy.canTeleportCatchUp(true,false,false,true));
  assertFalse(HireGuardPolicy.canTeleportCatchUp(false,false,false,true));
  assertFalse(HireGuardPolicy.canTeleportCatchUp(true,true,false,true));
  assertFalse(HireGuardPolicy.canTeleportCatchUp(true,false,true,true));
  assertFalse(HireGuardPolicy.canTeleportCatchUp(true,false,false,false));}
}
