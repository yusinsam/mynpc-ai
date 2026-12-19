package com.example.mynpc.platform.org;
import com.example.mynpc.core.OrgModel;
import com.example.mynpc.core.OrgTree;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.google.gson.*;
import net.minecraft.server.level.*;
import net.minecraft.world.item.*;
import java.util.*;
public final class OrgService{
 private OrgService(){}

 /** 全維度已載入的組織成員（上帝樹/下令共用；未載入區塊者不在列，畫面會少人屬已知限制）。 */
 private static List<CustomNpc> loadedMembers(ServerLevel level){
  List<CustomNpc> out=new ArrayList<>();
  for(ServerLevel l:level.getServer().getAllLevels())
   for(var e:l.getAllEntities())if(e instanceof CustomNpc n&&!n.getOrgId().isBlank())out.add(n);
  return out;}

 private static String stateZh(CustomNpc n){
  String b=switch(n.getBehavior()){
   case FOLLOW->"跟隨中";case STAY->"待命";case PATROL->"巡邏";
   case WANDER->"閒晃";case HOME->"回家";case SCHEDULE->"照作息";default->"自由活動";};
  return b+"・"+n.currentPhase().name()+"・血"+Math.round(n.getHealth())+"/"+Math.round(n.getMaxHealth())
   +(n.isUnit()?"・Unit":"");}

 private static OrgTree.Member memberOf(CustomNpc n){
  return new OrgTree.Member(n.getUUID().toString(),n.getNpcName(),n.getOrgId(),n.getSquadId(),
   n.getRankValue(),n.getRankTitle(),n.getFactionId(),stateZh(n));}

 public static String snapshot(ServerLevel level){
  JsonObject r=new JsonObject();JsonArray orgs=new JsonArray(),squads=new JsonArray(),members=new JsonArray();
  OrgData.get(level).orgs().forEach(o->{JsonObject x=new JsonObject();x.addProperty("id",o.id());x.addProperty("name",o.name());orgs.add(x);});
  OrgData.get(level).squads().forEach(q->{JsonObject x=new JsonObject();x.addProperty("id",q.id());x.addProperty("org",q.orgId());x.addProperty("name",q.name());x.addProperty("leader",q.leaderUuid());squads.add(x);});
  for(CustomNpc n:loadedMembers(level)){
   JsonObject x=new JsonObject();x.addProperty("name",n.getNpcName());x.addProperty("org",n.getOrgId());
   x.addProperty("squad",n.getSquadId());x.addProperty("rank",n.getRankValue());x.addProperty("title",n.getRankTitle());
   x.addProperty("unit",n.isUnit());members.add(x);}
  r.add("orgs",orgs);r.add("squads",squads);r.add("members",members);return r.toString();}

 /** 權力閉環：組織樹 JSON（組織→小隊→階級層→成員，含勢力分佈與成員狀態），給上帝視角組織樹分頁。 */
 public static JsonObject treeJson(ServerLevel level){
  OrgData data=OrgData.get(level);
  List<OrgTree.Member> members=new ArrayList<>();
  for(CustomNpc n:loadedMembers(level))members.add(memberOf(n));
  var tree=OrgTree.build(new ArrayList<>(data.orgs()),new ArrayList<>(data.squads()),members);
  JsonArray orgs=new JsonArray();
  for(var node:tree){
   JsonObject o=new JsonObject();
   o.addProperty("id",node.org().id());o.addProperty("name",node.org().name());
   o.addProperty("memberCount",node.memberCount());
   JsonArray factions=new JsonArray();
   node.factionCounts().entrySet().stream()
    .sorted(Map.Entry.<String,Integer>comparingByValue().reversed())
    .forEach(en->{JsonObject f=new JsonObject();
     f.addProperty("name",com.example.mynpc.core.Factions.name(en.getKey()));
     f.addProperty("count",en.getValue());factions.add(f);});
   o.add("factions",factions);
   JsonArray squads=new JsonArray();
   for(var sq:node.squads()){
    JsonObject s=new JsonObject();
    s.addProperty("id",sq.squad().id());s.addProperty("name",sq.squad().name());
    s.addProperty("order",sq.squad().order());
    s.addProperty("orderLabel",OrgTree.orderLabel(sq.squad().order()));
    s.addProperty("memberCount",sq.memberCount());
    s.add("tiers",tiersJson(sq.tiers()));squads.add(s);}
   o.add("squads",squads);
   o.add("unassigned",tiersJson(node.unassigned()));
   orgs.add(o);}
  JsonObject r=new JsonObject();r.add("orgs",orgs);return r;}

 private static JsonArray tiersJson(List<OrgTree.RankTier> tiers){
  JsonArray out=new JsonArray();
  for(var t:tiers){
   JsonObject x=new JsonObject();x.addProperty("label",t.label());x.addProperty("minRank",t.minRank());
   JsonArray ms=new JsonArray();
   for(var m:t.members()){
    JsonObject y=new JsonObject();
    y.addProperty("uuid",m.uuid());y.addProperty("name",m.name());
    y.addProperty("rank",m.rank());y.addProperty("title",m.title());
    y.addProperty("faction",com.example.mynpc.core.Factions.name(m.factionId()));
    y.addProperty("state",m.state());ms.add(y);}
   x.add("members",ms);out.add(x);}
  return out;}

