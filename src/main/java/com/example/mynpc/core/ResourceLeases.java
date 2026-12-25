package com.example.mynpc.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 資源租約（純 Java、零 Minecraft 依賴）。床走 platform/entity/BedLeases，門走 DoorCoordinator。
 *
 * 床／門／站位是多人連鎖的共享資源：搶床、卡門、搶站位。
 * 本類把 claim/release 配對、到期、對帳收成單一權威，失敗一律回
 * Outcome＋holder，不靜默、不回 null。時間只用呼叫端傳入的單調 tick。
 *
 * 策略差異：
 * - BED：獨佔、不可搶佔；起床 release，對帳清死者髒鎖。
 * - DOOR：獨佔＋FIFO 排隊；release 自動讓給隊首，防 1 格門雙向死鎖。
 * - SLOT：獨佔＋優先權搶佔；高優先（店長）可踢低優先（店員），
 *   被踢者名字回在 evictedOwner，呼叫端負責讓他去備用格。
 */
public final class ResourceLeases {

    public enum Kind { BED, DOOR, SLOT }

    public enum Outcome { GRANTED, ALREADY_HELD, HELD_BY_OTHER, QUEUED, PREEMPTED }

    /** holder：目前持有者（GRANTED/PREEMPTED/ALREADY_HELD 時為自己）。 */
    public record Claim(Outcome outcome, String holder, String evictedOwner, int queuePosition) {
        public boolean granted() {
            return outcome == Outcome.GRANTED || outcome == Outcome.ALREADY_HELD
                    || outcome == Outcome.PREEMPTED;
        }
    }

    public record Lease(Kind kind, String key, String owner,
                        long grantedTick, long expiresTick, int priority) {}

    /** nextHolder：DOOR release 後自動遞補的隊首，無則空字串。 */
    public record Release(boolean released, String nextHolder) {}

    private record Id(Kind kind, String key) {}

