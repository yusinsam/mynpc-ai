package com.example.mynpc.core;
import java.util.ArrayList;
import java.util.List;
/** alpha1.14 HUD 文字夾寬：估算像素寬（全形9/半形6/空白4/emoji與符號12）換行，
 * Scale2/3/4 不切邊；每行估算寬不超過 maxWidth（單字元本身超寬除外）。 */
public final class HudText {
private HudText() {}
public static int estWidth(String s) {
int w = 0;
for (int i = 0; i < s.length(); ) {
int cp = s.codePointAt(i);
i += Character.charCount(cp);
if (cp == ' ') w += 4;
else if (cp < 128) w += 6;
else if (cp >= 0x1F000 || (cp >= 0x2600 && cp <= 0x27BF)) w += 12; // emoji/符號較寬
else w += 9;
}
return w;
}
public static List<String> wrap(String s, int maxWidth) {
List<String> out = new ArrayList<>();
if (s == null || s.isBlank() || maxWidth <= 0) return out;
StringBuilder cur = new StringBuilder();
for (String token : s.split("(?<= )|(?=：)|(?<=、)")) {
if (cur.length() > 0 && estWidth(cur.toString()) + estWidth(token) > maxWidth) {
out.add(cur.toString().strip());
cur.setLength(0);
}
while (estWidth(token) > maxWidth && token.length() > 1) {
int cut = 1;
while (cut < token.length()
        && estWidth(token.substring(0, cut + 1)) <= maxWidth) cut++;
out.add(token.substring(0, cut));
token = token.substring(cut);
}
cur.append(token);
}
if (cur.length() > 0 && !cur.toString().isBlank()) out.add(cur.toString().strip());
return out;
}
}
