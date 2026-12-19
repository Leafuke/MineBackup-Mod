package com.leafuke.minebackup.interop;

import static com.leafuke.minebackup.interop.InteropWire.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

class InteropClientTest {
    @Test
    void folderCopyReceiptHasNoVersionOrProtection() throws Exception {
        var snapshot = object("operationId", UUID.randomUUID(), "kind", "backup", "targetRef", "config/source",
                "rev", 2, "state", "finished");
        var result = object("outcome", "succeeded", "effect", "copied");
        snapshot.add("result", result);
        assertEquals("copied", InteropSnapshot.parse(snapshot).result().get("effect").getAsString());
        result.addProperty("backupRef", "wrong-version");
        assertThrows(java.io.IOException.class, () -> InteropSnapshot.parse(snapshot));
        result.remove("backupRef");
        result.addProperty("effect", "created");
        assertThrows(java.io.IOException.class, () -> InteropSnapshot.parse(snapshot));
        result.addProperty("outcome", "failed");
        result.addProperty("code", "copy_incomplete");
        assertEquals("failed", InteropSnapshot.parse(snapshot).result().get("outcome").getAsString());
    }

    @TempDir Path temp;
    final UUID domain = UUID.randomUUID(),
            instance = UUID.randomUUID(),
            binding = UUID.randomUUID();
    final AtomicInteger writes = new AtomicInteger(), reads = new AtomicInteger();
    final BlockingQueue<InteropSnapshot> observed = new LinkedBlockingQueue<>();
    volatile JsonObject checkpoint;
    volatile Consumer<String> signal;
    volatile UUID session;

    private java.util.function.Function<InteropSnapshot,InteropSnapshot.Ack> effect=s->{
        throw new AssertionError("No steps expected");
    };
    private InteropClient client(InteropClient.Transport transport) throws Exception {
        return client("minebackup", transport);
    }

    private InteropClient client(String product, InteropClient.Transport transport) throws Exception {
        return client(product, transport, null);
    }

    private InteropClient client(String product, InteropClient.Transport transport, Path preferred) throws Exception {
        Path endpoints = temp.resolve("endpoints");
        writeEndpoint(endpoints, product, instance, domain);
        return new InteropClient(
                preferred == null ? endpoints : preferred,
                preferred == null ? null : endpoints,
                temp.resolve("state"),
                transport,
                (e, w, s, disconnect) -> {
                    signal = s;
                    session = w.session();
                    return new InteropClient.Subscription() {
                        public boolean connected() {
                            return true;
                        }

                        public void close() {}
                    };
                },
                new InteropClient.Listener() {
                    public void snapshot(InteropSnapshot s, InteropClient.Binding origin) {
                        observed.add(s);
                    }

                    public void unconfirmed(UUID op, boolean restore) {}

                    public CompletionStage<InteropSnapshot.Ack> perform(
                            InteropClient.Binding b,
                            InteropSnapshot s,
                            long expiry,
                            BooleanSupplier live) {
                        return CompletableFuture.completedFuture(effect.apply(s));
                    }
                });
    }

    private void writeEndpoint(Path directory, String product, UUID route, UUID owner) throws Exception {
        InteropFiles.writeObject(directory.resolve(route + ".json"), object(
                "format", 1, "protocolMajor", 3, "product", product,
                "instanceId", route, "domainId", owner, "label", "test"));
    }

