package com.example.mynpc.core;
import java.util.*;
/** alpha1.16 舊資料遷移：純函式、冪等、補預設不刪玩家資料。
 * schemaVersion 缺失=舊版(1)，遷到 2：dutyMode/homePlaceId/priority/maxHealth。 */
public final class SchemaMigration {
  public static final int CURRENT = 2;
  private SchemaMigration() {}
  public record Result(Map<String, Object> data, List<String> applied) {}
  public static Result migrateNpc(Map<String, Object> in) {
    Map<String, Object> d = new LinkedHashMap<>(in == null ? Map.of() : in);
    List<String> applied = new ArrayList<>();
    int v = d.get("schemaVersion") instanceof Number n ? n.intValue() : 1;
    if (v >= CURRENT) return new Result(d, applied);
    if (!d.containsKey("dutyMode") || d.get("dutyMode") == null) {
      d.put("dutyMode", "NIGHT_WATCH".equals(d.get("placeRole")) ? "NO_SLEEP" : "SCHEDULED");
      applied.add("dutyMode");
    }
    if (!d.containsKey("homePlaceId")) { d.put("homePlaceId", null); applied.add("homePlaceId"); }
    if (!(d.get("priority") instanceof Number)) {
      String role = String.valueOf(d.getOrDefault("placeRole", ""));
      d.put("priority", switch (role) { case "OWNER" -> 3; case "CLERK" -> 2;
          case "NIGHT_WATCH" -> 0; default -> 1; });
      applied.add("priority");
    }
    if (!(d.get("maxHealth") instanceof Number n) || n.doubleValue() <= 0) {
      d.put("maxHealth", 20.0); applied.add("maxHealth");
    }
    List<Object> mig = new ArrayList<>();
    if (d.get("appliedMigrations") instanceof List<?> l) mig.addAll(l);
    if (!mig.contains("schema-1-to-2")) mig.add("schema-1-to-2");
    d.put("appliedMigrations", mig);
    d.put("schemaVersion", CURRENT);
    applied.add("schemaVersion");
    return new Result(d, applied);
  }
}
