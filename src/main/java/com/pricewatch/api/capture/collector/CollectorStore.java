package com.pricewatch.api.capture.collector;

import com.pricewatch.api.capture.CollectorRetryPolicy.Failure;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class CollectorStore {
    private static final Duration MAX_DELAY = Duration.ofDays(36500);
    private final JdbcClient jdbc;

    CollectorStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Run(UUID sourceId, String sourceCode, Set<String> allowedHosts, UUID owner, long token, UUID id) {}

    private record Source(UUID id, Set<String> hosts) {}

    private record Lease(Instant expiresAt, Instant nextAttemptAt, UUID pendingPageId) {}

    record Page(UUID id, String cursorOut, int processed, String items) {}

    record Mapping(UUID productId, UUID offerId) {}

    record Summary(Instant nextAttemptAt, int pages, int accepted, int pending, int invalid) {}

    enum ItemOutcome {
        ACCEPTED, PENDING_MAPPING, INVALID_OBSERVATION, CONFLICT
    }

    @Transactional(timeout = 5)
    public Optional<Run> start(String sourceCode, UUID owner, Duration ttl) {
        var source = jdbc.sql("""
                SELECT id, allowed_hosts FROM sources
                WHERE code = :code AND enabled AND cardinality(allowed_hosts) > 0
                """).param("code", sourceCode).query((rs, row) -> new Source(rs.getObject("id", UUID.class),
                        readHosts(rs))).optional();
        if (source.isEmpty()) {
            return Optional.empty();
        }
        Source selected = source.get();
        var token = jdbc.sql("""
                INSERT INTO collector_leases (source_id, owner_id, fencing_token, acquired_at, heartbeat_at, expires_at)
                VALUES (:source, :owner, 1, clock_timestamp(), clock_timestamp(),
                        clock_timestamp() + :ttl * interval '1 millisecond')
                ON CONFLICT (source_id) DO UPDATE
                SET owner_id = excluded.owner_id, fencing_token = collector_leases.fencing_token + 1,
                    acquired_at = clock_timestamp(), heartbeat_at = clock_timestamp(),
                    expires_at = clock_timestamp() + :ttl * interval '1 millisecond'
                WHERE collector_leases.expires_at <= clock_timestamp()
                  AND collector_leases.next_attempt_at <= clock_timestamp()
                  AND collector_leases.suspended_at IS NULL
                RETURNING fencing_token
                """).param("source", selected.id()).param("owner", owner)
                .param("ttl", ttl.toMillis()).query(Long.class).optional();
        if (token.isEmpty()) {
            return Optional.empty();
        }
        jdbc.sql("""
                UPDATE collector_runs SET status = 'abandoned', finished_at = clock_timestamp()
                WHERE source_id = :source AND status = 'running'
                """).param("source", selected.id()).update();
        var id = jdbc.sql("""
                INSERT INTO collector_runs (source_id, fencing_token, started_at, status)
                VALUES (:source, :token, clock_timestamp(), 'running') RETURNING id
                """).param("source", selected.id()).param("token", token.get()).query(UUID.class).single();
        return Optional.of(new Run(selected.id(), sourceCode, selected.hosts(), owner, token.get(), id));
    }

    @Transactional(timeout = 5)
    public Optional<Page> pending(Run run) {
        UUID pageId = lock(run).pendingPageId();
        if (pageId == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT id, cursor_out, items_processed, normalized_items
                FROM collector_pages WHERE id = :id AND status = 'pending'
                """).param("id", pageId).query((rs, row) -> new Page(rs.getObject("id", UUID.class),
                        rs.getString("cursor_out"), rs.getInt("items_processed"), rs.getString("normalized_items")))
                .optional();
    }

    public String cursor(Run run) {
        return jdbc.sql("SELECT cursor FROM collector_checkpoints WHERE source_id = :source")
                .param("source", run.sourceId()).query(String.class).optional().orElse(null);
    }

    @Transactional(timeout = 5)
    public Duration reserveRequest(Run run, Duration ttl, Duration minimumInterval) {
        Lease lease = lock(run);
        Instant now = now();
        Duration wait = Duration.between(now, lease.nextAttemptAt());
        renewLocked(run, ttl);
        if (wait.isPositive()) {
            return wait;
        }
        deferLocked(run, minimumInterval);
        return Duration.ZERO;
    }

    /** A verificação ocorre imediatamente antes de entregar o controle ao adaptador. */
    public boolean mayFetch(Run run) {
        return jdbc.sql("""
                SELECT s.allowed_hosts FROM collector_leases l JOIN sources s ON s.id = l.source_id
                JOIN collector_runs r ON r.source_id = l.source_id AND r.fencing_token = l.fencing_token
                WHERE l.source_id = :source AND l.owner_id = :owner AND l.fencing_token = :token
                  AND l.expires_at > clock_timestamp() AND s.enabled AND cardinality(s.allowed_hosts) > 0
                  AND r.id = :run AND r.status = 'running'
                """).param("source", run.sourceId()).param("owner", run.owner()).param("token", run.token())
                .param("run", run.id()).query((rs, row) -> readHosts(rs)).optional()
                .filter(run.allowedHosts()::equals).isPresent();
    }

    @Transactional(timeout = 5)
    public void defer(Run run, Duration delay) {
        lock(run);
        deferLocked(run, delay);
    }

    @Transactional(timeout = 5)
    public void renew(Run run, Duration ttl) {
        lock(run);
        renewLocked(run, ttl);
    }

    @Transactional(timeout = 5)
    public void stage(Run run, UUID pageId, int pageNumber, String cursorIn, String cursorOut, int itemCount,
                      String items) {
        if (lock(run).pendingPageId() != null) {
            throw new IllegalStateException("Página pendente do coletor ainda não foi concluída");
        }
        jdbc.sql("""
                INSERT INTO collector_pages
                    (id, run_id, page_number, cursor_in, cursor_out, fetched_at, item_count, content_digest,
                     status, normalized_items)
                VALUES (:page, :run, :number, :cursorIn, :cursorOut, clock_timestamp(), :count, :digest,
                        'pending', CAST(:items AS jsonb))
                """).param("page", pageId).param("run", run.id()).param("number", pageNumber)
                .param("cursorIn", cursorIn, Types.VARCHAR).param("cursorOut", cursorOut, Types.VARCHAR)
                .param("count", itemCount).param("digest", CollectedItem.digest(items)).param("items", items).update();
        jdbc.sql("UPDATE collector_leases SET pending_page_id = :page WHERE source_id = :source")
                .param("page", pageId).param("source", run.sourceId()).update();
        jdbc.sql("UPDATE collector_runs SET pages_fetched = pages_fetched + 1 WHERE id = :run")
                .param("run", run.id()).update();
    }

    public Optional<Mapping> mapping(Run run, CollectedItem item) {
        return jdbc.sql("""
                SELECT product_id, id FROM offers
                WHERE source_id = :source AND listing_external_id = :listing
                  AND seller_external_id = :seller AND mapping_status = 'approved'
                """).param("source", run.sourceId()).param("listing", item.listingExternalId())
                .param("seller", item.sellerExternalId()).query((rs, row) -> new Mapping(
                        rs.getObject("product_id", UUID.class), rs.getObject("id", UUID.class))).optional();
    }

    @Transactional(timeout = 5)
    public void recordItem(Run run, UUID page, int itemIndex, String listingId, ItemOutcome outcome) {
        requirePending(run, page);
        int changed = jdbc.sql("""
                UPDATE collector_pages SET items_processed = items_processed + 1
                WHERE id = :page AND items_processed = :item
                """).param("page", page).param("item", itemIndex).update();
        if (changed != 1) {
            throw new IllegalStateException("Posição inesperada na página do coletor");
        }
        if (outcome != ItemOutcome.ACCEPTED) {
            String category = outcome == ItemOutcome.PENDING_MAPPING ? "pending_mapping" : "invalid_observation";
            String errors = outcome == ItemOutcome.CONFLICT
                    ? "[{\"field\":\"idempotencyKey\",\"code\":\"idempotency_conflict\"}]" : null;
            jdbc.sql("""
                    INSERT INTO collector_item_issues (run_id, page_id, listing_external_id, category,
                                                       field_errors, created_at)
                    VALUES (:run, :page, :listing, :category, CAST(:errors AS jsonb), clock_timestamp())
                    """).param("run", run.id()).param("page", page).param("listing", listingId, Types.VARCHAR)
                    .param("category", category).param("errors", errors, Types.VARCHAR).update();
        }
        jdbc.sql("""
                UPDATE collector_runs SET items_seen = items_seen + 1,
                    items_accepted = items_accepted + :accepted,
                    items_pending_mapping = items_pending_mapping + :pending,
                    items_invalid = items_invalid + :invalid
                WHERE id = :run
                """).param("run", run.id()).param("accepted", outcome == ItemOutcome.ACCEPTED ? 1 : 0)
                .param("pending", outcome == ItemOutcome.PENDING_MAPPING ? 1 : 0)
                .param("invalid", outcome == ItemOutcome.INVALID_OBSERVATION || outcome == ItemOutcome.CONFLICT ? 1 : 0)
                .update();
    }

    @Transactional(timeout = 5)
    public void completePage(Run run, UUID page) {
        requirePending(run, page);
        int changed = jdbc.sql("""
                UPDATE collector_pages SET status = 'processed', normalized_items = NULL
                WHERE id = :page AND items_processed = item_count AND status = 'pending'
                """).param("page", page).update();
        if (changed != 1) {
            throw new IllegalStateException("Página do coletor ainda tem itens pendentes");
        }
        jdbc.sql("""
                INSERT INTO collector_checkpoints (source_id, cursor, run_id, updated_at)
                SELECT :source, cursor_out, :run, clock_timestamp() FROM collector_pages WHERE id = :page
                ON CONFLICT (source_id) DO UPDATE
                SET cursor = excluded.cursor, run_id = excluded.run_id, updated_at = excluded.updated_at
                """).param("source", run.sourceId()).param("run", run.id()).param("page", page).update();
        jdbc.sql("UPDATE collector_leases SET pending_page_id = NULL WHERE source_id = :source")
                .param("source", run.sourceId()).update();
    }

    @Transactional(timeout = 5)
    public Summary finish(Run run, Failure failure, Duration interval) {
        lock(run);
        deferLocked(run, interval);
        boolean suspended = failure == Failure.ACCESS_DENIED;
        Instant nextAttempt = jdbc.sql("""
                UPDATE collector_leases
                SET expires_at = greatest(clock_timestamp(), acquired_at + interval '1 microsecond'),
                    suspended_at = CASE WHEN :suspended THEN clock_timestamp() ELSE NULL END
                WHERE source_id = :source RETURNING next_attempt_at
                """).param("suspended", suspended).param("source", run.sourceId())
                .query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
        return jdbc.sql("""
                UPDATE collector_runs SET finished_at = clock_timestamp(), status = :status, failure_category = :failure
                WHERE id = :run RETURNING pages_fetched, items_accepted, items_pending_mapping, items_invalid
                """).param("status", suspended ? "suspended" : failure == null ? "succeeded" : "failed")
                .param("failure", failure == null ? null : failure.name().toLowerCase(Locale.ROOT), Types.VARCHAR)
                .param("run", run.id()).query((rs, row) -> new Summary(nextAttempt, rs.getInt("pages_fetched"),
                        rs.getInt("items_accepted"), rs.getInt("items_pending_mapping"), rs.getInt("items_invalid")))
                .single();
    }

    private void requirePending(Run run, UUID page) {
        if (!page.equals(lock(run).pendingPageId())) {
            throw new LeaseLost();
        }
    }

    private Lease lock(Run run) {
        var lease = jdbc.sql("""
                SELECT l.expires_at, l.next_attempt_at, l.pending_page_id
                FROM collector_leases l JOIN sources s ON s.id = l.source_id
                JOIN collector_runs r ON r.source_id = l.source_id AND r.fencing_token = l.fencing_token
                WHERE l.source_id = :source AND l.owner_id = :owner AND l.fencing_token = :token
                  AND s.enabled AND cardinality(s.allowed_hosts) > 0 AND r.id = :run AND r.status = 'running'
                FOR UPDATE OF l
                """).param("source", run.sourceId()).param("owner", run.owner()).param("token", run.token())
                .param("run", run.id()).query((rs, row) -> new Lease(
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("next_attempt_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("pending_page_id", UUID.class))).optional().orElseThrow(LeaseLost::new);
        if (!lease.expiresAt().isAfter(now())) {
            throw new LeaseLost();
        }
        return lease;
    }

    private Instant now() {
        return jdbc.sql("SELECT clock_timestamp()")
                .query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
    }

    private void renewLocked(Run run, Duration ttl) {
        jdbc.sql("""
                UPDATE collector_leases SET heartbeat_at = clock_timestamp(),
                    expires_at = greatest(expires_at, clock_timestamp() + :ttl * interval '1 millisecond')
                WHERE source_id = :source
                """).param("source", run.sourceId()).param("ttl", ttl.toMillis()).update();
    }

    private void deferLocked(Run run, Duration delay) {
        boolean indefinite = delay.compareTo(MAX_DELAY) > 0;
        jdbc.sql("""
                UPDATE collector_leases SET next_attempt_at = CASE WHEN :indefinite THEN 'infinity'::timestamptz
                    ELSE greatest(next_attempt_at, clock_timestamp() + :delay * interval '1 millisecond') END
                WHERE source_id = :source
                """).param("source", run.sourceId()).param("indefinite", indefinite)
                .param("delay", indefinite ? 0L : delay.plusNanos(999999).toMillis()).update();
    }

    private static Set<String> readHosts(ResultSet result) throws SQLException {
        String[] hosts = (String[]) result.getArray("allowed_hosts").getArray();
        return Arrays.stream(hosts).map(host -> host.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }

    static class LeaseLost extends RuntimeException {}
}
