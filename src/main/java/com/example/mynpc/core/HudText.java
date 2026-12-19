package com.example.mynpc.core;
import java.util.ArrayList;
import java.util.List;
/** alpha1.14 HUD 文字夾寬：估算像素寬（全形9/半形6/空白4）換行，Scale2/3/4 不切邊。 */
public final class HudText {
private HudText() {}
public static int estWidth(String s) {
int w = 0;
for (int i = 0; i < s.length(); i++) {
char c = s.charAt(i);
w += c == ' ' ? 4 : c < 128 ? 6 : 9;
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
int cut = Math.max(1, maxWidth / 9);
out.add(token.substring(0, Math.min(cut, token.length())));
token = token.substring(Math.min(cut, token.length()));
}
cur.append(token);
}
if (cur.length() > 0) out.add(cur.toString().strip());
return out;
}
}
