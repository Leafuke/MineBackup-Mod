package com.leafuke.minebackup.interop;

import static com.leafuke.minebackup.interop.InteropWire.object;

import com.google.gson.JsonArray;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** An in-process backend used to change a real binding without writing a world. */
public final class InteropBindingFixture implements AutoCloseable {
    private final InteropClient client;
    private final AtomicInteger submissions = new AtomicInteger();

    public InteropBindingFixture(Path world) throws Exception {
        UUID domain = UUID.randomUUID(), instance = UUID.randomUUID(), binding = UUID.randomUUID();
        Path endpoints = world.resolve("endpoints");
        InteropFiles.writeObject(endpoints.resolve(instance + ".json"), object(
                "format", 1, "protocolMajor", 3, "product", "minebackup",
                "instanceId", instance, "domainId", domain, "label", "test"));
        client = new InteropClient(endpoints, world.resolve("state"), (route, type, body, timeout) -> {
            switch (type) {
                case "hello":
                    var caps = new JsonArray();
                    caps.add("restoreIntegrated");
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
                case "submit":
                    submissions.incrementAndGet();
                    throw new AssertionError("A stale binding must never submit a restore");
                default: throw new AssertionError(type);
            }
        }, (endpoint, origin, messages, disconnected) -> new InteropClient.Subscription() {
            public boolean connected() { return true; }
            public void close() {}
        }, new InteropClient.Listener() {
            public void snapshot(InteropSnapshot value, InteropClient.Binding origin) {}
            public void unconfirmed(UUID id, boolean restore) {}
            public java.util.concurrent.CompletionStage<InteropSnapshot.Ack> perform(
                    InteropClient.Binding b, InteropSnapshot s, long deadline,
                    java.util.function.BooleanSupplier live) {
                return CompletableFuture.failedFuture(new AssertionError("No steps expected"));
            }
        });
        client.enter(world, false);
        if (!"connected".equals(client.refresh().get(4, TimeUnit.SECONDS).code()) || client.binding() == null)
            throw new IllegalStateException("Fixture did not bind");
    }

    public InteropClient client() { return client; }
    public int submissions() { return submissions.get(); }
    public void close() { client.close(); }
}