    private final Map<Id, Lease> leases = new HashMap<>();
    private final Map<Id, ArrayDeque<String>> doorQueues = new HashMap<>();

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " 不可空白");
        }
    }

    private static void requireTtl(long ttlTicks) {
        if (ttlTicks <= 0) throw new IllegalArgumentException("ttlTicks 必須 > 0");
    }

    /**
     * 申請租約。priority 只對 SLOT 有意義（越大越高）。
     * 過期租約視同不存在（DOOR 先遞補排隊者，公平優先於新申請者）。
     */
    public Claim claim(Kind kind, String key, String owner, long nowTick, long ttlTicks, int priority) {
        require(key, "key");
        require(owner, "owner");
        requireTtl(ttlTicks);
        Id id = new Id(kind, key);
        expireOne(id, nowTick, ttlTicks);
        Lease current = leases.get(id);
        if (current == null) {
            // DOOR 有人排隊時新來者不得插隊（expireOne 已遞補隊首，
            // 走到這裡代表佇列空或佇列只剩自己）。
            ArrayDeque<String> queue = doorQueues.get(id);
            if (kind == Kind.DOOR && queue != null && !queue.isEmpty()
                    && !queue.peekFirst().equals(owner)) {
                return enqueue(id, owner);
            }
            if (queue != null) queue.remove(owner);
            leases.put(id, new Lease(kind, key, owner, nowTick, nowTick + ttlTicks, priority));
            return new Claim(Outcome.GRANTED, owner, "", 0);
        }
        if (current.owner().equals(owner)) {
            leases.put(id, new Lease(kind, key, owner, current.grantedTick(),
                    nowTick + ttlTicks, Math.max(current.priority(), priority)));
            return new Claim(Outcome.ALREADY_HELD, owner, "", 0);
        }
        if (kind == Kind.SLOT && priority > current.priority()) {
            leases.put(id, new Lease(kind, key, owner, nowTick, nowTick + ttlTicks, priority));
            return new Claim(Outcome.PREEMPTED, owner, current.owner(), 0);
        }
        if (kind == Kind.DOOR) return enqueue(id, owner);
        return new Claim(Outcome.HELD_BY_OTHER, current.owner(), "", 0);
    }

    private Claim enqueue(Id id, String owner) {
        ArrayDeque<String> queue = doorQueues.computeIfAbsent(id, k -> new ArrayDeque<>());
        if (!queue.contains(owner)) queue.addLast(owner);
        int position = 1;
        for (String waiting : queue) {
            if (waiting.equals(owner)) break;
            position++;
        }
        Lease current = leases.get(id);
        return new Claim(Outcome.QUEUED, current == null ? "" : current.owner(), "", position);
    }

    /** 釋放自己的租約；不是持有者回 released=false（不靜默、不誤刪他人）。 */
    public Release release(Kind kind, String key, String owner, long nowTick, long nextTtlTicks) {
        require(key, "key");
        require(owner, "owner");
        requireTtl(nextTtlTicks);
        Id id = new Id(kind, key);
        ArrayDeque<String> queue = doorQueues.get(id);
        if (queue != null) queue.remove(owner);
        Lease current = leases.get(id);
        if (current == null || !current.owner().equals(owner)) {
            return new Release(false, "");
        }
        leases.remove(id);
        return new Release(true, promoteDoor(id, nowTick, nextTtlTicks));
    }

    /** 心跳續約；不是持有者回 false，呼叫端須當失敗處理。 */
    public boolean renew(Kind kind, String key, String owner, long nowTick, long ttlTicks) {
        require(key, "key");
        require(owner, "owner");
        requireTtl(ttlTicks);
        Id id = new Id(kind, key);
        Lease current = leases.get(id);
        if (current == null || !current.owner().equals(owner) || nowTick >= current.expiresTick()) {
            return false;
        }
        leases.put(id, new Lease(kind, key, owner, current.grantedTick(),
                nowTick + ttlTicks, current.priority()));
        return true;
    }

    /** 清掉所有到期租約，回傳被清掉的清單（DOOR 會遞補隊首）。 */
    public List<Lease> expireAll(long nowTick, long nextTtlTicks) {
        requireTtl(nextTtlTicks);
        List<Lease> expired = new ArrayList<>();
        for (Id id : List.copyOf(leases.keySet())) {
            Lease lease = leases.get(id);
            if (lease != null && nowTick >= lease.expiresTick()) {
                expired.add(lease);
                leases.remove(id);
                promoteDoor(id, nowTick, nextTtlTicks);
            }
        }
        return expired;
    }

    /**
     * 對帳兜底：不在 aliveOwners 內的持有者／排隊者全清（死亡、卸載、
     * 髒退出），DOOR 遞補。回傳被清掉的租約清單。
     */
    public List<Lease> reconcile(Set<String> aliveOwners, long nowTick, long nextTtlTicks) {
        requireTtl(nextTtlTicks);
        List<Lease> removed = new ArrayList<>();
        for (Id id : List.copyOf(leases.keySet())) {
            Lease lease = leases.get(id);
            if (lease != null && !aliveOwners.contains(lease.owner())) {
                removed.add(lease);
                leases.remove(id);
            }
        }
        for (ArrayDeque<String> queue : doorQueues.values()) {
            queue.removeIf(owner -> !aliveOwners.contains(owner));
        }
        for (Id id : List.copyOf(doorQueues.keySet())) {
            if (!leases.containsKey(id)) promoteDoor(id, nowTick, nextTtlTicks);
        }
        return removed;
    }

    private void expireOne(Id id, long nowTick, long nextTtlTicks) {
        Lease current = leases.get(id);
        if (current != null && nowTick >= current.expiresTick()) {
            leases.remove(id);
            promoteDoor(id, nowTick, nextTtlTicks);
        }
    }

    private String promoteDoor(Id id, long nowTick, long ttlTicks) {
        if (id.kind() != Kind.DOOR || leases.containsKey(id)) return "";
        ArrayDeque<String> queue = doorQueues.get(id);
        if (queue == null || queue.isEmpty()) return "";
        String next = queue.pollFirst();
        leases.put(id, new Lease(Kind.DOOR, id.key(), next, nowTick, nowTick + ttlTicks, 0));
        return next;
    }

    public Optional<String> ownerOf(Kind kind, String key) {
        Lease lease = leases.get(new Id(kind, key));
        return lease == null ? Optional.empty() : Optional.of(lease.owner());
    }

    public Optional<Lease> leaseOf(Kind kind, String key) {
        return Optional.ofNullable(leases.get(new Id(kind, key)));
    }

    public List<String> queueOf(String doorKey) {
        ArrayDeque<String> queue = doorQueues.get(new Id(Kind.DOOR, doorKey));
        return queue == null ? List.of() : List.copyOf(queue);
    }

    public List<Lease> snapshot() {
        return List.copyOf(leases.values());
    }

    public int size() {
        return leases.size();
    }
}
