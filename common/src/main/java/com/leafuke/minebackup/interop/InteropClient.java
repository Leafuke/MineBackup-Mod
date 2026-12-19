package com.leafuke.minebackup.interop;

import static com.leafuke.minebackup.interop.InteropWire.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.leafuke.minebackup.interop.InteropFiles.Endpoint;
import com.leafuke.minebackup.interop.InteropFiles.Location;
import com.leafuke.minebackup.knotlink.sdk.SignalSubscriber;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Owns route binding and read-only observation. Only submit() may create a backend operation. */
public final class InteropClient implements AutoCloseable {
    private static final int MAX_CATALOG_ENTRIES = 16_384;
    private static final long BACKUP_CATALOG_BYTE_BUDGET = 16 * 1024 * 1024;

    public record World(UUID session, Path path, String environment) {}

    public record Choice(
            Endpoint endpoint,
            String target,
            String scope,
            String label,
            Set<String> capabilities, String appVersion) {
        public Choice {
            capabilities = Set.copyOf(capabilities);
        }

        public Choice(Endpoint endpoint, String target, String scope, String label, Set<String> capabilities) {
            this(endpoint, target, scope, label, capabilities, "");
        }
        public String display() {
            return endpoint.display() + " · " + label;
        }

        public String key() {
            return endpoint.choice() + "/" + target;
        }
    }

    /** A backend-issued binding is also the identity held by admitted world operations. */
    public static final class Binding {
        private final World world;
        private final UUID id;
        private volatile Choice choice;

        public Binding(World world, Choice choice, UUID id) {
            this.world = world;
            this.choice = choice;
            this.id = id;
        }

        public boolean canDownloadRestore() {
            var features = choice.capabilities();
            return id != null && world != null && features.contains("restoreCloud")
                    && features.contains("dedicated".equals(world.environment()) ? "restoreSidecar" : "restoreIntegrated");
        }

        public World world() { return world; }
        public UUID id() { return id; }
        public Choice choice() { return choice; }
        public Endpoint endpoint() { return choice.endpoint(); }
    }

    public record Observation(String backend, InteropSnapshot snapshot) {}

    private volatile Observation latest;

    public Observation latest() {
        return latest;
    }

    public record Status(String code, String detail, List<Choice> choices) {}

    public interface Listener {
        void snapshot(InteropSnapshot value, Binding visibleBinding);

        void unconfirmed(UUID id, boolean restore);

        default void receiptMissing(UUID id, Binding origin, String kind, String target) {}

        default void actionAcknowledged(UUID operation, String kind) {}

        CompletionStage<InteropSnapshot.Ack> perform(
                Binding binding,
                InteropSnapshot value,
                long startBefore,
                BooleanSupplier stillCurrent);
    }

    interface Subscription extends AutoCloseable {
        boolean connected();

        void close();
    }

    @FunctionalInterface
    interface Subscribe {
        Subscription connect(
                Endpoint endpoint,
                World world,
                java.util.function.Consumer<String> messages,
                Runnable disconnected)
                throws Exception;
    }

    @FunctionalInterface
    public interface Transport {
        JsonObject call(UUID instance, String type, JsonObject body, int timeout) throws Exception;
    }

    private final Path endpoints, legacyEndpoints, state;
    private final Location preferredLocation;
    private final Transport transport;
    private final Subscribe subscribe;
    private boolean legacyDiagnostics;
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private final Listener listener;
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(
                    r -> daemonThread(r, "minebackup-v3-clock"));
    private final ThreadPoolExecutor queries = workers(4, "query");
    private final ThreadPoolExecutor control = workers(2, "control");
    private final Map<UUID, Watch> watches = new ConcurrentHashMap<>();
    private CompletableFuture<Status> discovery;
    private World discoveryWorld;
    private Selection discoveryAction;
    private volatile boolean routeVerified;
    private volatile Choice sessionChoice;
    private volatile Preference preference = Preference.empty();
    private volatile Binding releasing;
    private volatile boolean handoffPending;
    private BooleanSupplier operationBusy = () -> false;

    public record Preference(String last, String label, String pinned, String pinnedLabel, String pinnedScope) {
        static Preference empty() { return new Preference("", "", "", "", ""); }
        public boolean fixed() { return !pinned.isEmpty(); }

        Preference remember(Choice choice, boolean pin) {
            String display = choice.display();
            return new Preference(choice.key(), display, pin ? choice.key() : pinned,
                    pin || choice.key().equals(pinned) ? display : pinnedLabel, pin ? choice.scope() : pinnedScope);
        }
    }
    public Preference preference() { return preference; }
    public World world() { return world; }
    public void checkOperationBusy(BooleanSupplier check) { operationBusy = check; }
    public enum Selection { REFRESH, SESSION, FIX, ASK }

    private volatile World world;
    private volatile Binding binding;
    // Protected by this client's monitor. Refreshing declarations keeps active operation bindings intact.
    private CompletableFuture<Status> explicitCapabilityDiscovery;
    private long capabilityGeneration;
    private boolean capabilitySignalConnected;
    private volatile Status status = new Status("offline", "", List.of());
    private volatile Subscription subscriber;
    private volatile boolean closed, handoff;
    private volatile long retryAt;
    private volatile long lastDirectoryStamp = Long.MIN_VALUE;
    private int retrySeconds = 1;

    public InteropClient(Path state, Listener listener) {
        this(
                null, null,
                state,
                InteropWire::call,
                InteropClient::subscribe,
                listener);
        legacyDiagnostics = true;
    }

    InteropClient(
            Path endpoints,
            Path state,
            Transport transport,
            Subscribe subscribe,
            Listener listener) {
        this(endpoints, null, state, transport, subscribe, listener);
    }

