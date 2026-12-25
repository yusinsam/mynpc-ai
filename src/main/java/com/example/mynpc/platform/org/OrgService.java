package com.example.mynpc.platform.org;
import com.example.mynpc.core.Formation;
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
  return b+"・"+switch(n.currentPhase()){case WORK->"值勤";case REST->"休息";case SLEEP->"睡覺";}+"・血"+Math.round(n.getHealth())+"/"+Math.round(n.getMaxHealth());}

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

 private static void obey(CustomNpc npc,String order,UUID by,long at,net.minecraft.core.BlockPos post){
  switch(order){
   case "STAY"->npc.setBehavior(CustomNpc.Behavior.STAY,null);
   // 先 STAY 再改點：STAY 會把現在的位置記成守崗點
   case "MOVE"->{npc.setBehavior(CustomNpc.Behavior.STAY,null);if(post!=null)npc.setHomePos(post);}
   // 本來跟著人走的，就在現在的地方巡邏，不走回當初生成的位置
   case "PATROL"->{if(npc.getBehavior()==CustomNpc.Behavior.FOLLOW)npc.setHomePos(npc.blockPosition());npc.setBehavior(CustomNpc.Behavior.PATROL,null);}
   case "REST"->{if(npc.getBehavior()==CustomNpc.Behavior.FOLLOW)npc.setHomePos(npc.blockPosition());npc.setBehavior(CustomNpc.Behavior.SCHEDULE,null);}
   default->npc.setBehavior(CustomNpc.Behavior.FOLLOW,by);}
  npc.onSquadOrder(at);}

 /** 隊形裡第一個沒人站的格子（同組織、正在守同一個點的人算有人）。地形不平就往上下找，找不到平地就站中心。 */
 private static net.minecraft.core.BlockPos freeSlot(ServerLevel level,Formation.Post post,Set<net.minecraft.core.BlockPos> taken){
  var center=new net.minecraft.core.BlockPos(post.x(),post.y(),post.z());
  for(int i=0;i<200;i++){
   var s=Formation.slot(post.kind(),i,post.facing());
   var cell=ground(level,center.offset(s.dx(),0,s.dz()));
   if(cell!=null&&!taken.contains(cell)){taken.add(cell);return cell;}}
  return center;}

 /** 這一格附近可以站的高度：先往上 3 格、再往下 6 格。 */
 static net.minecraft.core.BlockPos ground(ServerLevel level,net.minecraft.core.BlockPos at){
  for(int dy:new int[]{0,1,-1,2,-2,3,-3,-4,-5,-6}){var c=at.offset(0,dy,0);if(CustomNpc.isSafeStandCell(level,c))return c;}
  return null;}

 private static Set<net.minecraft.core.BlockPos> takenBy(ServerLevel level,String orgId,Collection<CustomNpc> except){
  Set<net.minecraft.core.BlockPos> out=new HashSet<>();
  for(CustomNpc n:loadedMembers(level))if(n.level()==level&&orgId.equals(n.getOrgId())&&!except.contains(n)
    &&n.getBehavior()==CustomNpc.Behavior.STAY&&n.getHomePos()!=null)out.add(n.getHomePos());
  return out;}

 private static ServerLevel levelOf(ServerLevel any,String dim){
  for(ServerLevel l:any.getServer().getAllLevels())if(l.dimension().location().toString().equals(dim))return l;
  return null;}

 /** 隊員自己每兩秒對一次：不在場時錯過的命令，回來（或合約結束）後補做最新的一次。 */
 public static void catchUp(ServerLevel level,CustomNpc npc){
  if(npc.getSquadId().isBlank()||npc.isHired())return;
  var q=OrgData.get(level).squad(npc.getSquadId());
  if(q==null||!q.unseenBy(npc.getOrgOrderSeen())||!OrgTree.validOrder(q.order()))return;
  UUID by=q.orderBy().isBlank()?null:UUID.fromString(q.orderBy());
  if(q.order().equals("FOLLOW")&&by==null){npc.setOrgOrderSeen(q.orderAt());return;}
  net.minecraft.core.BlockPos cell=null;
  if(q.order().equals("MOVE")){
   var post=Formation.parsePost(q.post());
   // 守點在別的維度：走不過去，就地待命，不亂跑到同座標的另一個世界
   if(post.isPresent()&&levelOf(level,post.get().dim())==level)cell=freeSlot(level,post.get(),takenBy(level,npc.getOrgId(),List.of(npc)));}
  obey(npc,q.order(),by,q.orderAt(),cell);}

 /** 一次命令的結果：message 給人看，cells 是守點的格子（畫面標示用）。 */
 public record Outcome(boolean ok,String message,int count,List<net.minecraft.core.BlockPos> cells){
  static Outcome fail(String why){return new Outcome(false,why,0,List.of());}}

 /** 指揮棒、兵團畫面、上帝視角共用的唯一下令入口。squadId 空=整個組織；post 只有守點要給。 */
 public static Outcome order(ServerLevel level,String orgId,String squadId,String order,UUID by,Formation.Post post){
  OrgData data=OrgData.get(level);boolean wholeOrg=squadId.isBlank();
  if(data.org(orgId)==null)return Outcome.fail("下令失敗：找不到這個組織（可能已被刪除）。");
  if(!wholeOrg&&data.squad(squadId)==null)return Outcome.fail("下令失敗：找不到這個小隊，先重新整理。");
  if(!OrgTree.validOrder(order))return Outcome.fail("下令失敗：不認得的命令「"+order+"」（只能召集/待命/巡邏/守點/解散）。");
  if(order.equals("FOLLOW")&&by==null)return Outcome.fail("下令失敗：召集需要下令者本人，主控台不能召集。");
  ServerLevel there=post==null?null:levelOf(level,post.dim());
  if(order.equals("MOVE")&&there==null)return Outcome.fail("下令失敗：守點需要指定一個地點。");
  // 記錄命令：全組織=每個小隊都更新；單小隊只更新該隊。不在場的人回來後由 catchUp 補做
  long at=level.getServer().overworld().getGameTime();String who=by==null?"":by.toString();
  for(var q:new ArrayList<>(data.squads()))
   if(orgId.equals(q.orgId())&&(wholeOrg||squadId.equals(q.id())))data.putSquad(q.ordered(order,at,who,post==null?"":post.encode()));
  List<CustomNpc> mine=membersOf(level,orgId,squadId);
  List<CustomNpc> free=new ArrayList<>(mine);free.removeIf(CustomNpc::isHired);
  var taken=there==null?null:takenBy(there,orgId,free);
  List<net.minecraft.core.BlockPos> cells=new ArrayList<>();int away=0;
  for(CustomNpc npc:free){
   net.minecraft.core.BlockPos cell=null;
   if(there!=null){if(npc.level()==there)cells.add(cell=freeSlot(there,post,taken));else away++;}
   obey(npc,order,by,at,cell);}
  int hired=mine.size()-free.size();
  String scope=wholeOrg?"整個組織「"+data.org(orgId).name()+"」":"小隊「"+data.squad(squadId).name()+"」";
  return new Outcome(true,scope+"命令「"+OrgTree.orderLabel(order)+"」已下給 "+free.size()+" 人"
   +(hired>0?"；"+hired+" 人受僱中，合約結束才會照做":"")+(away>0?"；"+away+" 人在別的世界，先原地待命":"")
   +"。不在附近的隊員，回到載入範圍後會補做。",free.size(),cells);}

 /** 目前載入的隊員，隊長（階級高）在前；squadId 空=整個組織。 */
 public static List<CustomNpc> membersOf(ServerLevel level,String orgId,String squadId){
  List<CustomNpc> loaded=loadedMembers(level);Map<String,CustomNpc> byId=new HashMap<>();
  List<OrgTree.Member> snaps=new ArrayList<>();
  for(CustomNpc n:loaded){snaps.add(memberOf(n));byId.put(n.getUUID().toString(),n);}
  List<CustomNpc> out=new ArrayList<>();
  for(var m:OrgTree.orderTargets(snaps,orgId,squadId))out.add(byId.get(m.uuid()));
  out.sort(Comparator.comparingInt(CustomNpc::getRankValue).reversed().thenComparing(CustomNpc::getUUID));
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
   if(op.equals("order")&&data.org(orgId)==null)return "下令失敗：還沒有「"+orgName+"」，先按「批次造兵」。";
   if(data.org(orgId)==null)data.putOrg(new OrgModel.Org(orgId,OrgModel.clean(orgName,24),"",0));
   if(op.equals("create_org"))return "組織「"+orgName+"」已建立。";
   String squadName=o.has("squad")?o.get("squad").getAsString():"第一小隊";
   boolean wholeOrg=explicit&&(!o.has("squadId")||o.get("squadId").getAsString().isBlank());
   String squadId=explicit?(wholeOrg?"":OrgModel.id(o.get("squadId").getAsString()))
    :OrgModel.id(orgId+"_"+squadName);
   if(op.equals("order")){
     String order=o.has("order")?o.get("order").getAsString():"FOLLOW";
     if(!wholeOrg&&data.squad(squadId)==null)
       return explicit?"下令失敗：找不到這個小隊，先重新整理組織樹。":"下令失敗：「"+orgName+"」還沒有"+squadName+"，先按「批次造兵」。";
     return order(level,orgId,squadId,order,followUuid,null).message();}
   if(!op.equals("batch"))return "兵團操作失敗：不認得的動作「"+op+"」。";
   long now=level.getServer().overworld().getGameTime();
   // batch spawn 1-30: first is captain Hero rank70, rest Unit rank20 (mage every 5th if profession mage mix)
   int count=OrgModel.clampBatch(o.has("count")?o.get("count").getAsInt():10);
   OrgModel.BatchLook look=OrgModel.batchLook(orgName);
   String prof=o.has("profession")?o.get("profession").getAsString():look.profession();
   var before=data.squad(squadId);String leaderUuid=before==null?"":before.leaderUuid();int made=0,already=0;boolean hasCaptain=false;
   for(CustomNpc m:loadedMembers(level))if(squadId.equals(m.getSquadId())){already++;hasCaptain|=m.getUUID().toString().equals(leaderUuid);}
   for(int i=0;i<count;i++){
     boolean captain=i==0&&!hasCaptain;boolean mage=prof.contains("魔法")||(!captain&&i%5==4&&!look.mage().isEmpty());
     String name=(captain?look.captain():mage?look.mage().isEmpty()?"魔法師":look.mage():look.soldier())+"-"+(already+i+1);
     double ang=i*2.399963;double rad=1.5+0.45*Math.sqrt(i);
     var npc=NpcSpawner.spawn(level,pos.add(Math.cos(ang)*rad,0,Math.sin(ang)*rad+2),
       yRot,name,captain?orgName+"的隊長，帶隊護衛。":mage?orgName+"的魔法師，會施放魔法。":orgName+"的"+look.soldier()+"，聽隊長命令。",i%31);
     npc.setProfession(mage?"魔法師":prof);
     npc.setOrgAssignment(orgId,squadId,captain?70:20,captain?look.captain():mage?"魔法師":look.soldier(),!captain);
     if(followUuid!=null)npc.setBehavior(CustomNpc.Behavior.FOLLOW,followUuid);else npc.setBehavior(CustomNpc.Behavior.STAY,null);
     npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
       new ItemStack(mage?Items.BLAZE_ROD:Items.IRON_SWORD));
     if(captain){leaderUuid=npc.getUUID().toString();
       npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));}
     // 不掉落：復活會把裝備原樣帶回來，死掉又掉一份就變成複製
     for(var slot:net.minecraft.world.entity.EquipmentSlot.values())npc.setDropChance(slot,0.0F);
     npc.setOrgOrderSeen(now);made++;}
   data.putSquad(new OrgModel.Squad(squadId,orgId,squadName,leaderUuid,"FOLLOW",before==null?now:before.orderAt(),followUuid==null?"":followUuid.toString(),""));
   if(followUuid!=null)BatonService.remember(followUuid,orgId,squadId);
   return orgName+"・"+squadName+"：造好 "+made+" 人"+(hasCaptain?"（隊長還在，只補隊員）":"（含隊長）");
  }catch(Exception e){return "兵團操作失敗："+e.getMessage();}
 }
}
