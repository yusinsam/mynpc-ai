package com.example.mynpc.platform.client;
import com.example.mynpc.platform.network.MenuPayloads;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;
/** Slice2 組織兵團 UI：批次造兵 1-30、組織/小隊、命令。Server 權威。 */
public class OrgScreen extends Screen{
 private int count=10;private String org="王國兵團";private String squad="第一小隊";
 private final List<Button> btns=new ArrayList<>();
 public OrgScreen(){super(Component.literal("組織兵團"));}
 private void send(String json){PacketDistributor.sendToServer(new MenuPayloads.Action("org",json));}
 @Override protected void init(){clearWidgets();btns.clear();
  int w=Math.min(300,width-16),x=width/2-w/2,y=Math.max(30,height/2-110);
  add(x,y,w,"組織："+org+"（點切換）",b->{org=org.equals("王國兵團")?"商會護衛":org.equals("商會護衛")?"賽博保全":"王國兵團";init();});
  add(x,y+24,w,"小隊："+squad+"（點切換）",b->{squad=squad.equals("第一小隊")?"第二小隊":"第一小隊";init();});
  add(x,y+48,w,"人數："+count+"（1-30，點 +1，Shift 點 -1）",b->{count=Math.max(1,Math.min(30,count+(hasShiftDown()?-1:1)));init();});
  add(x,y+76,w,"⚔ 批次造兵（隊長+士兵+魔法師）",b->{send("{\"op\":\"batch\",\"org\":\""+org+"\",\"squad\":\""+squad+"\",\"count\":"+count+"}");onClose();});
  add(x,y+104,w,"命令：跟隨我",b->{send(order("FOLLOW"));onClose();});
  add(x,y+128,w,"命令：原地待命",b->{send(order("STAY"));onClose();});
  add(x,y+152,w,"命令：巡邏",b->{send(order("PATROL"));onClose();});
  add(x,y+180,w,"關閉（Esc）",b->onClose());
 }
 private String order(String o){return "{\"op\":\"order\",\"org\":\""+org+"\",\"squad\":\""+squad+"\",\"order\":\""+o+"\"}";}
 private void add(int x,int y,int w,String label,Button.OnPress p){
  Button b=Button.builder(Component.literal(label),p).bounds(x,y,w,20).build();btns.add(b);addRenderableWidget(b);}
 @Override public void render(GuiGraphics g,int mx,int my,float pt){super.render(g,mx,my,pt);
  g.drawCenteredString(font,"⚔ 組織兵團（Slice2）",width/2,Math.max(12,height/2-132),0xFFFFFF);
  g.drawCenteredString(font,"隊長有光環，士兵是 Unit 輕量層，魔法師會真魔法",width/2,Math.max(24,height/2-120),0xAAAAAA);}
}
