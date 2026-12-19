package com.example.mynpc.platform.org;
import com.example.mynpc.core.OrgModel;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.google.gson.*;
import net.minecraft.server.level.*;
import net.minecraft.world.item.*;
import java.util.*;
public final class OrgService{
 private OrgService(){}
 public static String snapshot(ServerLevel level){
  JsonObject r=new JsonObject();JsonArray orgs=new JsonArray(),squads=new JsonArray(),members=new JsonArray();
  OrgData.get(level).orgs().forEach(o->{JsonObject x=new JsonObject();x.addProperty("id",o.id());x.addProperty("name",o.name());orgs.add(x);});
  OrgData.get(level).squads().forEach(q->{JsonObject x=new JsonObject();x.addProperty("id",q.id());x.addProperty("org",q.orgId());x.addProperty("name",q.name());x.addProperty("leader",q.leaderUuid());squads.add(x);});
  for(var e:level.getAllEntities())if(e instanceof CustomNpc n&&!n.getOrgId().isBlank()){
   JsonObject x=new JsonObject();x.addProperty("name",n.getNpcName());x.addProperty("org",n.getOrgId());
   x.addProperty("squad",n.getSquadId());x.addProperty("rank",n.getRankValue());x.addProperty("title",n.getRankTitle());
   x.addProperty("unit",n.isUnit());members.add(x);}
  r.add("orgs",orgs);r.add("squads",squads);r.add("members",members);return r.toString();}
 /** action JSON: {op:create_org|batch|order, org,squad,count,profession,rank,title} */
 public static String handle(ServerPlayer player,String json){
  return handleAt(player.serverLevel(),player.position(),player.getYRot(),player.getUUID(),json);}
 /** Console/self-test entry: followUuid may be null (batch then STAYs at spawn). */
 public static String handleAt(ServerLevel level,net.minecraft.world.phys.Vec3 pos,float yRot,UUID followUuid,String json){
  try{
   JsonObject o=JsonParser.parseString(json==null?"{}":json).getAsJsonObject();
   String op=o.has("op")?o.get("op").getAsString():"";
   OrgData data=OrgData.get(level);
   String orgName=o.has("org")?o.get("org").getAsString():"王國兵團";
   String orgId=OrgModel.id(orgName);
   if(data.org(orgId)==null)data.putOrg(new OrgModel.Org(orgId,OrgModel.clean(orgName,24),"",0));
   if(op.equals("create_org"))return "組織「"+orgName+"」已建立。";
   String squadName=o.has("squad")?o.get("squad").getAsString():"第一小隊";
   String squadId=OrgModel.id(orgId+"_"+squadName);
   if(op.equals("order")){
     String order=o.has("order")?o.get("order").getAsString():"FOLLOW";
     var q=data.squad(squadId);data.putSquad(new OrgModel.Squad(squadId,orgId,squadName,q==null?"":q.leaderUuid(),order));
     int n=0;for(var e:level.getAllEntities())if(e instanceof CustomNpc npc&&squadId.equals(npc.getSquadId())){
       if(order.equals("STAY"))npc.setBehavior(CustomNpc.Behavior.STAY,null);
       else if(order.equals("PATROL"))npc.setBehavior(CustomNpc.Behavior.PATROL,null);
       else if(followUuid!=null)npc.setBehavior(CustomNpc.Behavior.FOLLOW,followUuid);n++;}
     return "小隊命令 "+order+" 已下給 "+n+" 人。";}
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
