package com.example.mynpc.platform.book;

import com.example.mynpc.core.MemoryStore;
import com.example.mynpc.core.Message;
import com.example.mynpc.core.Relations;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.chat.ChatService;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.relation.NpcRegistryData;
import com.mojang.logging.LogUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
* 1.8.1 成書傳記憶：把 NPC 的人設/記憶/釘選/關係/年表寫成原版成書（written_book），
* 之後手持成書右鍵另一隻 NPC（或 /mynpc book read）把內容摘要讀進他的釘選記憶，
* 記憶可跨 NPC、跨存檔傳承（書是原版物品，丟箱子/帶去別的世界都行）。
*
* 防刷：產書/讀書冷卻、頁數與字數截斷、讀書以內容雜湊防重複、
* 釘選上限 5 條內最多寫 3 條（不一次洗掉他原本的大事）。
*/
public final class MemoryBookService {
private static final Logger LOGGER = LogUtils.getLogger();
private MemoryBookService() {}

public static final int MAX_PAGES = 16;
private static final int PAGE_CHARS = 420; // 閱讀舒適長度（原版上限 1024）
private static final int SECTION_CHARS = 1600; // 每段上限，超過截斷
private static final int PIN_CHARS = 180; // 每條釘選上限
private static final long CREATE_COOLDOWN_MS = 20_000L;
private static final long READ_COOLDOWN_MS = 30_000L;
private static final Map<String, Long> CREATE_COOLDOWN = new ConcurrentHashMap<>();
private static final Map<String, Long> READ_COOLDOWN = new ConcurrentHashMap<>();

/** 產書冷卻檢查（key=玩家或 console + NPC）。回傳還要等幾秒，0=可以。 */
public static long createCooldownLeft(String actorKey, CustomNpc npc) {
return cooldownLeft(CREATE_COOLDOWN, actorKey + "|" + npc.getUUID(), CREATE_COOLDOWN_MS);
}

public static void markCreated(String actorKey, CustomNpc npc) {
CREATE_COOLDOWN.put(actorKey + "|" + npc.getUUID(), System.currentTimeMillis());
}

private static long cooldownLeft(Map<String, Long> map, String key, long cooldownMs) {
Long last = map.get(key);
if (last == null) return 0;
long left = cooldownMs - (System.currentTimeMillis() - last);
return left <= 0? 0: (left + 999) / 1000;
}

/**
* 產生原版成書：標題「X 的記憶」、作者 NPC 名，分段分頁
* （人設摘要/記憶摘要/釘選事件/關係要點/歷史年表相關條目）。
*/
public static ItemStack createBook(ServerLevel level, CustomNpc npc) {
ChatService.syncMemoryForBook(npc); // 先把 MemoryStore 最新狀態寫回 entity
String name = npc.getNpcName().isBlank()? "無名 NPC": npc.getNpcName();
List<String> pages = new ArrayList<>();

StringBuilder persona = new StringBuilder();
persona.append(name);
if (!npc.getData().profession.isBlank()) persona.append("（").append(npc.getData().profession).append("）");
persona.append("\n特質：").append(Traits.names(npc.getTraits()));
if (!npc.getFactionId().isBlank() &&!"none".equals(npc.getFactionId())) {
persona.append("\n勢力：").append(com.example.mynpc.core.Factions.name(npc.getFactionId()));
}
persona.append("\n\n").append(npc.getData().personaPrompt.isBlank()
? "（沒有寫人設）": npc.getData().personaPrompt);
addSection(pages, "人設摘要", persona.toString());

StringBuilder memory = new StringBuilder();
String summary = npc.getMemorySummary();
memory.append(summary.isBlank()? "（尚無長期記憶摘要）": summary);
List<Message> history = MemoryStore.parseHistoryJson(npc.getMemoryHistoryJson());
if (!history.isEmpty()) {
memory.append("\n\n最近對話：");
int from = Math.max(0, history.size() - 6);
for (int i = from; i < history.size(); i++) {
Message m = history.get(i);
String speaker = "model".equals(m.role())? name
: (m.speaker().isBlank()? "玩家": m.speaker());
memory.append("\n").append(speaker).append("：").append(m.text());
}
}
addSection(pages, "記憶摘要", memory.toString());

StringBuilder pinned = new StringBuilder();
if (npc.getPinnedMemories().isEmpty()) {
pinned.append("（尚無釘選大事）");
} else {
for (String line: npc.getPinnedMemories()) pinned.append("・").append(line).append("\n");
}
addSection(pages, "釘選事件", pinned.toString().strip());

StringBuilder relations = new StringBuilder();
List<Relations.Edge> edges = new ArrayList<>(npc.getRelations());
edges.sort((a, b) -> Integer.compare(Math.abs(b.affinity()), Math.abs(a.affinity())));
if (edges.isEmpty()) {
relations.append("（沒有關係邊）");
} else {
for (Relations.Edge e: edges.subList(0, Math.min(8, edges.size()))) {
String other = e.toName().isBlank()? e.toTemplateId(): e.toName();
relations.append("・").append(other);
if (!e.type().isBlank()) relations.append("（").append(e.type()).append("）");
String attitude = Relations.attitudeWord(e.affinity());
relations.append(attitude.isBlank()? "，關係普通": "，" + attitude);
relations.append("，好感 ").append(e.affinity());
if (e.gone()) relations.append("，已離開");
if (!e.note().isBlank()) relations.append("\n ").append(e.note());
relations.append("\n");
}
}
addSection(pages, "關係要點", relations.toString().strip());

StringBuilder chronicle = new StringBuilder();
List<NpcRegistryData.HistoryEntry> related = new ArrayList<>();
for (NpcRegistryData.HistoryEntry h: NpcRegistryData.get(level).history()) {
if (h.text().contains(name)) related.add(h);
}
if (related.isEmpty()) {
chronicle.append("（年表裡沒有提到").append(name).append("的條目）");
} else {
int from = Math.max(0, related.size() - 10);
for (int i = from; i < related.size(); i++) {
NpcRegistryData.HistoryEntry h = related.get(i);
chronicle.append("第 ").append(h.day()).append(" 天：").append(h.text()).append("\n");
}
}
addSection(pages, "歷史年表", chronicle.toString().strip());

while (pages.size() > MAX_PAGES) pages.remove(pages.size() - 1);
String title = truncate(name + " 的記憶", WrittenBookContent.TITLE_MAX_LENGTH);
List<Filterable<Component>> bookPages = new ArrayList<>();
for (String page: pages) {
bookPages.add(Filterable.passThrough(Component.literal(truncate(page, 900))));
}
ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
Filterable.passThrough(title), truncate(name, 32), 0, bookPages, true));
LOGGER.info("[MyNPC] memory book created npc={} title={} pages={} chars={}",
name, title, bookPages.size(),
pages.stream().mapToInt(String::length).sum());
return book;
}