 /** action JSON: {op:create_org|batch|order, org,squad,count,profession,rank,title}
  *  上帝下令另走顯式 id：{op:order, orgId, squadId(空=全組織), order:FOLLOW|STAY|PATROL}，
  *  組織/小隊不存在或命令不合法一律回白話失敗、不靜默建空組織或當 FOLLOW。 */
 public static String handle(ServerPlayer player,String json){
  return handleAt(player.serverLevel(),player.position(),player.getYRot(),player.getUUID(),json);}
 /** Console/self-test entry: followUuid may be null (batch then STAYs at spawn). */
 public static String handleAt(ServerLevel level,net.minecraft.world.phys.Vec3 pos,float yRot,UUID followUuid,String json){
  try{
   JsonObject o=JsonParser.parseString(json==null?"{}":json).getAsJsonObject();
   String op=o.has("op")?o.get("op").getAsString():"";
   OrgData data=OrgData.get(level);
   boolean explicit=o.has("orgId");
   String orgName=o.has("org")?o.get("org").getAsString():"王國兵團";
   String orgId=explicit?OrgModel.id(o.get("orgId").getAsString()):OrgModel.id(orgName);
   if(explicit&&data.org(orgId)==null)return "下令失敗：找不到這個組織（可能已被刪除），先重新整理組織樹。";
   if(data.org(orgId)==null)data.putOrg(new OrgModel.Org(orgId,OrgModel.clean(orgName,24),"",0));
   if(op.equals("create_org"))return "組織「"+orgName+"」已建立。";
   String squadName=o.has("squad")?o.get("squad").getAsString():"第一小隊";
   boolean wholeOrg=explicit&&(!o.has("squadId")||o.get("squadId").getAsString().isBlank());
   String squadId=explicit?(wholeOrg?"":OrgModel.id(o.get("squadId").getAsString()))
    :OrgModel.id(orgId+"_"+squadName);
   if(op.equals("order")){
     String order=o.has("order")?o.get("order").getAsString():"FOLLOW";
     if(!OrgTree.validOrder(order))return "下令失敗：不認得的命令「"+order+"」（只能召集/待命/巡邏）。";
     if(order.equals("FOLLOW")&&followUuid==null)return "下令失敗：召集需要下令者本人，主控台不能召集。";
     if(!wholeOrg&&explicit&&data.squad(squadId)==null)
       return "下令失敗：找不到這個小隊，先重新整理組織樹。";
     // 記錄命令：全組織=每個小隊都更新；單小隊只更新該隊（舊名稱路徑照舊自動建隊）
     if(wholeOrg){
       for(var q:new ArrayList<>(data.squads()))
         if(orgId.equals(q.orgId()))
           data.putSquad(new OrgModel.Squad(q.id(),q.orgId(),q.name(),q.leaderUuid(),order));
     }else{
       var q=data.squad(squadId);
       data.putSquad(new OrgModel.Squad(squadId,orgId,
         q==null?squadName:q.name(),q==null?"":q.leaderUuid(),order));
     }
     List<CustomNpc> loaded=loadedMembers(level);
     List<OrgTree.Member> snaps=new ArrayList<>();
     for(CustomNpc n:loaded)snaps.add(memberOf(n));
     Set<String> targetUuids=new HashSet<>();
     for(var m:OrgTree.orderTargets(snaps,orgId,wholeOrg?"":squadId))targetUuids.add(m.uuid());
     int n=0;
     for(CustomNpc npc:loaded)if(targetUuids.contains(npc.getUUID().toString())){
       if(order.equals("STAY"))npc.setBehavior(CustomNpc.Behavior.STAY,null);
       else if(order.equals("PATROL"))npc.setBehavior(CustomNpc.Behavior.PATROL,null);
       else npc.setBehavior(CustomNpc.Behavior.FOLLOW,followUuid);
       n++;}
     String scope=wholeOrg?"整個組織「"+data.org(orgId).name()+"」"
       :"小隊「"+data.squad(squadId).name()+"」";
     return scope+"命令「"+OrgTree.orderLabel(order)+"」已下給 "+n+" 人"
       +(n==0?"（目前沒人在已載入區塊，先靠近他們再下令）":"")+"。";}
   // batch spawn 1-30: first is captain Hero rank70, rest Unit rank20 (mage every 5th if profession mage mix)
   int count=OrgModel.clampBatch(o.has("count")?o.get("count").getAsInt():10);
   String prof=o.has("profession")?o.get("profession").getAsString():"士兵";
   String leaderUuid="";int made=0;
   for(int i=0;i<count;i++){
     boolean captain=i==0;boolean mage=prof.contains("魔法")||(!captain&&i%5==4);
     String name=(captain?"隊長":mage?"魔法師":"士兵")+"-"+(i+1);
     double ang=i*2.399963;double rad=1.5+0.45*Math.sqrt(i);
     var npc=NpcSpawner.spawn(level,pos.add(Math.cos(ang)*rad,0,Math.sin(ang)*rad+2),
       yRot,name,captain?"兵團隊長，帶隊護衛。":mage?"兵團魔法師，會施放魔法。":"兵團士兵，聽隊長命令。",i%31);
     npc.setProfession(mage?"魔法師":prof);
     npc.setOrgAssignment(orgId,squadId,captain?70:20,captain?"隊長":mage?"魔法師":"士兵",!captain);
     if(followUuid!=null)npc.setBehavior(CustomNpc.Behavior.FOLLOW,followUuid);else npc.setBehavior(CustomNpc.Behavior.STAY,null);
     npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
       new ItemStack(mage?Items.BLAZE_ROD:Items.IRON_SWORD));
     if(captain){leaderUuid=npc.getUUID().toString();
       npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));}
     made++;}
   data.putSquad(new OrgModel.Squad(squadId,orgId,squadName,leaderUuid,"FOLLOW"));
   return "兵團批次生成完成："+made+" 人（隊長光環＋Unit 士兵，含魔法師）。組織="+orgName+" 小隊="+squadName;
  }catch(Exception e){return "兵團操作失敗："+e.getMessage();}
 }
}
