package com.leafuke.minebackup.command;

import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropFiles;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PendingProjectBackupsTest {
    @Test void onlyTheSameConnectionAndSessionCanConsumeAnUnexpiredRequestOnce() {
        var tickets = new PendingProjectBackups();
        var owner = new Object();
        var world = new InteropClient.World(UUID.randomUUID(), Path.of("world"), "integrated");
        var reopened = new InteropClient.World(UUID.randomUUID(), world.path(), world.environment());
        var endpoint = new InteropFiles.Endpoint("folderrewind", UUID.randomUUID(), UUID.randomUUID(), "FolderRewind");
        var choice = new InteropClient.Choice(endpoint, "project/folder", "world", "Daily", Set.of());
        var ticket = tickets.offer(owner, world, "建城前 &*", List.of(choice), 0);
        assertNull(tickets.take(new Object(), ticket.id(), world, 1, 1));
        assertNull(tickets.take(owner, ticket.id(), reopened, 1, 1));
        assertNull(tickets.take(owner, ticket.id(), world, 2, 1));
        assertEquals("建城前 &*", tickets.take(owner, ticket.id(), world, 1, 2).comment());
        assertNull(tickets.take(owner, ticket.id(), world, 1, 2));

        var cancelled = tickets.offer(owner, world, "", List.of(choice), 0);
        assertNotNull(tickets.take(owner, cancelled.id(), world, 0, 1));
        assertNull(tickets.take(owner, cancelled.id(), world, 1, 1));
        var expired = tickets.offer(owner, world, "", List.of(choice), 0);
        assertNull(tickets.take(owner, expired.id(), world, 1, Duration.ofMinutes(2).toNanos()));
        tickets.prune(world, player -> true, 1);
        assertNull(tickets.take(owner, expired.id(), world, 1, 2));
    }
}