private static void addSection(List<String> pages, String header, String body) {
String clean = truncate(body == null? "": body.strip(), SECTION_CHARS);
if (clean.isBlank()) clean = "（無）";
int index = 0;
int part = 0;
while (index < clean.length() && pages.size() < MAX_PAGES) {
int end = Math.min(clean.length(), index + PAGE_CHARS);
if (end < clean.length()) {
int newline = clean.lastIndexOf('\n', end);
if (newline > index + PAGE_CHARS / 2) end = newline;
}
String chunk = clean.substring(index, end).strip();
pages.add("\u3010" + header + (part > 0 ? "・續" : "") + "\u3011\n" + chunk);
index = end;
while (index < clean.length() && clean.charAt(index) == '\n') index++;
part++;
}
}

/** 這本書是不是可以讀給 NPC 聽的書（成書或書與羽毛筆）。 */
public static boolean isReadableBook(ItemStack stack) {
return stack!= null &&!stack.isEmpty()
&& (stack.has(DataComponents.WRITTEN_BOOK_CONTENT)
|| stack.has(DataComponents.WRITABLE_BOOK_CONTENT));
}

/**
* 把書讀給 NPC 聽：內容摘要寫進釘選記憶（上限內、防重複、標來源書名）。
* player 可為 null（主控台代讀）。回傳給操作者看的白話結果。
*/
public static String readBookToNpc(ServerPlayer player, CustomNpc npc, ItemStack book) {
if (!isReadableBook(book)) return "手上這本讀不了：要拿成書或書與筆（右鍵他、按［贈書學習］、/mynpc book read 效果都一樣）。";
String title = "無標題的書";
String author = "";
List<String> pageTexts = new ArrayList<>();
WrittenBookContent written = book.get(DataComponents.WRITTEN_BOOK_CONTENT);
if (written!= null) {
title = written.title().raw();
author = written.author();
for (Component page: written.getPages(false)) pageTexts.add(page.getString());
} else {
WritableBookContent writable = book.get(DataComponents.WRITABLE_BOOK_CONTENT);
if (writable!= null) writable.getPages(false).forEach(pageTexts::add);
}
if (title == null || title.isBlank()) title = "無標題的書";
title = truncate(title.strip(), 32);
author = author == null? "": truncate(author.strip(), 32);
String fullText = String.join("\n", pageTexts);
if (fullText.isBlank()) return "《" + title + "》是空的，沒什麼可讀的。";
fullText = truncate(fullText, 8000);

String hash = Integer.toHexString((title + "|" + author + "|" + fullText).hashCode());
String marker = "[#" + hash + "]";
for (String pinned: npc.getPinnedMemories()) {
if (pinned.contains(marker)) {
return npc.getNpcName() + " 已經讀過《" + title + "》了，不用再讀一次。";
}
}
String actorKey = player == null? "console": player.getUUID().toString();
long left = cooldownLeft(READ_COOLDOWN, actorKey + "|" + npc.getUUID(), READ_COOLDOWN_MS);
if (left > 0) {
return "讀太快了，" + npc.getNpcName() + " 需要消化一下（約 " + left + " 秒後再讀）。";
}

List<String> entries = summarizeForPinned(title, author, pageTexts, fullText, marker);
if (entries.isEmpty()) return "《" + title + "》裡沒有能記住的內容。";
for (String entry: entries) npc.pinMemory(entry);
npc.gainGrowthXp(com.example.mynpc.core.Growth.XP_BOOK, "book");
READ_COOLDOWN.put(actorKey + "|" + npc.getUUID(), System.currentTimeMillis());
LOGGER.info("[MyNPC] memory book read npc={} title={} author={} pages={} pinnedAdded={} pinnedTotal={} by={}",
npc.getNpcName(), title, author, pageTexts.size(), entries.size(),
npc.getPinnedMemories().size(),
player == null? "console": player.getGameProfile().getName());
if (player != null) {
long day = player.serverLevel().getDayTime() / 24000L;
NpcRegistryData.get(player.serverLevel()).addHistory(day, "book",
npc.getNpcName() + " 讀了《" + title + "》，記在心裡");
}
return "已把《" + title + "》讀給 " + npc.getNpcName() + " 聽，他記住了 "
+ entries.size() + " 條（釘選記憶共 " + npc.getPinnedMemories().size() + "/5 條，書還在你手上）。";
}

