package com.leafuke.minebackup.interop;

import static com.leafuke.minebackup.interop.InteropWire.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InteropStorageReliabilityTest {
    @TempDir Path temp;
    private final UUID domain = UUID.randomUUID(), instance = UUID.randomUUID(), binding = UUID.randomUUID();

    private void endpoint(Path directory, String product, UUID route, UUID owner) throws Exception {
        InteropFiles.writeObject(directory.resolve(route + ".json"), object(
                "format", 1, "protocolMajor", 3, "product", product,
                "instanceId", route, "domainId", owner, "label", "test"));
    }

    private InteropClient client(Path profile, InteropClient.Transport transport) throws Exception {
        Path legacy = temp.resolve("legacy");
        endpoint(legacy, "minebackup", instance, domain);
        return new InteropClient(profile, legacy, temp.resolve("state"), transport,
                (e, w, messages, disconnected) -> new InteropClient.Subscription() {
                    public boolean connected() { return true; }
                    public void close() {}
                }, new InteropClient.Listener() {
                    public void snapshot(InteropSnapshot value, InteropClient.Binding origin) {}
                    public void unconfirmed(UUID id, boolean restore) {}
                    public java.util.concurrent.CompletionStage<InteropSnapshot.Ack> perform(
                            InteropClient.Binding b, InteropSnapshot s, long expiry,
                            java.util.function.BooleanSupplier live) {
                        return CompletableFuture.failedFuture(new AssertionError("No steps expected"));
                    }
                });
    }

    private JsonObject legacyResponse(UUID route, String type, JsonObject body, int timeout) {
        assertEquals(instance, route);
        switch (type) {
            case "hello":
                var caps = new JsonArray();
                caps.add("backup");
                caps.add("catalog");
                return object("product", "minebackup", "domainId", domain, "protocolMajor", 3,
                        "minecraftInterop", "ready", "pluginState", "notApplicable",
                        "admissionRef", "window", "admissionTtlMs", 120000, "capabilities", caps);
            case "match":
                var targets = new JsonArray();
                targets.add(object("targetRef", "target", "scope", "world", "label", "test"));
                return object("targets", targets);
            case "bind": return object("bindingId", binding, "targetRef", "target");
            case "sync": return object("operations", new JsonArray());
            case "leave": return object();
            default: throw new AssertionError(type);
        }
    }

    @Test void confirmedOfflineFallsBackButKeepsTheOriginalBinding() throws Exception {
        Path profile = temp.resolve("profile");
        UUID profileRoute = UUID.randomUUID();
        endpoint(profile, "folderrewind", profileRoute, UUID.randomUUID());
        var profileOnline = new AtomicBoolean();
        var attempts = new AtomicInteger();
        try (var client = client(profile, (route, type, body, timeout) -> {
            if (route.equals(instance)) return legacyResponse(route, type, body, timeout);
            assertEquals(profileRoute, route);
            assertEquals("hello", type);
            assertFalse(profileOnline.get(), "An existing binding must not switch storage");
            attempts.incrementAndGet();
            throw new Rejection("backend_offline");
        })) {
            client.enter(temp, false);
            assertEquals("connected", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertEquals(InteropFiles.Location.LEGACY, client.binding().endpoint().location());
            assertTrue(attempts.get() > 0);
            profileOnline.set(true);
            assertEquals("connected", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertEquals(instance, client.binding().endpoint().instance());
        }
    }

    @Test void timeoutDoesNotFallBackToAnUnverifiedSource() throws Exception {
        Path profile = temp.resolve("profile");
        UUID profileRoute = UUID.randomUUID();
        endpoint(profile, "folderrewind", profileRoute, UUID.randomUUID());
        try (var client = client(profile, (route, type, body, timeout) -> {
            assertEquals(profileRoute, route);
            assertEquals("hello", type);
            throw new TimeoutException();
        })) {
            client.enter(temp, false);
            assertEquals("response_timeout", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertNull(client.binding());
        }
    }

    @Test void oldReceiptUsesLegacyEvenWhenProfileHasTheSameDomain() throws Exception {
        Path profile = temp.resolve("profile");
        UUID operation = UUID.randomUUID();
        endpoint(profile, "folderrewind", UUID.randomUUID(), domain);
        InteropFiles.writeObject(temp.resolve("state/pending").resolve(operation + ".json"),
                object("operationId", operation, "domainId", domain, "product", "minebackup"));
        try (var client = client(profile, (route, type, body, timeout) -> {
            assertEquals(instance, route);
            if (!type.equals("get")) return legacyResponse(route, type, body, timeout);
            return object("operationId", operation, "kind", "backup", "targetRef", "target",
                    "rev", 1, "state", "running", "phase", "saving");
        })) {
            assertEquals(operation, client.observe(domain, operation).get(4, TimeUnit.SECONDS).operation());
        }
    }
}
