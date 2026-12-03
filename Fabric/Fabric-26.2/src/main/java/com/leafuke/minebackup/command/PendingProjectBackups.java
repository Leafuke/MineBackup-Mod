package com.leafuke.minebackup.command;

import com.leafuke.minebackup.interop.InteropClient.Choice;
import com.leafuke.minebackup.interop.InteropClient.World;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Server-thread only. One pending manual request per connected command source. */
final class PendingProjectBackups {
    record Ticket(String id, World world, String comment, List<Choice> choices, long deadline) {
        boolean expired(long now) { return now - deadline >= 0; }
    }

    private final HashMap<Object, Ticket> pending = new HashMap<>();

    Ticket offer(Object owner, World world, String comment, List<Choice> choices, long now) {
        var ticket = new Ticket(UUID.randomUUID().toString(), world, comment, List.copyOf(choices),
                now + Duration.ofMinutes(2).toNanos());
        pending.put(owner, ticket);
        return ticket;
    }

    Ticket take(Object owner, String id, World world, int option, long now) {
        var ticket = pending.get(owner);
        if (ticket == null || !ticket.id.equals(id) || ticket.world != world || ticket.expired(now)
                || option < 0 || option > ticket.choices.size()) return null;
        pending.remove(owner);
        return ticket;
    }

    void discard(Object owner) { pending.remove(owner); }

    void prune(World world, Predicate<Object> disconnected, long now) {
        pending.entrySet().removeIf(e -> e.getValue().expired(now) || e.getValue().world != world
                || disconnected.test(e.getKey()));
    }

    void clear() { pending.clear(); }
}