/** 書內容 → 最多 3 條釘選：記憶摘要一條、釘選事件一條、關係/年表一條；一般書取開頭摘要。 */
private static List<String> summarizeForPinned(String title, String author,
List<String> pageTexts, String fullText,
String marker) {
String memory = sectionText(pageTexts, "記憶摘要");
String pinned = sectionText(pageTexts, "釘選事件");
String relations = sectionText(pageTexts, "關係要點");
String chronicle = sectionText(pageTexts, "歷史年表");
String persona = sectionText(pageTexts, "人設摘要");
List<String> entries = new ArrayList<>();
String source = "《" + title + "》" + (author.isBlank()? "": "（" + author + "）");
if (memory.isBlank() && pinned.isBlank() && persona.isBlank()) {
// 不是 MyNPC 產的書：取全文開頭當摘要，一樣標來源
String excerpt = collapse(fullText);
entries.add(truncate("讀過" + source + "：" + excerpt, PIN_CHARS - marker.length() - 1)
+ " " + marker);
return entries;
}
String main =!memory.isBlank()? memory: persona;
entries.add(truncate("讀過" + source + "：" + collapse(main),
PIN_CHARS - marker.length() - 1) + " " + marker);
if (!pinned.isBlank() &&!pinned.contains("尚無釘選")) {
entries.add(truncate(source + "釘選：" + collapse(pinned), PIN_CHARS));
}
StringBuilder extra = new StringBuilder();
if (!relations.isBlank() &&!relations.contains("沒有關係邊")) extra.append(collapse(relations));
if (!chronicle.isBlank() &&!chronicle.contains("沒有提到")) {
if (!extra.isEmpty()) extra.append("；");
extra.append(collapse(chronicle));
}
if (!extra.isEmpty() && entries.size() < 3) {
entries.add(truncate(source + "關係/年表：" + extra, PIN_CHARS));
}
return entries;
}

/** 取出某段落（…）的內文，含續頁；沒有回空字串。 */
private static String sectionText(List<String> pageTexts, String header) {
StringBuilder sb = new StringBuilder();
for (String page: pageTexts) {
String text = page.strip();
if (text.startsWith("\u3010" + header + "\u3011")
                    || text.startsWith("\u3010" + header + "・續\u3011")) {
int newline = text.indexOf('\n');
if (newline >= 0) {
if (!sb.isEmpty()) sb.append("\n");
sb.append(text.substring(newline + 1).strip());
}
}
}
return sb.toString().strip();
}

private static String collapse(String text) {
return text == null? "": text.replaceAll("\\s+", " ").strip();
}

private static String truncate(String text, int maxChars) {
if (text == null) return "";
return text.length() <= maxChars? text: text.substring(0, Math.max(0, maxChars - 1)) + "…";
}
}
