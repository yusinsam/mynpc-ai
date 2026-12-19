package com.example.mynpc.platform.org;
import com.example.mynpc.core.OrgModel;
import net.minecraft.core.HolderLookup;import net.minecraft.nbt.*;import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;import java.util.*;
public final class OrgData extends SavedData{
 public static final String DATA_NAME="mynpc_orgs";
 public static final Factory<OrgData> FACTORY=new Factory<>(OrgData::new,OrgData::load);
 private final Map<String,OrgModel.Org> orgs=new LinkedHashMap<>();
 private final Map<String,OrgModel.Squad> squads=new LinkedHashMap<>();
 public static OrgData get(ServerLevel l){return l.getDataStorage().computeIfAbsent(FACTORY,DATA_NAME);}
 public Collection<OrgModel.Org> orgs(){return orgs.values();}
 public Collection<OrgModel.Squad> squads(){return squads.values();}
 public OrgModel.Org org(String id){return orgs.get(id);}
 public OrgModel.Squad squad(String id){return squads.get(id);}
 public void putOrg(OrgModel.Org o){orgs.put(o.id(),o);setDirty();}
 public void putSquad(OrgModel.Squad q){squads.put(q.id(),q);setDirty();}
 @Override public CompoundTag save(CompoundTag t,HolderLookup.Provider p){
  t.putInt("SchemaVersion",com.example.mynpc.core.SchemaMigration.CURRENT);ListTag a=new ListTag();orgs.values().forEach(o->a.add(StringTag.valueOf(OrgModel.encodeOrg(o))));t.put("orgs",a);
  ListTag b=new ListTag();squads.values().forEach(q->b.add(StringTag.valueOf(OrgModel.encodeSquad(q))));t.put("squads",b);return t;}
 public static OrgData load(CompoundTag t,HolderLookup.Provider p){OrgData d=new OrgData();
  if(t.contains("orgs",Tag.TAG_LIST))for(Tag x:t.getList("orgs",Tag.TAG_STRING)){var o=OrgModel.decodeOrg(x.getAsString());if(o!=null)d.orgs.put(o.id(),o);}
  if(t.contains("squads",Tag.TAG_LIST))for(Tag x:t.getList("squads",Tag.TAG_STRING)){var q=OrgModel.decodeSquad(x.getAsString());if(q!=null)d.squads.put(q.id(),q);}
  return d;}
}
