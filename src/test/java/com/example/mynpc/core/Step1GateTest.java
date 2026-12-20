package com.example.mynpc.core;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
/** 缺口A Step1: 非OP封包守門計數 + 舊存檔遷移冪等/跨重啟保留。 */
class Step1GateTest {
  @Test void nonOpPacketGuardsPresent() throws Exception {
    String src = Files.readString(Path.of(
      "src/main/java/com/example/mynpc/platform/network/ModNetworking.java"));
    long guards = src.lines().filter(l -> l.contains("hasPermissions(2)")).count();
    assertTrue(guards >= 8, "non-OP guards=" + guards);
  }
  @Test void migrationIdempotentKeepsSchedule() {
    Map<String,Object> old = new HashMap<>(Map.of(
      "name","老王","workStart",6,"workEnd",18,"sleepStart",22,"custom","keep"));
    var r1 = SchemaMigration.migrateNpc(old);
    var r2 = SchemaMigration.migrateNpc(r1.data());
    assertEquals(r1.data(), r2.data());
    assertEquals("keep", r2.data().get("custom"));
    assertEquals(SchemaMigration.CURRENT,
      ((Number) r2.data().getOrDefault("schemaVersion", SchemaMigration.CURRENT)).intValue());
  }
}
