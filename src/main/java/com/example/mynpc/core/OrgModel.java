package com.example.mynpc.core;
import java.util.*;
/** Slice2 組織/小隊/階級/雙層/光環/魔法/姿態純政策（零 Minecraft import，L1 可測）。 */
public final class OrgModel {
 private OrgModel(){}
 public enum Tier{HERO,UNIT}
 public enum Pose{NONE,CAST_TWO_HANDS,SHIELD_GUARD,WORK_SWING,NOD}
 public record Org(String id,String name,String color,int diplomacy){}
 public record Squad(String id,String orgId,String name,String leaderUuid,String order){}
 public record Rank(int value,String title){public Rank clamped(){return new Rank(Math.max(0,Math.min(100,value)),clean(title,16));}}
 public static String clean(String s,int max){if(s==null)return "";s=s.replaceAll("[|\\p{Cntrl}]","").strip();return s.length()>max?s.substring(0,max):s;}
 public static String id(String s){s=clean(s,32).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\u4e00-\\u9fff-]","_");return s.isBlank()?"org":s;}
 public static int clampBatch(int n){return Math.max(1,Math.min(30,n));}
 public static boolean canCommand(int actorRank,int targetRank){return actorRank>targetRank;}
 public static boolean isLeaderRank(int r){return r>=60;}
 public static double auraRadius(int rank){return rank>=80?16:rank>=60?12:0;}
 public static int auraAmp(int rank){return rank>=80?1:0;}
 public static boolean friendly(String orgA,String orgB,String squadA,String squadB){
   if(squadA!=null&&!squadA.isBlank()&&squadA.equals(squadB))return true;
   return orgA!=null&&!orgA.isBlank()&&orgA.equals(orgB);}
 public static boolean magicFriendlyExempt(String aOrg,String bOrg,String aSq,String bSq){return friendly(aOrg,bOrg,aSq,bSq);}
 public static float magicDamage(String kind){return "beam".equals(kind)?6f:4f;}
 public static int magicCooldown(String kind){return "beam".equals(kind)?60:40;}
 public static double magicRange(){return 24;}
 public static boolean isMage(String profId,String profName){
   String s=((profId==null?"":profId)+" "+(profName==null?"":profName)).toLowerCase(Locale.ROOT);
   return s.contains("mage")||s.contains("wizard")||s.contains("魔法")||s.contains("法師");}
 public static Pose pose(boolean casting,boolean shield,boolean working,boolean greeting){
   if(casting)return Pose.CAST_TWO_HANDS;if(shield)return Pose.SHIELD_GUARD;
   if(working)return Pose.WORK_SWING;if(greeting)return Pose.NOD;return Pose.NONE;}
 public static int unitThinkInterval(){return 20;}
 public static boolean unitSkipsLlm(Tier t){return t==Tier.UNIT;}
 public static String encodeOrg(Org o){return id(o.id())+"|"+clean(o.name(),24)+"|"+clean(o.color(),12)+"|"+Math.max(-1,Math.min(1,o.diplomacy()));}
 public static Org decodeOrg(String s){if(s==null)return null;String[]p=s.split("\\|",-1);if(p.length<2)return null;
   int d=0;try{d=p.length>3?Integer.parseInt(p[3]):0;}catch(Exception ignored){}
   return new Org(id(p[0]),clean(p[1],24),p.length>2?clean(p[2],12):"",Math.max(-1,Math.min(1,d)));}
 public static String encodeSquad(Squad q){return id(q.id())+"|"+id(q.orgId())+"|"+clean(q.name(),24)+"|"+clean(q.leaderUuid(),40)+"|"+clean(q.order(),16);}
 public static Squad decodeSquad(String s){if(s==null)return null;String[]p=s.split("\\|",-1);if(p.length<3)return null;
   return new Squad(id(p[0]),id(p[1]),clean(p[2],24),p.length>3?clean(p[3],40):"",p.length>4?clean(p[4],16):"FOLLOW");}
}
