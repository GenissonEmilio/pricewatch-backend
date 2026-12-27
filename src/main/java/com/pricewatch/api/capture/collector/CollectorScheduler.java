package com.pricewatch.api.capture.collector;

import com.pricewatch.api.capture.CollectorRetryPolicy;
import com.pricewatch.api.capture.CollectorRetryPolicy.Decision;
import com.pricewatch.api.capture.CollectorRetryPolicy.Failure;
import com.pricewatch.api.capture.PriceCaptureService;
import com.pricewatch.api.capture.collector.CollectorStore.ItemOutcome;
import com.pricewatch.api.capture.collector.CollectorStore.LeaseLost;
import com.pricewatch.api.capture.collector.CollectorStore.Run;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Result;
import com.pricewatch.api.catalog.CatalogAdminService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(CollectorSettings.class)
class CollectorScheduler {
    private static final Logger log = LoggerFactory.getLogger(CollectorScheduler.class);
    private static final Duration LEASE_MARGIN = Duration.ofSeconds(5);
    private static final TypeReference<List<CollectedItem>> ITEMS = new TypeReference<>() {};

    private final UUID owner = UUID.randomUUID();
    private final Set<UUID> activeRequests = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor requests = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("collector-provider-", 0).factory());
    private final JsonMapper json = JsonMapper.builder().build();
    private final CollectorStore store;
    private final PriceCaptureService captures;
    private final CatalogAdminService catalog;
    private final CollectorSettings settings;
    private final Map<String, PriceSourceAdapter> adapters;

    CollectorScheduler(CollectorStore store, PriceCaptureService captures, CatalogAdminService catalog,
                       CollectorSettings settings, ObjectProvider<PriceSourceAdapter> adapters) {
        this.store = store;
        this.captures = captures;
        this.catalog = catalog;
        this.settings = settings;
        this.adapters = adapters.stream().collect(Collectors.toUnmodifiableMap(PriceSourceAdapter::sourceCode,
                adapter -> adapter));
    }

    @Scheduled(fixedDelayString = "${pricewatch.collector.poll-interval:PT1S}",
            initialDelayString = "${pricewatch.collector.poll-interval:PT1S}")
    public void tick() {
        settings.sources().forEach((code, limits) -> {
            PriceSourceAdapter adapter = adapters.get(code);
            if (adapter != null && !Thread.currentThread().isInterrupted()) {
                collect(adapter, limits);
            }
        });
    }

    void collect(PriceSourceAdapter adapter, CollectorSettings.Source limits) {
        Duration ttl = limits.requestTimeout().plus(LEASE_MARGIN);
        Optional<Run> started;
        try {
            started = store.start(adapter.sourceCode(), owner, ttl);
        } catch (RuntimeException failure) {
            log.warn("collector_source_start_failed source={}", adapter.sourceCode());
            return;
        }

        started.ifPresent(run -> {
            Failure failure;
            try {
                failure = execute(run, adapter, limits, ttl);
            } catch (LeaseLost lost) {
                log.warn("collector_lease_lost source={} run={}", run.sourceCode(), run.id());
                return;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure = Failure.TRANSIENT;
            } catch (RuntimeException internalError) {
                failure = Failure.TRANSIENT;
                log.warn("collector_processing_failed source={} run={}", run.sourceCode(), run.id());
            }
            finish(run, failure, limits.interval());
        });
    }

    private Failure execute(Run run, PriceSourceAdapter adapter, CollectorSettings.Source limits, Duration ttl)
            throws InterruptedException {
        long deadline = System.nanoTime() + limits.maxRunDuration().toNanos();
        var retries = new CollectorRetryPolicy(limits.retryBaseDelay(), limits.retryMaxDelay(),
                limits.maxAttempts(), RandomGenerator.getDefault());
        Set<String> seenCursors = new HashSet<>();
        String cursor = store.cursor(run);
        var pending = store.pending(run);
        int pages = 0;
        int itemsLeft = limits.maxItems();
        while (pages < limits.maxPages() && itemsLeft > 0) {
            if (remaining(deadline).isZero()) {
                return Failure.TRANSIENT;
            }
            if (pending.isEmpty()) {
                Fetch fetch = fetch(run, adapter, limits, ttl, cursor, itemsLeft, deadline, retries);
                if (fetch.failure() != null) {
                    return fetch.failure();
                }
                Result.Page page = fetch.page();
                String next = page.nextCursor() == null ? null : page.nextCursor().orElse(null);
                seenCursors.add(cursor);
                if (page.nextCursor() == null || page.items().size() > itemsLeft
                        || next != null && (!validCursor(next) || seenCursors.contains(next))) {
                    return Failure.INVALID_RESPONSE;
                }
                if (remaining(deadline).isZero()) {
                    return Failure.TRANSIENT;
                }
                UUID pageId = UUID.randomUUID();
                List<CollectedItem> items = page.items().stream()
                        .map(item -> CollectedItem.prepare(item, run.sourceCode(), run.allowedHosts(), pageId)).toList();
                String content = json.writeValueAsString(items);
                store.stage(run, pageId, pages + 1, cursor, next, items.size(), content);
                log.debug("collector_page_staged source={} run={} page={} cursor_digest={} items={}",
                        run.sourceCode(), run.id(), pageId, cursor == null ? null : CollectedItem.digest(cursor),
                        items.size());
                pending = Optional.of(new CollectorStore.Page(pageId, next, 0, content));
            }

            CollectorStore.Page page = pending.orElseThrow();
            List<CollectedItem> items = json.readValue(page.items(), ITEMS);
            int index = page.processed();
            while (index < items.size() && itemsLeft > 0) {
                if (remaining(deadline).isZero()) {
                    return Failure.TRANSIENT;
                }
                store.renew(run, ttl);
                CollectedItem item = items.get(index);
                store.recordItem(run, page.id(), index, item.listingExternalId(), capture(run, item));
                index++;
                itemsLeft--;
            }
            if (index < items.size()) {
                return null;
            }
            store.completePage(run, page.id());
            if (page.cursorOut() == null) {
                return null;
            }
            cursor = page.cursorOut();
            pending = Optional.empty();
            pages++;
        }
        return null;
    }

    private Fetch fetch(Run run, PriceSourceAdapter adapter, CollectorSettings.Source limits, Duration ttl,
                        String cursor, int itemLimit, long deadline, CollectorRetryPolicy policy)
            throws InterruptedException {
        int attempts = 0;
        while (!remaining(deadline).isZero()) {
            Duration wait = store.reserveRequest(run, ttl, limits.minRequestInterval());
            if (wait.isPositive()) {
                if (wait.compareTo(remaining(deadline)) >= 0) {
                    break;
                }
                store.renew(run, wait.plus(ttl));
                Thread.sleep(wait);
                continue;
            }

            Duration timeLeft = remaining(deadline);
            if (timeLeft.isZero()) {
                break;
            }
            Duration timeout = timeLeft.compareTo(limits.requestTimeout()) < 0 ? timeLeft : limits.requestTimeout();
            var request = new PriceSourceAdapter.FetchRequest(Optional.ofNullable(cursor), itemLimit, timeout,
                    run.allowedHosts());
            Result result = call(run, adapter, request);
            if (result instanceof Result.Page page) {
                return new Fetch(page, null);
            }

            attempts++;
            Failure failure = switch (result) {
                case Result.RateLimited ignored -> Failure.TRANSIENT;
                case Result.Unavailable unavailable -> unavailable.retryable() ? Failure.TRANSIENT : Failure.PERMANENT;
                case Result.AccessDenied ignored -> Failure.ACCESS_DENIED;
                case Result.InvalidResponse ignored -> Failure.INVALID_RESPONSE;
                case Result.Page ignored -> throw new IllegalStateException();
            };
            Decision decision;
            if (result instanceof Result.RateLimited limited) {
                if (limited.retryAfter() == null || limited.retryAfter().filter(Duration::isNegative).isPresent()) {
                    return new Fetch(null, Failure.INVALID_RESPONSE);
                }
                decision = policy.afterRateLimit(attempts, limited.retryAfter());
            } else {
                decision = policy.afterFailure(attempts, failure);
            }
            if (decision instanceof Decision.Retry retry) {
                store.defer(run, retry.delay());
                continue;
            }
            if (decision instanceof Decision.Exhausted exhausted && exhausted.retryAfter().isPresent()) {
                store.defer(run, exhausted.retryAfter().get());
            }
            return new Fetch(null, failure);
        }
        return new Fetch(null, Failure.TRANSIENT);
    }

    private Result call(Run run, PriceSourceAdapter adapter, PriceSourceAdapter.FetchRequest request)
            throws InterruptedException {
        long deadline = System.nanoTime() + request.timeout().toNanos();
        Future<Result> future;
        try {
            future = requests.submit(() -> {
                if (!activeRequests.add(run.sourceId())) {
                    return new Result.Unavailable(true);
                }
                try {
                    if (!store.mayFetch(run)) {
                        throw new LeaseLost();
                    }
                    Duration timeLeft = remaining(deadline);
                    if (timeLeft.isZero() || Thread.currentThread().isInterrupted()) {
                        return new Result.Unavailable(true);
                    }
                    return adapter.fetchPage(new PriceSourceAdapter.FetchRequest(request.cursor(), request.limit(),
                            timeLeft, request.allowedHosts()));
                } finally {
                    activeRequests.remove(run.sourceId());
                }
            });
        } catch (RejectedExecutionException busy) {
            return new Result.Unavailable(true);
        }
        try {
            Result result = future.get(remaining(deadline).toNanos(), TimeUnit.NANOSECONDS);
            return result == null ? new Result.InvalidResponse() : result;
        } catch (TimeoutException timeout) {
            future.cancel(true);
            return new Result.Unavailable(true);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            throw interrupted;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof LeaseLost lost) {
                throw lost;
            }
            return new Result.Unavailable(true);
        }
    }

    private ItemOutcome capture(Run run, CollectedItem item) {
        if (item.price() == null) {
            return ItemOutcome.INVALID_OBSERVATION;
        }
        var mapping = store.mapping(run, item);
        if (mapping.isEmpty()) {
            catalog.discoverOffer(run.sourceId(), item.listingExternalId(), item.sellerExternalId(), item.sellerName(),
                    item.evidence());
            return ItemOutcome.PENDING_MAPPING;
        }
        var approved = mapping.get();
        return switch (captures.captureCollector(run.sourceId(), run.owner(), run.token(), run.id(),
                approved.productId(), approved.offerId(), item.idempotencyKey(), item.providerObservationId(),
                item.sellerName(), item.price().toObservation())) {
            case CREATED, REPLAYED -> ItemOutcome.ACCEPTED;
            case CONFLICT -> ItemOutcome.CONFLICT;
            case INVALID_OBSERVATION -> ItemOutcome.INVALID_OBSERVATION;
            case INVALID_MAPPING -> ItemOutcome.PENDING_MAPPING;
            case LEASE_LOST -> throw new LeaseLost();
        };
    }

    private void finish(Run run, Failure failure, Duration interval) {
        try {
            var summary = store.finish(run, failure, interval);
            log.info("collector_run_finished source={} run={} failure={} next_attempt={} pages={} accepted={} "
                            + "pending_mapping={} invalid={}", run.sourceCode(), run.id(), failure,
                    failure == Failure.ACCESS_DENIED ? null : summary.nextAttemptAt(), summary.pages(),
                    summary.accepted(), summary.pending(), summary.invalid());
        } catch (RuntimeException incomplete) {
            log.warn("collector_finish_failed source={} run={}", run.sourceCode(), run.id());
        }
    }

    private static boolean validCursor(String value) {
        return !value.isBlank() && value.length() <= 4096 && value.chars().noneMatch(Character::isISOControl);
    }

    private static Duration remaining(long deadline) {
        return Duration.ofNanos(Math.max(0L, deadline - System.nanoTime()));
    }

    @PreDestroy
    void stopProviderCalls() {
        requests.shutdownNow();
    }

    private record Fetch(Result.Page page, Failure failure) {}
}