    InteropClient(Path endpoints, Path legacyEndpoints, Path state, Transport transport,
                  Subscribe subscribe, Listener listener) {
        this.endpoints = endpoints;
        this.legacyEndpoints = legacyEndpoints;
        preferredLocation = legacyEndpoints != null || endpoints == null && InteropFiles.windows()
                ? Location.PROFILE : Location.LEGACY;
        this.state = state;
        this.transport = transport;
        this.subscribe = subscribe;
        this.listener = listener;
        timer.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    private Path endpointDirectory(Location location) throws IOException {
        if (location == Location.PROFILE && preferredLocation != Location.PROFILE)
            throw new IOException("invalid_interop_storage");
        if (endpoints == null) return location.root().resolve("endpoints");
        return location == preferredLocation ? endpoints : legacyEndpoints;
    }

    private List<Location> locations() {
        return preferredLocation == Location.PROFILE
                ? List.of(Location.PROFILE, Location.LEGACY) : List.of(Location.LEGACY);
    }

    private Location boundLocation(World origin) {
        Binding current = binding;
        if (current == null) current = releasing;
        return current != null && current.world() == origin && (current.id() != null || watching(origin))
                ? current.endpoint().location() : null;
    }

    private static Subscription subscribe(
            Endpoint e,
            World w,
            java.util.function.Consumer<String> messages,
            Runnable disconnected)
            throws Exception {
        var subscriber =
                new SignalSubscriber(
                        "frmc3", "s." + e.instance() + "." + w.session(), "127.0.0.1", 6372, 5000);
        subscriber.setSignalListener(messages::accept);
        subscriber.setDisconnectListener(ignored -> disconnected.run());
        try {
            subscriber.start();
        } catch (Exception ex) {
            subscriber.stop();
            throw ex;
        }
        return new Subscription() {
            public boolean connected() {
                return subscriber.isRunning();
            }

            public void close() {
                subscriber.stop();
            }
        };
    }

    private static Thread daemonThread(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    private static ThreadPoolExecutor workers(int size, String name) {
        return new ThreadPoolExecutor(
                size,
                size,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64),
                r -> daemonThread(r, "minebackup-v3-" + name),
                new ThreadPoolExecutor.AbortPolicy());
    }

    private <T> CompletableFuture<T> async(Executor executor, Callable<T> work) {
        try {
            CompletableFuture<T> result =
                    CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return work.call();
                                } catch (Exception error) {
                                    throw new CompletionException(error);
                                }
                            },
                            executor);
            pending.add(result);
            result.whenComplete((v, e) -> pending.remove(result));
            if (closed) result.completeExceptionally(new CancellationException("client_closed"));
            return result;
        } catch (RejectedExecutionException full) {
            return CompletableFuture.failedFuture(full);
        }
    }

    public Status status() {
        return status;
    }

    public boolean isCurrentWorld(World origin) { return origin == world; }

    public Binding binding() {
        return handoffPending || !routeVerified ? null : binding;
    }

    public record CapabilitySnapshot(Choice choice, boolean bound, long generation, String detail, boolean canDownloadRestore) {}

    public synchronized CompletableFuture<CapabilitySnapshot> capabilitySnapshot(boolean refresh) {
        World origin = world;
        CompletableFuture<Status> pendingDiscovery;
        if (refresh) {
            pendingDiscovery = choose(origin, Selection.REFRESH, "");
            if (origin != null && pendingDiscovery == discovery && pendingDiscovery != explicitCapabilityDiscovery) {
                // A forced API discovery invalidates previews even if the declarations are identical.
                explicitCapabilityDiscovery = pendingDiscovery;
                capabilityGeneration++;
            }
        } else if (discoveryWorld == origin && discovery != null && !discovery.isDone()) {
            pendingDiscovery = discovery;
        } else {
            return CompletableFuture.completedFuture(currentCapabilities(origin));
        }
        // Each caller owns its continuation, never the shared discovery future.
        return pendingDiscovery.thenApply(ignored -> currentCapabilities(origin));
    }

    private synchronized CapabilitySnapshot currentCapabilities(World origin) {
        if (closed || handoff || world != origin) return new CapabilitySnapshot(null, false, 0, "stale_binding", false);
        Binding current = binding();
        if (current == null) return new CapabilitySnapshot(null, false, 0, status.code(), false);
        boolean connected = signalConnected();
        if (connected != capabilitySignalConnected) {
            capabilitySignalConnected = connected;
            capabilityGeneration++;
        }
        return new CapabilitySnapshot(current.choice(), current.id() != null, capabilityGeneration, "", current.canDownloadRestore());
    }

    private void advanceCapabilityGeneration() {
        capabilityGeneration++;
        capabilitySignalConnected = signalConnected();
    }

    public boolean signalConnected() {
        var s = subscriber;
        return s != null && s.connected();
    }

    public synchronized void enter(Path path, boolean dedicated) {
        leave(false);
        latest = null;
        world =
                new World(
                        UUID.randomUUID(),
                        path.toAbsolutePath().normalize(),
                        dedicated ? "dedicated" : "integrated");
        retryAt = 0;
        refresh();
    }

    public synchronized void leave(boolean controlled) {
        handoff = controlled;
        if (controlled) return;
        World previous = world;
        sessionChoice = null;
        routeVerified = false;
        preference = Preference.empty();
        handoffPending = false;
        world = null;
        Binding old = binding != null ? binding : releasing;
        releasing = null;
        binding = null;
        detachSignal();
        status = new Status("offline", "", List.of());
        if (old != null && old.id() != null)
            async(
                    queries,
                    () ->
                            transport.call(
                                    old.endpoint().instance(),
                                    "leave",
                                    object("sessionId", previous.session(), "bindingId", old.id()),
                                    2000));
    }

    private synchronized void detachSignal() {
        Subscription old = subscriber;
        subscriber = null;
        if (old != null)
            async(
                    queries,
                    () -> {
                        old.close();
                        return null;
                    });
    }

    public CompletableFuture<Status> refresh() {
        return choose(world, Selection.REFRESH, "");
    }

    public CompletableFuture<Status> select(String key) {
        return choose(world, Selection.SESSION, key);
    }

    public CompletableFuture<Status> choose(World origin, Selection action, String key) {
        return choose(origin, action, key, () -> true);
    }

    public CompletableFuture<Status> choose(World origin, Selection action, String key, Callable<Boolean> authorized) {
        return choose(origin, action, key, "", authorized);
    }

    public synchronized CompletableFuture<Status> choose(World origin, Selection action, String key, String scope,
                                                         Callable<Boolean> authorized) {
        if (world != origin || closed || (origin == null && action != Selection.REFRESH))
            return CompletableFuture.completedFuture(new Status("stale_binding", "", List.of()));
        if (handoff) return CompletableFuture.completedFuture(action == Selection.REFRESH
                ? status : new Status("busy", "", status.choices()));
        if (discovery != null && !discovery.isDone()) {
            if (discoveryWorld != origin)
                return discovery.handle((ignored, error) -> null).thenCompose(ignored -> choose(origin, action, key, scope, authorized));
            if (action == Selection.REFRESH) return discovery;
            if (discoveryAction == Selection.REFRESH)
                return discovery.thenCompose(ignored -> choose(origin, action, key, scope, authorized));
            return CompletableFuture.completedFuture(new Status("busy", "", status.choices()));
        }
        discoveryWorld = origin;
        discoveryAction = action;
        discovery = async(queries, () -> {
            try {
                return discover(origin, action, key, scope, authorized);
            } catch (Exception error) {
                synchronized (this) {
                    if (world == origin) {
                        routeVerified = false;
                        if (releasing != null)
                            return setStatus("release_unconfirmed", releasing.choice().display(), status.choices());
                        return setStatus(code(error), "", List.of());
                    }
                }
                return new Status("stale_binding", "", List.of());
            }
        });
        return discovery;
    }

    private record Inventory(List<Choice> choices, String problem, String detail, boolean incomplete, boolean hasOfflineRecords) {
        boolean absent() {
            return !incomplete && (problem.equals("offline") || problem.equals("backend_offline"));
        }
    }

    private Inventory scan(World origin, Location location) throws Exception {
        var candidates = new ArrayList<Choice>();
        var inventory = InteropFiles.scan(endpointDirectory(location), location);
        var routes = inventory.endpoints();
        String problem = "offline", detail = "";
        boolean unverified = inventory.incomplete();
        boolean hasOfflineRecords = false;
        if (unverified) problem = "unverified";
        var legacyProjects = new HashMap<String, String>();
        var verifiedDomains = new HashSet<UUID>();
        for (Endpoint endpoint : routes) {
            int first = candidates.size();
            boolean answeredHello = false;
            try {
                var hello = hello(endpoint);
                answeredHello = true;
                if (!verifiedDomains.add(endpoint.domain()))
                    throw new Rejection("duplicate_domain");
                String ready = string(hello, "minecraftInterop");
                if (!ready.equals("ready")) {
                    problem =
                            ready.equals("upgradePlugin")
                                    ? "upgrade_plugin"
                                    : "plugin_" + string(hello, "pluginState");
                    detail = endpoint.display();
                    continue;
                }
                if (origin == null) {
                    problem = "online";
                    detail = endpoint.display();
                    continue;
                }
                String version = hello.has("appVersion") && hello.get("appVersion").isJsonPrimitive()
                        ? hello.get("appVersion").getAsString().strip() : "";
                var matches = transport.call(endpoint.instance(), "match", worldBody(origin), 5000);
                var caps = new HashSet<String>();
                for (var c : hello.getAsJsonArray("capabilities")) caps.add(c.getAsString());
                var refs = new HashSet<String>();
                for (var item : matches.getAsJsonArray("targets")) {
                    var t = item.getAsJsonObject();
                    if (!refs.add(string(t, "targetRef"))) throw new Rejection("target_ambiguous");
                    if (!Set.of("world", "container").contains(string(t, "scope"))) throw new Rejection("target_unverified");
                    var targetCapabilities = new HashSet<>(caps);
                    for (String feature : List.of("branchCheckout", "branchBackupCatalog", "cloudUpload", "cloudHistoryPull", "restoreCloud"))
                        if (!t.has(feature) || !bool(t, feature)) targetCapabilities.remove(feature);
                    candidates.add(
                            new Choice(
                                    endpoint,
                                    string(t, "targetRef"),
                                    string(t, "scope"),
                                    targetLabel(endpoint, t, legacyProjects),
                                    Set.copyOf(targetCapabilities), version));
                }
                distinguishLabels(candidates.subList(first, candidates.size()));
                if (matches.getAsJsonArray("targets").isEmpty())
                    candidates.add(
                            new Choice(endpoint, "", "none", endpoint.label(), Set.copyOf(caps), version));
                if (!unverified && (problem.equals("offline") || problem.equals("backend_offline"))) {
                    problem = "target_not_found";
                    detail = endpoint.display();
                }
            } catch (Exception error) {
                candidates.subList(first, candidates.size()).clear();
                String reason = code(error);
                if (!answeredHello && "backend_offline".equals(reason)) {
                    // The relay confirmed that this discovery record has no live responder.
                    hasOfflineRecords = true;
                    if ("offline".equals(problem)) {
                        problem = reason;
                        detail = endpoint.display();
                    }
                    continue;
                }
                unverified = true;
                problem = reason;
                detail = endpoint.display();
                if (Set.of("duplicate_domain", "target_ambiguous", "storage_conflict").contains(problem)) {
                    candidates.clear();
                    break;
                }
            }
        }
        if (routes.isEmpty() && !unverified && legacyDiagnostics && location == Location.LEGACY) problem = diagnoseLegacy();
        return new Inventory(List.copyOf(candidates), problem, detail, unverified, hasOfflineRecords);
    }

    private Status discover(World origin, Selection action, String key, String scope, Callable<Boolean> authorized) throws Exception {
        HandoffProof restartProof = origin != null && origin.environment().equals("dedicated")
                ? HandoffProof.pending(state.resolveSibling("restart").resolve("v3"), origin.path()).orElse(null) : null;
        Location pinned = restartProof == null ? boundLocation(origin) : restartProof.location();
        Inventory inventory = scan(origin, pinned == null ? preferredLocation : pinned);
        if (pinned == null && preferredLocation == Location.PROFILE && inventory.absent())
            inventory = scan(origin, Location.LEGACY);
        List<Choice> candidates = inventory.choices();
        String problem = inventory.problem(), detail = inventory.detail();
        boolean unverified = inventory.incomplete();
        Preference saved = origin == null ? Preference.empty() : readPreference(origin);
        if (world != origin || closed) throw new Rejection("stale_binding");
        if (origin == null) {
            recover();
            return routeStatus(origin, problem, detail, List.of());
        }
        if (!saved.last().isBlank() && saved.label().isBlank()) {
            for (var candidate : candidates) {
                if (candidate.key().equals(saved.last())) {
                    saved = saved.remember(candidate, false);
                    break;
                }
            }
        }
        synchronized (this) {
            if (world != origin) throw new Rejection("stale_binding");
            preference = saved;
            if (unverified) routeVerified = false;
        }
        if (action != Selection.REFRESH && !authorized.call()) return new Status("permission_denied", "", List.of());
        if (action != Selection.REFRESH && (handoff || handoffPending || operationBusy.getAsBoolean()
                || watching(origin))) return new Status("busy", "", List.copyOf(candidates));
        boolean explicit = action == Selection.SESSION || action == Selection.FIX;
        Choice session = sessionChoice;
        String wanted = explicit ? key : session == null ? null : session.key();
        if (wanted == null && saved.fixed()) wanted = saved.pinned();
        var exact = candidates.stream().filter(c -> !c.target().isEmpty()).toList();
        if (restartProof != null) {
            handoffPending = true;
            if (action != Selection.REFRESH) return new Status("busy", "", List.copyOf(candidates));
            var recoveryTarget = exact.stream().filter(restartProof::matches).toList();
            if (recoveryTarget.size() != 1 || unverified || inventory.hasOfflineRecords()) return routeStatus(origin, "recovery_required", "", List.of());
            wanted = recoveryTarget.get(0).key();
        }
        if (action == Selection.ASK) {
            saved = new Preference(saved.last(), saved.label(), "", "", "");
            synchronized (this) {
                savePreference(origin, saved);
                sessionChoice = null;
            }
            wanted = null;
        }
        final String requested = wanted;
        List<Choice> matching = requested == null ? exact
                : candidates.stream().filter(c -> c.key().equals(requested)).toList();
        if (!explicit && requested != null && restartProof == null && matching.size() == 1) {
            String expectedScope = session != null ? session.scope() : saved.pinnedScope();
            if (!expectedScope.isEmpty() && !matching.get(0).scope().equals(expectedScope)) matching = List.of();
        }
        if (wanted == null && exact.isEmpty() && candidates.size() == 1) matching = candidates;
        if (matching.size() != 1 || unverified && wanted == null) {
            if (explicit) return new Status(unverified ? problem : "stale_ref", detail, List.copyOf(candidates));
            boolean connectionProblem = Set.of("offline", "backend_offline", "relay_unreachable", "response_timeout")
                    .contains(problem);
            boolean preferredOffline = wanted != null && !unverified
                    && (problem.equals("offline") || problem.equals("backend_offline"));
            if (candidates.isEmpty() && connectionProblem && !preferredOffline && releasing == null) {
                // Preserve the old binding identity until its software can be reached again.
                routeVerified = false;
                return routeStatus(origin, problem, detail, candidates);
            }
            if (!unverified || wanted != null && matching.isEmpty() && connectionProblem) {
                if (wanted != null) {
                    problem = "preferred_unavailable";
                    detail = wanted.equals(saved.pinned()) ? saved.pinnedLabel() : saved.label();
                    if (detail.isBlank()) detail = wanted;
                } else if (exact.size() > 1) problem = "target_selection_required";
                else if (!candidates.isEmpty()) problem = "target_not_found";
            }
            routeVerified = false;
            // Preserve the old instance identity for a later explicit switch or reconnect.
            if ("preferred_unavailable".equals(problem)) return routeStatus(origin, problem, detail, candidates);
            if (!releaseRoute(origin)) return new Status("busy", detail, List.copyOf(candidates));
            handoffPending = false;
            recover();
            return routeStatus(origin, problem, detail, List.copyOf(candidates));
        }
        Choice chosen = matching.get(0);
        if (explicit && !scope.isEmpty() && !chosen.scope().equals(scope))
            return new Status("stale_ref", "", List.copyOf(candidates));
        Binding old = binding;
        if (explicit && chosen.target().isEmpty() && action == Selection.FIX)
            return new Status("target_not_found", chosen.label(), List.copyOf(candidates));
        boolean differentTarget = old != null && (!old.choice().key().equals(chosen.key())
                || !old.choice().scope().equals(chosen.scope())
                || old.choice().capabilities().contains("folderCopy") != chosen.capabilities().contains("folderCopy"));
        if (releasing != null || differentTarget) {
            if (!releaseRoute(origin)) return new Status("busy", detail, List.copyOf(candidates));
        }
        Preference nextPreference = saved.remember(chosen, action == Selection.FIX);
        boolean sameRoute = old != null && old == binding && old.world() == origin
                && !differentTarget && old.endpoint().sameProcess(chosen.endpoint()) && restartProof == null;
        if (sameRoute && signalConnected()) {
            synchronized (this) {
                if (world != origin) throw new Rejection("stale_binding");
                if (explicit) {
                    savePreference(origin, nextPreference);
                    sessionChoice = chosen;
                }
                Choice previous = old.choice();
                if (!routeVerified || !previous.capabilities().equals(chosen.capabilities())
                        || !previous.appVersion().equals(chosen.appVersion())) {
                    advanceCapabilityGeneration();
                }
                old.choice = chosen;
                handoffPending = false;
                routeVerified = true;
            }
            recover();
            return routeStatus(origin, chosen.target().isEmpty() ? "target_not_found" : "connected",
                    chosen.endpoint().display(), List.copyOf(candidates));
        }
        Subscription next =
                subscribe.connect(
                        chosen.endpoint(),
                        origin,
                        raw -> changed(chosen.endpoint(), origin, raw),
                        () -> {
                            if (world == origin) {
                                retryAt = 0;
                                watches.values().forEach(w -> w.next = 0);
                            }
                        });
        boolean adopted = false;
        UUID id = null;
        try {
            if (!chosen.target().isEmpty()) {
                var request = worldBody(origin);
                request.addProperty("targetRef", chosen.target());
                if (chosen.capabilities().contains("folderCopy")) request.addProperty("folderCopy", true);
                if (restartProof != null) request.addProperty("handoffId", restartProof.id().toString());
                var bound = transport.call(chosen.endpoint().instance(), "bind", request, 5000);
                if (!string(bound, "targetRef").equals(chosen.target()))
                    throw new IOException("stale_binding");
                id = uuid(bound, "bindingId");
                if (restartProof != null) restartProof.confirm(bound);
            }
            Binding live = sameRoute && Objects.equals(old.id(), id) ? old : new Binding(origin, chosen, id);
            if (explicit && !authorized.call()) throw new Rejection("permission_denied");
            synchronized (this) {
                if (world != origin || closed) throw new Rejection("stale_binding");
                if (restartProof == null && (explicit || id != null) && !saved.equals(nextPreference))
                    savePreference(origin, nextPreference);
                if (explicit && restartProof == null) sessionChoice = chosen;
                handoffPending = restartProof != null;
                routeVerified = restartProof == null;
                detachSignal();
                subscriber = next;
                live.choice = chosen;
                binding = live;
                advanceCapabilityGeneration();
                adopted = true;
            }
            if (live.id() != null) sync(live);
            recover();
            retrySeconds = 1;
            return routeStatus(origin,
                    restartProof != null ? "recovery_required" : chosen.target().isEmpty() ? "target_not_found" : "connected",
                    chosen.endpoint().display(),
                    List.copyOf(candidates));
        } finally {
            if (!adopted) {
                next.close();
                if (id != null) transport.call(chosen.endpoint().instance(), "leave",
                        object("sessionId", origin.session(), "bindingId", id), 2000);
            }
        }
    }

    private static String diagnoseLegacy() {
        // Read-only diagnostic on the former route. It can never select a write endpoint.
        try (var q =
                new com.leafuke.minebackup.knotlink.sdk.OpenSocketQuerier(
                        "0x00000020", "0x00000010", "127.0.0.1", 6376, 1000, 1024 * 1024)) {
            String raw = q.query("cmd=GET_CAPABILITIES", 1, TimeUnit.SECONDS);
            if ("offline".equals(raw)) return "backend_offline";
            var reply = com.leafuke.minebackup.knotlink.protocol.KnotLinkResponse.parse(raw);
            if (!reply.isOk() || !reply.fields().containsKey("func_list")) return "unverified";
            var manifest = decode(reply.fields().get("func_list"), 1024 * 1024);
            if ("1.0".equals(string(manifest, "specVersion"))
                    && Set.of("MineBackup", "FolderRewind").contains(string(manifest, "appName")))
                return "protocol_mismatch";
            return "unverified";
        } catch (java.net.ConnectException e) {
            return "relay_unreachable";
        } catch (TimeoutException e) {
            return "response_timeout";
        } catch (Exception e) {
            return "unverified";
        }
    }

    private JsonObject hello(Endpoint endpoint) throws Exception {
        var h = transport.call(endpoint.instance(), "hello", object(), 5000);
        integer(h, "protocolMajor", 3, 3);
        if (!uuid(h, "domainId").equals(endpoint.domain())
                || !string(h, "product").equals(endpoint.product()))
            throw new Rejection("wrong_instance");
        return h;
    }

    private JsonObject worldBody(World w) throws IOException {
        return object(
                "sessionId",
                w.session(),
                "worldRoot",
                w.path().toRealPath().toString(),
                "environment",
                w.environment());
    }

    private synchronized Status routeStatus(World origin, String code, String detail, List<Choice> choices) {
        return world == origin ? setStatus(code, detail, choices) : new Status("stale_binding", "", List.of());
    }

    private Status setStatus(String code, String detail, List<Choice> choices) {
        return status = new Status(code, detail, List.copyOf(choices));
    }

    private Path preference(World w) {
        return state.resolve("bindings")
                .resolve(
                        UUID.nameUUIDFromBytes(
                                        w.path()
                                                .toString()
                                                .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                                + ".json");
    }

    private Preference readPreference(World w) throws IOException {
        Path file = preference(w);
        if (!Files.exists(file)) return Preference.empty();
        var json = InteropFiles.readObject(file);
        String last = json.get("choice").getAsString();
        return new Preference(last, json.has("label") ? json.get("label").getAsString() : "",
                json.has("pinned") ? string(json, "pinned") : "",
                json.has("pinnedLabel") ? json.get("pinnedLabel").getAsString() : "",
                json.has("pinnedScope") ? json.get("pinnedScope").getAsString() : "");
    }

    private synchronized void savePreference(World origin, Preference value) throws IOException {
        if (world != origin) throw new IOException("stale_binding");
        var record = object("choice", value.last(), "label", value.label());
        if (value.fixed()) {
            record.addProperty("pinned", value.pinned());
            record.addProperty("pinnedLabel", value.pinnedLabel());
            record.addProperty("pinnedScope", value.pinnedScope());
        }
        InteropFiles.writeObject(preference(origin), record);
        preference = value;
    }

    private static void distinguishLabels(List<Choice> choices) {
        var labels = new HashMap<String, Integer>();
        var refs = new HashMap<String, Integer>();
        for (var c : choices) {
            labels.merge(c.label(), 1, Integer::sum);
            refs.merge(shortRef(c.target()), 1, Integer::sum);
        }
        choices.replaceAll(c -> {
            if (labels.get(c.label()) == 1) return c;
            String ref = shortRef(c.target());
            String label = c.label() + " [" + (refs.get(ref) == 1 ? ref : c.target()) + "]";
            return new Choice(c.endpoint(), c.target(), c.scope(), label, c.capabilities(), c.appVersion());
        });
    }

    private static String shortRef(String target) {
        return Arrays.stream(target.split("/")).map(part -> part.substring(0, Math.min(8, part.length())))
                .collect(java.util.stream.Collectors.joining("/"));
    }

    private String targetLabel(Endpoint endpoint, JsonObject target, Map<String, String> cache) throws Exception {
        String label = string(target, "label");
        if (!endpoint.product().equals("folderrewind") || target.has("projectLabel")) return label;
        String ref = string(target, "targetRef");
        int slash = ref.lastIndexOf('/');
        if (slash < 1) return label;
        String config = ref.substring(0, slash);
        String key = endpoint.choice() + "/" + config;
        if (!cache.containsKey(key)) {
            var result = transport.call(endpoint.instance(), "catalog", object("view", "config", "configRef", config), 5000);
            if (!config.equals(string(result, "configRef"))) throw new Rejection("stale_ref");
            cache.put(key, string(result, "label"));
        }
        return cache.get(key) + " / " + label;
    }

    private boolean watching(World origin) {
        return watches.values().stream().anyMatch(w -> w.session.equals(origin.session()));
    }

    private boolean releaseRoute(World origin) throws Exception {
        Binding old;
        synchronized (this) {
            if (world != origin || handoff) return false;
            boolean wasVerified = routeVerified;
            routeVerified = false;
            if (operationBusy.getAsBoolean() || watching(origin)) {
                routeVerified = wasVerified;
                return false;
            }
            old = releasing != null ? releasing : binding;
            if (old == null) return true;
            releasing = old;
            binding = null;
            detachSignal();
        }
        // Keep the old identity until its idempotent leave is acknowledged.
        if (old.id() != null)
            transport.call(old.endpoint().instance(), "leave", object("sessionId", origin.session(), "bindingId", old.id()), 5000);
        synchronized (this) {
            if (world != origin) throw new Rejection("stale_binding");
            if (releasing == old) releasing = null;
        }
        return true;
    }

    private static String code(Exception error) {
        return error instanceof Rejection r
                ? r.code()
                : error instanceof java.net.ConnectException
                        ? "relay_unreachable"
                        : error instanceof TimeoutException ? "response_timeout" : "unverified";
    }

    private void changed(Endpoint e, World origin, String raw) {
        try {
            var hint = decode(raw, 4096);
            if (!string(hint, "type").equals("changed")
                    || integer(hint, "v", 3, 3) != 3
                    || !uuid(hint, "instanceId").equals(e.instance())
                    || !uuid(hint, "sessionId").equals(origin.session())) return;
            integer(hint, "rev", 1, 9_007_199_254_740_991L);
            Binding b = binding;
            if (b == null || b.world() != origin || !b.endpoint().sameProcess(e)) return;
            UUID id = uuid(hint, "operationId");
            Watch w =
                    watches.computeIfAbsent(
                            id, k -> new Watch(e, origin.session(), id, null, null));
            if (w.endpoint.sameProcess(e)) poll(w, true);
        } catch (Exception ignored) {
            /* Unrelated or invalid advisory frames never run a game action. */
        }
    }

    private void sync(Binding b) throws Exception {
        var list =
                transport
                        .call(
                                b.endpoint().instance(),
                                "sync",
                                object("sessionId", b.world().session(), "bindingId", b.id()),
                                2000)
                        .getAsJsonArray("operations");
        for (var item : list) {
            UUID id = uuid(item.getAsJsonObject(), "operationId");
            var w =
                    watches.computeIfAbsent(
                            id, k -> new Watch(b.endpoint(), b.world().session(), id, null, null));
            poll(w, true);
        }
    }

    private Path openingFence(Path root) throws IOException {
        return state.resolve("closed-worlds")
                .resolve(
                        UUID.nameUUIDFromBytes(
                                        root.toRealPath()
                                                .toString()
                                                .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                                + ".json");
    }

    public void rememberExit(Path root, Binding target, UUID operation) throws IOException {
        var record = object("operationId", operation, "domainId", target.endpoint().domain());
        target.endpoint().location().write(record);
        InteropFiles.writeObject(openingFence(root), record);
    }

    /** Called on the client's I/O executor before acquiring a fresh physical open reservation. */
    public record OpenFence(UUID operation, Location location) {}

    public OpenFence checkManualOpen(Path root) throws Exception {
        Path file = openingFence(root);
        if (Files.notExists(file)) return new OpenFence(null, manualOpenLocation());
        var record = InteropFiles.readObject(file);
        UUID id = uuid(record, "operationId");
        Location location = Location.read(record);
        var current = observe(uuid(record, "domainId"), id, List.of(location)).get(10, TimeUnit.SECONDS);
        if (!"finished".equals(current.state())
                || current.recoveryPending()
                || !"eligible".equals(current.reopen())
                || !InteropSnapshot.changesWorld(current.kind())
                || "unknown".equals(current.disk())) throw new Rejection("world_in_use");
        return new OpenFence(id, location);
    }

    private Location manualOpenLocation() throws Exception {
        if (preferredLocation == Location.PROFILE
                && !InteropFiles.endpoints(endpointDirectory(Location.LEGACY), Location.LEGACY).isEmpty()
                && scan(null, Location.PROFILE).absent())
            return Location.LEGACY;
        return preferredLocation;
    }

    public void opened(Path root, UUID id) throws IOException {
        if (id == null) return;
        var file = openingFence(root);
        if (Files.isRegularFile(file)
                && uuid(InteropFiles.readObject(file), "operationId").equals(id))
            Files.deleteIfExists(file);
    }

    public CompletableFuture<InteropSnapshot> observe(UUID domain, UUID operation) {
        return observe(domain, operation, null);
    }

    private CompletableFuture<InteropSnapshot> observe(UUID domain, UUID operation, List<Location> lookup) {
        return async(
                queries,
                () -> {
                    List<Location> search = lookup;
                    if (search == null) {
                        var tracked = watches.get(operation);
                        var record = pointer(operation);
                        if (tracked != null && tracked.endpoint.domain().equals(domain)) search = List.of(tracked.endpoint.location());
                        else if (Files.notExists(record)) search = locations();
                        else {
                            var pending = InteropFiles.readObject(record);
                            search = uuid(pending, "domainId").equals(domain)
                                    ? List.of(Location.read(pending)) : locations();
                        }
                    }
                    var endpointsForDomain = new ArrayList<Endpoint>();
                    for (Location location : search) {
                        for (Endpoint endpoint : InteropFiles.endpoints(endpointDirectory(location), location))
                            if (endpoint.domain().equals(domain)) endpointsForDomain.add(endpoint);
                    }
                    if (endpointsForDomain.size() != 1)
                        throw new Rejection(
                                endpointsForDomain.isEmpty()
                                        ? "backend_offline"
                                        : "target_ambiguous");
                    var endpoint = endpointsForDomain.get(0);
                    hello(endpoint);
                    var result =
                            InteropSnapshot.parse(
                                    transport.call(
                                            endpoint.instance(),
                                            "get",
                                            object("operationId", operation),
                                            5000));
                    if (!result.operation().equals(operation))
                        throw new IOException("wrong_operation");
                    return result;
                });
    }

    private record CatalogName(UUID instance, String target, String ref) {}
    private final Map<CatalogName, String> names = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<CatalogName, String> entry) {
            // Selection can refer to any entry from the most recent catalog read.
            return size() > MAX_CATALOG_ENTRIES;
        }
    });

    private String rememberName(Binding origin, String target, JsonObject row) {
        if (!row.has("backupRef") || !row.has("label") || !row.get("label").isJsonPrimitive()) return "";
        String label = row.get("label").getAsString();
        if (!label.isBlank()) names.put(new CatalogName(origin.endpoint().instance(), target,
                row.get("backupRef").getAsString()), label);
        return label;
    }

    /** Display-only lookup. Never substitute the latest entry for the requested version. */
    public CompletableFuture<String> backupName(Binding origin, String target, String ref) {
        String cached = names.get(new CatalogName(origin.endpoint().instance(), target, ref));
        if (cached != null) return CompletableFuture.completedFuture(cached);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(900);
        return async(queries, () -> {
            var request = object("view", "backups", "targetRef", target);
            var cursors = new HashSet<String>();
            while (binding == origin && cursors.size() < 8) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) break;
                var page = transport.call(origin.endpoint().instance(), "catalog", request, (int) remaining);
                if (binding != origin) break;
                for (var item : page.getAsJsonArray("items")) {
                    var row = item.getAsJsonObject();
                    String label = rememberName(origin, target, row);
                    if (ref.equals(string(row, "backupRef"))) return label;
                }
                if (!page.has("nextCursor")) break;
                String cursor = string(page, "nextCursor");
                if (!cursors.add(cursor)) break;
                request.addProperty("cursor", cursor);
            }
            return "";
        }).completeOnTimeout("", 1, TimeUnit.SECONDS).exceptionally(error -> "");
    }

    public CompletableFuture<JsonArray> catalog(String view, JsonObject filters) {
        return catalog(binding, view, filters);
    }

    public CompletableFuture<JsonArray> catalog(Binding b, String view, JsonObject filters) {
        return async(
                queries,
                () -> {
                    if (b == null || binding != b) throw new Rejection("stale_binding");
                    JsonObject req = filters.deepCopy();
                    req.addProperty("view", view);
                    boolean backups = view.equals("backups");
                    boolean branches = view.equals("branches") || view.equals("branch") || view.equals("branchBackups");
                    long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
                    long remainingBytes = BACKUP_CATALOG_BYTE_BUDGET;
                    var items = new JsonArray();
                    var cursors = new HashSet<String>();
                    do {
                        int timeout = 5000;
                        if (branches) {
                            long remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                            if (remainingMillis <= 0) throw new java.net.SocketTimeoutException("Branch catalog timed out");
                            timeout = (int) Math.min(30_000L, remainingMillis);
                        }
                        var body = transport.call(b.endpoint().instance(), "catalog", req, timeout);
                        if (binding != b) throw new Rejection("stale_binding");
                        if (backups || branches) {
                            // Bound the combined payload before retaining another page.
                            remainingBytes -= 3L * body.toString().length();
                            if (remainingBytes < 0) throw new IOException("oversized_catalog");
                        }
                        if (!body.has("items")) {
                            items.add(body);
                            break;
                        }
                        var page = body.getAsJsonArray("items");
                        if (page.size() > 100 || items.size() + page.size() > MAX_CATALOG_ENTRIES)
                            throw new IOException("oversized_catalog");
                        items.addAll(page);
                        if (!body.has("nextCursor")) break;
                        String cursor = string(body, "nextCursor");
                        if (!cursors.add(cursor)) throw new IOException("invalid_cursor");
                        req.addProperty("cursor", cursor);
                    } while (true);
                    if ((backups || view.equals("latest")) && filters.has("targetRef")) {
                        for (var item : items) rememberName(b, string(filters, "targetRef"), item.getAsJsonObject());
                    }
                    return items;
                });
    }

    public CompletableFuture<JsonObject> submit(
            UUID id, String kind, String target, JsonObject options) {
        return submit(binding(), id, kind, target, options);
    }

    public CompletableFuture<JsonObject> submit(Binding b, UUID id, String kind, String target, JsonObject options) {
        return async(
                queries,
                () -> {
                    if (b == null || binding() != b || world != b.world()) throw new Rejection("stale_binding");
                    String targetRef = target == null ? b.choice().target() : target;
                    if (b.id() == null && (!options.has("explicitTarget") || targetRef.isBlank()))
                        throw new Rejection("stale_binding");
                    if (InteropSnapshot.changesWorld(kind)
                            && b.choice().scope().equals("container")
                            && targetRef.equals(b.choice().target()))
                        throw new Rejection("target_unverified");
                    var h = hello(b.endpoint());
                    long receiptWindow =
                            System.nanoTime()
                                    + TimeUnit.MILLISECONDS.toNanos(
                                            integer(h, "admissionTtlMs", 1, 120000));
                    var body =
                            object(
                                    "operationId",
                                    id,
                                    "sessionId",
                                    b.world().session(),
                                    "targetRef",
                                    targetRef,
                                    "kind",
                                    kind,
                                    "admissionRef",
                                    string(h, "admissionRef"),
                                    "options",
                                    options);
                    if (b.id() != null) body.addProperty("bindingId", b.id().toString());
                    if (binding != b) throw new Rejection("stale_binding");
                    var w = new Watch(b.endpoint(), b.world().session(), id, kind, targetRef);
                    if (kind.equals("checkout")) {
                        w.branchId = uuid(options, "branchId");
                        w.branchUpdateId = uuid(options, "updateId");
                    }
                    synchronized (this) {
                        if (watches.values().stream().anyMatch(existing -> existing.session.equals(w.session)
                                && (kind.equals("checkout") || "checkout".equals(existing.kind)))) throw new Rejection("busy");
                        if (binding() != b || world != b.world() || releasing != null) throw new Rejection("stale_binding");
                        if (watches.containsKey(id) || Files.exists(pointer(id)))
                            throw new Rejection("request_conflict");
                        w.busy.set(true);
                        persist(w);
                        watches.put(id, w);
                    }
                    try {
                        JsonObject receipt;
                        try {
                            receipt = transport.call(b.endpoint().instance(), "submit", body, 5000);
                        } catch (Rejection rejected) {
                            if (!rejected.code().equals("backend_offline")) {
                                forget(w);
                                throw rejected;
                            }
                            throw rejected;
                        } catch (Exception first) {
                            try {
                                receipt = get(w);
                            } catch (Rejection missing) {
                                if (!missing.code().equals("result_unknown")
                                        || !kind.equals("backup")
                                        || options.has("protect")
                                        || System.nanoTime() >= receiptWindow
                                        || binding != b) throw first;
                                receipt =
                                        transport.call(
                                                b.endpoint().instance(), "submit", body, 5000);
                            }
                        }
                        accept(w, receipt);
                        return receipt;
                    } catch (Exception error) {
                        if (watches.containsKey(id)) {
                            w.next = 0;
                            if (binding == b) listener.receiptMissing(id, b, kind, targetRef);
                            return object("observation", "unconfirmed");
                        }
                        throw error;
                    } finally {
                        w.busy.set(false);
                    }
                });
    }

    private static final class Watch {
        volatile Endpoint endpoint;
        final UUID session, id;
        volatile String kind, target;
        UUID branchId, branchUpdateId;
        InteropSnapshot previous;
        long rev, lastSeen = System.nanoTime();
        volatile long next;
        volatile boolean detached;
        final AtomicBoolean busy = new AtomicBoolean();
        final Map<UUID, RunStep> steps = new ConcurrentHashMap<>();

        Watch(Endpoint e, UUID session, UUID id, String kind, String target) {
            this.endpoint = e;
            this.session = session;
            this.id = id;
            this.kind = kind;
            this.target = target;
        }
    }

    private static final class RunStep {
        final InteropSnapshot.Action action;
        volatile InteropSnapshot.Ack ack;
        volatile boolean completed;

        RunStep(InteropSnapshot.Action action) {
            this.action = action;
        }
    }

    private void persist(Watch w) throws IOException {
        var record = object(
                        "product",
                        w.endpoint.product(),
                        "domainId",
                        w.endpoint.domain(),
                        "instanceId",
                        w.endpoint.instance(),
                        "ownerPid",
                        ProcessHandle.current().pid(),
                        "ownerStarted",
                        ProcessHandle.current()
                                .info()
                                .startInstant()
                                .map(java.time.Instant::toString)
                                .orElse("unknown"),
                        "sessionId",
                        w.session,
                        "operationId",
                        w.id,
                        "kind",
                        w.kind,
                        "targetRef",
                        w.target);
        w.endpoint.location().write(record);
        if ("checkout".equals(w.kind)) {
            record.addProperty("branchId", w.branchId.toString());
            record.addProperty("updateId", w.branchUpdateId.toString());
        }
        InteropFiles.writeObject(pointer(w.id), record);
    }

    private Path pointer(UUID id) {
        return state.resolve("pending").resolve(id + ".json");
    }

    private void forget(Watch w) throws IOException {
        Files.deleteIfExists(pointer(w.id));
        watches.remove(w.id, w);
    }

    private void recover() throws Exception {
        Path dir = state.resolve("pending");
        if (!Files.isDirectory(dir)) return;
        var byLocation = new EnumMap<Location, List<Endpoint>>(Location.class);
        try (var files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path path : files) {
                var r = InteropFiles.readObject(path);
                UUID id = uuid(r, "operationId"), domain = uuid(r, "domainId");
                if (r.has("ownerPid")) {
                    long pid = integer(r, "ownerPid", 1, Long.MAX_VALUE);
                    if (pid != ProcessHandle.current().pid()
                            && ProcessHandle.of(pid)
                                    .filter(ProcessHandle::isAlive)
                                    .filter(
                                            p ->
                                                    p.info()
                                                            .startInstant()
                                                            .map(
                                                                    at ->
                                                                            at.toString()
                                                                                    .equals(
                                                                                            r.get(
                                                                                                            "ownerStarted")
                                                                                                    .getAsString()))
                                                            .orElse(true))
                                    .isPresent()) continue;
                }
                String product = string(r, "product");
                var location = Location.read(r);
                if (!byLocation.containsKey(location))
                    byLocation.put(location, InteropFiles.endpoints(endpointDirectory(location), location));
                var matches =
                        byLocation.get(location).stream()
                                .filter(
                                        e ->
                                                e.domain().equals(domain)
                                                        && e.product().equals(product))
                                .toList();
                if (matches.size() != 1) continue;
                var e = matches.get(0);
                var existing = watches.get(id);
                if (existing != null && existing.endpoint.sameProcess(e)) {
                    if (existing.detached) existing.next = 0;
                    existing.detached = false;
                    continue;
                }
                hello(e);
                var recovered =
                        new Watch(
                                e,
                                uuid(r, "sessionId"),
                                id,
                                string(r, "kind"),
                                string(r, "targetRef"));
                if ("checkout".equals(recovered.kind)) {
                    recovered.branchId = uuid(r, "branchId");
                    recovered.branchUpdateId = uuid(r, "updateId");
                }
                watches.put(id, recovered);
                poll(recovered, true);
            }
        }
    }

    private void tick() {
        if (closed) return;
        World current = world;
        if (current != null && !handoff) {
            try {
                Location location = boundLocation(current);
                Path directory = endpointDirectory(location == null ? preferredLocation : location);
                long stamp = Files.exists(directory) ? Files.getLastModifiedTime(directory).toMillis() : 0;
                if (lastDirectoryStamp != stamp) {
                    lastDirectoryStamp = stamp;
                    retryAt = 0;
                    refresh();
                }
            } catch (IOException ignored) {
                /* A failed directory read cannot invalidate existing receipts. */
            }
        }
        if (world != null
                && !handoff
                && (!signalConnected() || binding() == null)
                && System.nanoTime() >= retryAt) {
            retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(retrySeconds);
            retrySeconds = Math.min(30, retrySeconds * 2);
            refresh();
        }
        for (Watch w : watches.values()) {
            if (w.detached && System.nanoTime() - w.lastSeen >= Duration.ofHours(24).toNanos())
                watches.remove(w.id, w);
            else if (System.nanoTime() >= w.next) poll(w, false);
        }
    }

    private JsonObject get(Watch w) throws Exception {
        return transport.call(
                w.endpoint.instance(),
                "get",
                object("operationId", w.id, "sessionId", w.session),
                2000);
    }

    private boolean showDiagnostics(Watch watch) {
        var active = world;
        var current = binding;
        return active == null || current != null && active == current.world()
                && active.session().equals(watch.session) && current.endpoint().sameProcess(watch.endpoint)
                && ("backupAll".equals(watch.kind) || current.choice().target().equals(watch.target));
    }

    private void poll(Watch w, boolean wake) {
        if (!w.busy.compareAndSet(false, true)) {
            if (wake) w.next = 0;
            return;
        }
        w.next = System.nanoTime() + Duration.ofSeconds(signalConnected() ? 60 : 2).toNanos();
        async(
                        control,
                        () -> {
                            try {
                                accept(w, get(w));
                            } catch (Exception error) {
                                if (error instanceof Rejection refused
                                        && "backend_offline".equals(refused.code())) {
                                    if (handoff || world == null)
                                        async(
                                                queries,
                                                () -> {
                                                    recover();
                                                    return null;
                                                });
                                    else refresh();
                                }
                                if (System.nanoTime() - w.lastSeen
                                        >= Duration.ofMinutes(2).toNanos()) {
                                    if (!w.detached) {
                                        w.detached = true;
                                        listener.unconfirmed(w.id, InteropSnapshot.changesWorld(w.kind));
                                    }
                                    if (showDiagnostics(w)) setStatus(
                                            "result_unknown",
                                            w.id.toString().substring(0, 8),
                                            status.choices());
                                    w.next = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                                } else w.next = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                            } finally {
                                w.busy.set(false);
                            }
                            return null;
                        })
                .exceptionally(
                        error -> {
                            w.busy.set(false);
                            return null;
                        });
    }

    private void accept(Watch w, JsonObject body) throws Exception {
        var value = InteropSnapshot.parse(body);
        if (watches.get(w.id) != w
                || !w.id.equals(value.operation())
                || w.kind != null && !w.kind.equals(value.kind())
                || w.target != null && !w.target.equals(value.target()))
            throw new IOException("wrong_operation");
        if (value.kind().equals("checkout") && (!Objects.equals(w.branchId, value.branchId())
                || !Objects.equals(w.branchUpdateId, value.branchUpdateId()))) {
            if (w.kind == null) watches.remove(w.id, w);
            throw new IOException("unrequested_checkout");
        }
        if (w.kind == null) {
            Binding current = binding;
            if (current == null
                    || !current.endpoint().sameProcess(w.endpoint)
                    || value.step() == null && !current.choice().target().equals(value.target())) {
                watches.remove(w.id, w);
                return;
            }
            w.kind = value.kind();
            w.target = value.target();
            if (!value.state().equals("finished")) persist(w);
        }
        if (value.rev() < w.rev) return;
        if (w.previous != null
                && (value.rev() == w.rev && !w.previous.equals(value)
                        || w.previous.result() != null
                                && !w.previous.result().equals(value.result())))
            throw new IOException("snapshot_conflict");
        w.previous = value;
        boolean fresh = value.rev() > w.rev;
        w.rev = value.rev();
        w.lastSeen = System.nanoTime();
        w.detached = false;
        if (fresh) {
            Binding origin = binding;
            boolean visible = origin != null && origin.world() == world
                    && origin.world().session().equals(w.session) && origin.endpoint().sameProcess(w.endpoint);
            if (showDiagnostics(w))
                latest = new Observation(w.endpoint.display(), value);
            listener.snapshot(value, visible ? origin : null);
        }
        if (value.state().equals("unresolved") && showDiagnostics(w))
            setStatus(
                    value.recoveryPending() ? "recovery_required" : "result_unknown",
                    w.id.toString().substring(0, 8),
                    status.choices());
        Binding b = binding;
        if (value.step() != null
                && b != null
                && b.world().session().equals(w.session)
                && b.endpoint().sameProcess(w.endpoint)
                && value.step().session().equals(w.session)
                && value.step().target().equals(b.choice().target())) {
            runStep(w, b, value);
        } else if (value.state().equals("finished")
                && (!InteropSnapshot.changesWorld(value.kind())
                        || Set.of(
                                        "opened",
                                        "openFailed",
                                        "scriptStarted",
                                        "abandoned",
                                        "unconfirmed")
                                .contains(Objects.toString(value.followUp(), ""))
                        || value.reopen().equals("notRequested")
                        || value.kind().equals("checkout") && !value.recoveryPending() && value.followUp() == null)) forget(w);
    }

    private void runStep(Watch w, Binding b, InteropSnapshot value) throws Exception {
        var action = value.step();
        var previous = w.steps.get(action.id());
        if (previous != null) {
            if (previous.ack != null && !previous.completed) acknowledge(w, previous);
            return;
        }
        var request =
                object(
                        "operationId",
                        w.id,
                        "sessionId",
                        w.session,
                        "stepId",
                        action.id(),
                        "verb",
                        "claim");
        long sent = System.nanoTime();
        var grant = transport.call(w.endpoint.instance(), "step", request, 2000);
        if (!uuid(grant, "stepId").equals(action.id())
                || !string(grant, "kind").equals(action.kind()))
            throw new IOException("invalid_claim");
        long deadline =
                sent
                        + TimeUnit.MILLISECONDS.toNanos(
                                integer(grant, "remainingMs", 0, Integer.MAX_VALUE));
        var run = new RunStep(action);
        if (w.steps.putIfAbsent(action.id(), run) != null) return;
        BooleanSupplier live =
                () -> binding == b && world == b.world() && watches.get(w.id) == w && !closed;
        CompletionStage<InteropSnapshot.Ack> done;
        if (!live.getAsBoolean() || System.nanoTime() >= deadline)
            done = CompletableFuture.completedFuture(InteropSnapshot.Ack.of("abandoned"));
        else {
            try {
                done = listener.perform(b, value, deadline, live);
            } catch (RuntimeException error) {
                done = CompletableFuture.failedFuture(error);
            }
        }
        done.whenComplete(
                (ack, error) -> {
                    run.ack = error == null && ack != null ? ack : InteropSnapshot.Ack.of("failed");
                    w.next = 0;
                    // Same step may already be in flight. A lost ACK is retried by the periodic
                    // read.
                    async(
                            control,
                            () -> {
                                synchronized (run) {
                                    if (!run.completed) acknowledge(w, run);
                                }
                                return null;
                            });
                });
    }

    private void acknowledge(Watch w, RunStep run) throws Exception {
        var ack = run.ack;
        var body =
                object(
                        "operationId",
                        w.id,
                        "sessionId",
                        w.session,
                        "stepId",
                        run.action.id(),
                        "verb",
                        "ack",
                        "outcome",
                        ack.outcome());
        if (ack.continuous() != null) body.addProperty("continuous", ack.continuous());
        if (ack.handoffId() != null) body.addProperty("handoffId", ack.handoffId().toString());
        var confirmed =
                InteropSnapshot.parse(transport.call(w.endpoint.instance(), "step", body, 2000));
        if (!confirmed.operation().equals(w.id)
                || !confirmed.target().equals(w.target)
                || !confirmed.kind().equals(w.kind)) throw new IOException("wrong_operation");
        run.completed = true;
        w.next = 0;
        listener.actionAcknowledged(w.id, run.action.kind());
    }

    @Override
    public synchronized void close() {
        closed = true;
        world = null;
        binding = null;
        if (subscriber != null) subscriber.close();
        timer.shutdownNow();
        control.shutdownNow();
        queries.shutdownNow();
        pending.forEach(
                task -> task.completeExceptionally(new CancellationException("client_closed")));
    }
}