    @Test
    void provenOfflineProfileFallsBackAndExistingBindingKeepsItsStorage() throws Exception {
        Path profile = temp.resolve("profile");
        UUID newRoute = UUID.randomUUID(), newDomain = UUID.randomUUID();
        var profileOnline = new AtomicBoolean();
        var profileCalls = new AtomicInteger();
        writeEndpoint(profile, "folderrewind", newRoute, newDomain);
        try (var client = client("minebackup", (route, type, body, timeout) -> {
            if (route.equals(instance)) return business(route, type, body, timeout);
            assertEquals(newRoute, route);
            profileCalls.incrementAndGet();
            assertEquals("hello", type);
            assertFalse(profileOnline.get(), "session refreshed a different storage");
            throw new Rejection("backend_offline");
        }, profile)) {
            client.enter(temp, false);
            assertEquals("connected", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertEquals(InteropFiles.Location.LEGACY, client.binding().endpoint().location());
            assertTrue(profileCalls.get() > 0);
            profileOnline.set(true);
            assertEquals("connected", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertEquals(instance, client.binding().endpoint().instance());
        }
    }

    @Test
    void uncertainProfileDoesNotTryLegacy() throws Exception {
        Path profile = temp.resolve("profile");
        UUID newRoute = UUID.randomUUID();
        writeEndpoint(profile, "folderrewind", newRoute, UUID.randomUUID());
        try (var client = client("minebackup", (route, type, body, timeout) -> {
            assertEquals(newRoute, route);
            assertEquals("hello", type);
            throw new TimeoutException();
        }, profile)) {
            client.enter(temp, false);
            assertEquals("response_timeout", client.refresh().get(4, TimeUnit.SECONDS).code());
            assertNull(client.binding());
        }
    }

    @Test
    void oldReceiptUsesLegacyEvenWhenProfileHasTheSameDomain() throws Exception {
        Path profile = temp.resolve("profile");
        UUID newRoute = UUID.randomUUID(), operation = UUID.randomUUID();
        writeEndpoint(profile, "folderrewind", newRoute, domain);
        InteropFiles.writeObject(temp.resolve("state/pending").resolve(operation + ".json"),
                object("operationId", operation, "domainId", domain, "product", "minebackup"));
        try (var client = client("minebackup", (route, type, body, timeout) -> {
            assertEquals(instance, route);
            if (!type.equals("get")) return business(route, type, body, timeout);
            return object("operationId", operation, "kind", "backup", "targetRef", "target",
                    "rev", 1, "state", "running", "phase", "saving");
        }, profile)) {
            assertEquals(operation, client.observe(domain, operation).get(4, TimeUnit.SECONDS).operation());
        }
    }

    private JsonObject business(UUID inst, String type, JsonObject body, int timeout)
            throws Exception {
        assertEquals(instance, inst);
        switch (type) {
            case "hello":
                {
                    var caps = new JsonArray();
                    caps.add("backup");
                    caps.add("catalog");
                    return object(
                            "product",
                            "minebackup",
                            "domainId",
                            domain,
                            "protocolMajor",
                            3,
                            "minecraftInterop",
                            "ready",
                            "pluginState",
                            "notApplicable",
                            "admissionRef",
                            "window",
                            "admissionTtlMs",
                            120000,
                            "capabilities",
                            caps);
                }
            case "match":
                {
                    var targets = new JsonArray();
                    targets.add(object("targetRef", "target", "scope", "world", "label", "test"));
                    return object("targets", targets);
                }
            case "bind":
                return object("bindingId", binding, "targetRef", "target");
            case "sync":
                return object("operations", new JsonArray());
            case "leave":
                return object();
            case "submit":
                {
                    writes.incrementAndGet();
                    checkpoint =
                            object(
                                    "operationId",
                                    uuid(body, "operationId"),
                                    "kind",
                                    "backup",
                                    "targetRef",
                                    "target",
                                    "rev",
                                    1,
                                    "state",
                                    "queued");
                    throw new TimeoutException("lost ACK");
                }
            case "get":
                {
                    reads.incrementAndGet();
                    return checkpoint.deepCopy();
                }
            default:
                throw new AssertionError(type);
        }
    }

    @Test
    void duplicateProjectsRequireSessionChoiceAndNeverSubmitDuringSelection() throws Exception {
        var names = new AtomicReference<>(java.util.List.of("A"));
        var events = new CopyOnWriteArrayList<String>();
        var failLeave = new AtomicBoolean();
        var busy = new AtomicBoolean();
        try (var link = client((inst, type, body, timeout) -> {
            if (type.equals("match")) {
                var matches = new JsonArray();
                for (String name : names.get()) matches.add(object("targetRef", name, "scope", "world", "label", name));
                var reply = object();
                reply.add("targets", matches);
                return reply;
            }
            if (type.equals("bind")) {
                events.add("bind:" + string(body, "targetRef"));
                return object("bindingId", binding, "targetRef", string(body, "targetRef"));
            }
            if (type.equals("leave")) {
                events.add("leave");
                if (failLeave.get()) throw new TimeoutException();
            }
            return business(inst, type, body, timeout);
        })) {
            link.checkOperationBusy(busy::get);
            var path = Files.createDirectory(temp.resolve("world"));
            link.enter(path, false);
            assertEquals("connected", link.refresh().get().code());
            String a = link.binding().choice().key();
            assertFalse(link.preference().fixed());
            names.set(java.util.List.of("A", "B"));
            assertEquals("target_selection_required", link.refresh().get().code());
            assertNull(link.binding());
            assertEquals(com.leafuke.minebackup.api.v2.OperationFailure.Code.TARGET_SELECTION_REQUIRED,
                    new com.leafuke.minebackup.runtime.InteropRequests(link).unavailableBackup().code());
            var b = link.status().choices().get(1);
            assertEquals("permission_denied", link.choose(link.world(), InteropClient.Selection.SESSION, b.key(), () -> false).get().code());
            assertEquals("stale_ref", link.choose(link.world(), InteropClient.Selection.SESSION, b.key(), "container", () -> true).get().code());
            assertEquals("connected", link.select(b.key()).get().code());
            assertEquals(b.key(), link.binding().choice().key());
            busy.set(true);
            assertEquals("busy", link.select(a).get().code());
            busy.set(false);
            failLeave.set(true);
            int binds = java.util.Collections.frequency(events, "bind:A");
            assertEquals("release_unconfirmed", link.select(a).get().code());
            assertNull(link.binding());
            assertEquals(binds, java.util.Collections.frequency(events, "bind:A"));
            failLeave.set(false);
            assertEquals("connected", link.choose(link.world(), InteropClient.Selection.FIX, a).get().code());
            assertEquals(java.util.List.of("leave", "bind:A"), events.subList(events.size()-2, events.size()));
            assertEquals("connected", link.select(b.key()).get().code());
            assertEquals(a, link.preference().pinned());
            assertEquals(b.key(), link.preference().last());
            var previous = link.world();
            var clickedBinding = link.binding();
            link.enter(path, false);
            assertEquals("connected", link.refresh().get().code());
            assertTrue(link.preference().fixed());
            assertEquals(a, link.binding().choice().key());
            for (String kind : java.util.List.of("cloudUpload", "cloudHistoryPull", "restore")) {
                var failure = assertThrows(ExecutionException.class, () ->
                        link.submit(clickedBinding, UUID.randomUUID(), kind, null, object("backupRef", "selected")).get());
                assertInstanceOf(InteropWire.Rejection.class, failure.getCause());
                assertEquals("stale_binding", ((InteropWire.Rejection)failure.getCause()).code());
            }
            assertEquals("stale_binding", link.choose(previous, InteropClient.Selection.SESSION, b.key()).get().code());
            names.set(java.util.List.of("B"));
            assertEquals("preferred_unavailable", link.refresh().get().code());
            assertNull(link.binding());
            names.set(java.util.List.of("A", "B"));
            assertEquals("target_selection_required", link.choose(link.world(), InteropClient.Selection.ASK, "").get().code());
            assertEquals("connected", link.select(b.key()).get().code());
            link.enter(path, false);
            assertEquals("target_selection_required", link.refresh().get().code());
            assertFalse(link.preference().fixed());
            assertEquals(b.key(), link.preference().last());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void restartProofCanOnlyConfirmItsOriginalProjectAndDoesNotSelectItForBackups() throws Exception {
        var world = Files.createDirectory(temp.resolve("world"));
        UUID handoff = UUID.randomUUID();
        Path directory = Files.createDirectories(temp.resolve("restart/v3").resolve(handoff.toString()));
        InteropFiles.writeObject(directory.resolve("launch.json"), object("handoffId", handoff));
        InteropFiles.writeObject(directory.resolve("committed.json"), object("handoffId", handoff));
        InteropFiles.writeObject(directory.resolve("handoff.json"), object("handoffId", handoff, "domainId", domain,
                "world", world.toString(), "targetRef", "other"));
        var confirmed = new AtomicBoolean();
        var seen = new AtomicInteger();
        try (var link = client((inst, type, body, timeout) -> {
            if (type.equals("match")) {
                var reply = business(inst, type, body, timeout);
                reply.getAsJsonArray("targets").add(object("targetRef", "other", "label", "Other", "scope", "world"));
                return reply;
            }
            if (type.equals("bind")) {
                assertEquals("other", string(body, "targetRef"));
                assertEquals(handoff, uuid(body, "handoffId"));
                seen.incrementAndGet();
                return object("bindingId", binding, "targetRef", "other", "handoffId", confirmed.get() ? handoff : UUID.randomUUID());
            }
            return business(inst, type, body, timeout);
        })) {
            link.enter(world, true);
            assertEquals("recovery_required", link.refresh().get().code());
            assertNull(link.binding());
            assertFalse(Files.exists(directory.resolve("bound.json")));
            confirmed.set(true);
            link.refresh().get();
            assertTrue(Files.isRegularFile(directory.resolve("bound.json")));
            assertEquals("target_selection_required", link.refresh().get().code());
            assertNull(link.binding());
            assertTrue(seen.get() >= 2);
            assertEquals(0, writes.get());
        }
    }

    @Test
    void olderFolderRewindLabelsAreResolvedByConfigIdEvenWhenProjectsHaveIdenticalNames() throws Exception {
        var lookups = new CopyOnWriteArrayList<String>();
        try (var link = client("folderrewind", (inst, type, body, timeout) -> {
            if (type.equals("hello")) {
                var hello = business(inst, type, body, timeout);
                hello.addProperty("product", "folderrewind");
                return hello;
            }
            if (type.equals("match")) {
                var targets = new JsonArray();
                targets.add(object("targetRef", "one/world", "scope", "world", "label", "Survival"));
                targets.add(object("targetRef", "two/world", "scope", "world", "label", "Survival"));
                var response = object();
                response.add("targets", targets);
                return response;
            }
            if (type.equals("catalog")) {
                assertEquals("config", string(body, "view"));
                String config = string(body, "configRef");
                lookups.add(config);
                return object("configRef", config, "label", "Daily");
            }
            return business(inst, type, body, timeout);
        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            var status = link.refresh().get();
            assertEquals("target_selection_required", status.code());
            assertTrue(lookups.containsAll(java.util.List.of("one", "two")));
            assertTrue(status.choices().stream().allMatch(c -> c.label().contains("Daily / Survival")));
            assertNotEquals(status.choices().get(0).label(), status.choices().get(1).label());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void offlineDiscoveryRecordsDoNotHideOnlineProjectsOrOverrideAPin() throws Exception {
        UUID other = UUID.randomUUID(), otherDomain = UUID.randomUUID(), stale = UUID.randomUUID();
        var otherState = new AtomicReference<>("backend_offline");
        var originalOnline = new AtomicBoolean(true);
        try (var link = client((inst, type, body, timeout) -> {
            if (inst.equals(stale)) {
                assertEquals("hello", type);
                throw new Rejection("backend_offline");
            }
            if (inst.equals(other) && type.equals("hello")) {
                if (!otherState.get().isEmpty()) throw new Rejection(otherState.get());
                var hello = business(instance, type, body, timeout);
                hello.addProperty("domainId", otherDomain.toString());
                return hello;
            }
            if (inst.equals(instance) && type.equals("hello") && !originalOnline.get())
                throw new Rejection("backend_offline");
            return business(instance, type, body, timeout);
        })) {
            InteropFiles.writeObject(temp.resolve("endpoints").resolve(other + ".json"),
                    object("format", 1, "protocolMajor", 3, "product", "minebackup", "instanceId", other,
                            "domainId", otherDomain, "label", "other"));
            InteropFiles.writeObject(temp.resolve("endpoints").resolve(stale + ".json"),
                    object("format", 1, "protocolMajor", 3, "product", "minebackup", "instanceId", stale,
                            "domainId", UUID.randomUUID(), "label", "offline"));
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            assertEquals("connected", link.refresh().get().code());
            String first = link.binding().choice().key();
            otherState.set("response_timeout");
            assertEquals("response_timeout", link.refresh().get().code());
            assertNull(link.binding());
            otherState.set("");
            assertEquals("target_selection_required", link.refresh().get().code());
            assertEquals(2, link.status().choices().size());
            assertEquals("connected", link.choose(link.world(), InteropClient.Selection.FIX, first).get().code());
            originalOnline.set(false);
            assertEquals("preferred_unavailable", link.refresh().get().code());
            assertEquals(first, link.preference().pinned());
            assertNull(link.binding());
            otherState.set("backend_offline");
            assertEquals("preferred_unavailable", link.refresh().get().code());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void preservesConnectionDiagnosticsWhenTheCurrentBackendStops() throws Exception {
        var problem = new AtomicReference<>("");
        try (var link = client((inst, type, body, timeout) -> {
            if (!problem.get().isEmpty()) {
                if (problem.get().equals("relay_unreachable")) throw new java.net.ConnectException();
                throw new Rejection(problem.get());
            }
            return business(inst, type, body, timeout);
        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            assertEquals("connected", link.refresh().get(5, TimeUnit.SECONDS).code());
            var requests = new com.leafuke.minebackup.runtime.InteropRequests(link);
            problem.set("backend_offline");
            assertEquals("backend_offline", link.refresh().get(5, TimeUnit.SECONDS).code());
            assertNull(link.binding());
            assertEquals(com.leafuke.minebackup.api.v2.OperationFailure.Code.BACKEND_OFFLINE,
                    requests.unavailableBackup().code());
            var latest = assertThrows(ExecutionException.class, () -> requests.latest(null).get(5, TimeUnit.SECONDS));
            assertEquals("backend_offline", ((Rejection) latest.getCause()).code());

            problem.set("");
            assertEquals("connected", link.refresh().get(5, TimeUnit.SECONDS).code());
            String selected = link.binding().choice().key();
            assertEquals("connected", link.choose(link.world(), InteropClient.Selection.FIX, selected)
                    .get(5, TimeUnit.SECONDS).code());
            problem.set("relay_unreachable");
            assertEquals("relay_unreachable", link.refresh().get(5, TimeUnit.SECONDS).code());
            assertNull(link.binding());
            assertEquals(selected, link.preference().pinned());
            assertEquals(com.leafuke.minebackup.api.v2.OperationFailure.Code.KNOTLINK_UNREACHABLE,
                    requests.unavailableBackup().code());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void keepsNamesFromAReadCatalogBeyondTheRestoreFallbackWindow() throws Exception {
        var pages = new AtomicInteger();
        try (var link = client((inst, type, body, timeout) -> {
            if (!type.equals("catalog")) return business(inst, type, body, timeout);
            pages.incrementAndGet();
            int offset = body.has("cursor") ? Integer.parseInt(string(body, "cursor")) : 0;
            var items = new JsonArray();
            for (int i = offset; i < offset + 100; i++) {
                items.add(object("backupRef", "ref-" + i, "label", "archive-" + i + ".7z"));
            }
            var result = object("items", items);
            if (offset < 1300) result.addProperty("nextCursor", Integer.toString(offset + 100));
            return result;
        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            assertEquals("connected", link.refresh().get(5, TimeUnit.SECONDS).code());
            var active = link.binding();
            assertEquals(1400, link.catalog(active, "backups", object("targetRef", "target"))
                    .get(5, TimeUnit.SECONDS).size());
            assertEquals("archive-850.7z", link.backupName(active, "target", "ref-850")
                    .get(5, TimeUnit.SECONDS));
            assertEquals(14, pages.get(), "The displayed archive name should require no second catalog read");
        }
    }

    @Test
    void rejectsAHeavyCatalogAcrossIndividuallySmallPages() throws Exception {
        var pages = new AtomicInteger();
        String longComment = "x".repeat(128 * 1024);
        try (var link = client((inst, type, body, timeout) -> {
            if (!type.equals("catalog")) return business(inst, type, body, timeout);
            int page = pages.incrementAndGet();
            var items = new JsonArray();
            items.add(object("backupRef", "ref-" + page, "label", "archive.7z", "comment", longComment));
            var result = object("items", items);
            if (page < 64) result.addProperty("nextCursor", Integer.toString(page));
            return result;
        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            assertEquals("connected", link.refresh().get(5, TimeUnit.SECONDS).code());
            var read = link.catalog("backups", object("targetRef", "target"));
            var failure = assertThrows(ExecutionException.class, () -> read.get(5, TimeUnit.SECONDS));
            assertEquals("oversized_catalog", failure.getCause().getMessage());
            assertTrue(pages.get() < 64, "Stop reading as soon as the accumulated catalog exceeds its budget");
        }
    }

    @Test
    void legacyChoiceIsHistoryOnlyAndAnUnverifiedScanCannotSelect() throws Exception {
        var complete = new AtomicBoolean(true);
        try (var link = client((inst, type, body, timeout) -> {
            if (!type.equals("match")) return business(inst, type, body, timeout);
            if (!complete.get()) throw new InteropWire.Rejection("target_unverified");
            var reply = business(inst, type, body, timeout);
            reply.getAsJsonArray("targets").add(object("targetRef", "other", "scope", "world", "label", "Other"));
            return reply;
        })) {
            var path = Files.createDirectory(temp.resolve("world"));
            String old = "minebackup/" + domain + "/target";
            var file = temp.resolve("state/bindings").resolve(UUID.nameUUIDFromBytes(
                    path.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".json");
            InteropFiles.writeObject(file, object("choice", old));
            link.enter(path, false);
            assertEquals("target_selection_required", link.refresh().get().code());
            assertEquals(old, link.preference().last());
            assertNull(link.binding());
            complete.set(false);
            assertEquals("target_unverified", link.select(old).get().code());
            assertNull(link.binding());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void backupNameMatchesExactRefAcrossPagesAndCachesOnlyThatTarget() throws Exception {
        var requests = new AtomicInteger();
        try (var link = client((inst, type, body, timeout) -> {
            if (!type.equals("catalog")) return business(inst, type, body, timeout);
            assertEquals("backups", string(body, "view"));
            requests.incrementAndGet();
            var page = new JsonArray();
            if (!string(body, "targetRef").equals("target")) return object("items", page);
            if (!body.has("cursor")) {
                page.add(object("backupRef", "newer", "label", "Different backup"));
                return object("items", page, "nextCursor", "page-two");
            }
            page.add(object("backupRef", "owned", "label", "Original backup"));
            return object("items", page);
        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            for (int i = 0; i < 100 && link.binding() == null; i++) Thread.sleep(20);
            var origin = link.binding();
            assertNotNull(origin);
            assertEquals("Original backup", link.backupName(origin, "target", "owned").get(2, TimeUnit.SECONDS));
            assertEquals("Different backup", link.backupName(origin, "target", "newer").join());
            assertEquals(2, requests.get());
            assertEquals("", link.backupName(origin, "other", "owned").join());
            assertEquals(0, writes.get());
        }
    }

    @Test
    void lostAckUsesExistingReceiptAndDropsForeignAndOlderHints() throws Exception {
        UUID id = UUID.randomUUID();
        try (var link = client(this::business)) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            for (int i = 0; i < 100 && link.binding() == null; i++) Thread.sleep(20);
            assertNotNull(link.binding());
            var result = link.submit(id, "backup", null, object()).get(5, TimeUnit.SECONDS);
            assertEquals("queued", string(result, "state"));
            assertEquals(1, writes.get());
            assertTrue(reads.get() >= 1);
            assertEquals("queued", observed.poll(3, TimeUnit.SECONDS).state());
            assertTrue(Files.exists(temp.resolve("state/pending/" + id + ".json")));

            var completed = checkpoint.deepCopy();
            completed.addProperty("state", "finished");
            completed.addProperty("rev", 3);
            completed.add(
                    "result",
                    object("outcome", "succeeded", "effect", "created", "backupRef", "exact"));
            checkpoint = completed;
            signal.accept(
                    encode(
                            object(
                                    "v",
                                    3,
                                    "type",
                                    "changed",
                                    "instanceId",
                                    UUID.randomUUID(),
                                    "sessionId",
                                    session,
                                    "operationId",
                                    id,
                                    "rev",
                                    3)));
            assertNull(observed.poll(100, TimeUnit.MILLISECONDS));
            signal.accept(
                    encode(
                            object(
                                    "v",
                                    3,
                                    "type",
                                    "changed",
                                    "instanceId",
                                    instance,
                                    "sessionId",
                                    session,
                                    "operationId",
                                    id,
                                    "rev",
                                    3)));
            assertEquals("finished", observed.poll(5, TimeUnit.SECONDS).state());
            assertEquals(1, writes.get());
        }
    }

    @Test
    void originalReceiptMissingOnRestoreDoesNotSubmitAgain() throws Exception {
        UUID id = UUID.randomUUID();
        try (var link =
                client(
                        (inst, type, budget, timeout) -> {
                            if (type.equals("submit")) {
                                writes.incrementAndGet();
                                throw new TimeoutException();
                            }
                            if (type.equals("get"))
                                throw new InteropWire.Rejection("result_unknown");
                            return business(inst, type, budget, timeout);
                        })) {
            link.enter(Files.createDirectory(temp.resolve("world")), false);
            for (int i = 0; i < 100 && link.binding() == null; i++) Thread.sleep(20);
            assertNotNull(link.binding());
            assertEquals(
                    "unconfirmed",
                    string(
                            link.submit(id, "restore", null, object("backupRef", "exact"))
                                    .get(3, TimeUnit.SECONDS),
                            "observation"));
            assertEquals(1, writes.get());
            assertTrue(Files.exists(temp.resolve("state/pending/" + id + ".json")));
        }
    }
    @Test void lostStepAckAndRepeatedHintsDoNotRefreeze() throws Exception {
        UUID op=UUID.randomUUID(),step=UUID.randomUUID();
        AtomicInteger effects=new AtomicInteger(),claims=new AtomicInteger(),acks=new AtomicInteger();
        CountDownLatch released=new CountDownLatch(1);
        effect=s->{effects.incrementAndGet();return InteropSnapshot.Ack.of("frozen");};
        try(var link=client((inst,type,request,timeout)->{
            if(type.equals("step")){
                assertEquals(op,uuid(request,"operationId"));assertEquals(step,uuid(request,"stepId"));
                if(string(request,"verb").equals("claim")){
                    claims.incrementAndGet();
                    return object("stepId",step,"kind","saveAndFreeze","remainingMs",4000);
                }
                assertEquals("frozen",string(request,"outcome"));
                if(acks.incrementAndGet()==1)throw new TimeoutException("lost reply");
                var advanced=checkpoint.deepCopy();advanced.remove("step");advanced.addProperty("rev",3);checkpoint=advanced;
                released.countDown();
                return advanced;
            }
            return business(inst,type,request,timeout);
        })){
            link.enter(Files.createDirectory(temp.resolve("world")),false);
            for(int i=0;i<100&&link.binding()==null;i++)Thread.sleep(20);
            assertNotNull(link.binding());
            checkpoint=object("kind","backup","operationId",op,"targetRef","target","rev",2,"state","running",
                    "step",object("stepId",step,"kind","saveAndFreeze","sessionId",session,"targetRef","target","status","pending","remainingMs",5000));
            String hint=encode(object("v",3,"type","changed","instanceId",instance,"sessionId",session,"operationId",op,"rev",2));
            for(int i=0;i<50 && released.getCount()!=0;i++){signal.accept(hint);Thread.sleep(50);}
            assertTrue(released.await(2,TimeUnit.SECONDS));
            assertEquals(1,claims.get());assertEquals(1,effects.get());
        }
    }
}
