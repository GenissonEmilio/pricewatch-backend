package com.pricewatch.api.push;

import com.pricewatch.api.push.PushOutbox.Claim;
import com.pricewatch.api.push.PushOutbox.State;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;

class PushDispatcher {
    private static final int BATCH_SIZE = 10;
    private static final Duration FIRST_RECEIPT_DELAY = Duration.ofMinutes(15);

    private final PushOutbox outbox;
    private final ExpoPushGateway expo;
    private final Clock clock;

    PushDispatcher(PushOutbox outbox, ExpoPushGateway expo, Clock clock) {
        this.outbox = outbox;
        this.expo = expo;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${pricewatch.push.poll-delay-ms:5000}")
    public void dispatch() {
        for (int processed = 0; processed < BATCH_SIZE && !Thread.currentThread().isInterrupted(); processed++) {
            var claim = outbox.claim(clock.instant());
            if (claim.isEmpty()) {
                return;
            }
            dispatch(claim.get());
        }
    }

    private void dispatch(Claim claim) {
        var target = outbox.target(claim);
        if (target.isEmpty()) {
            outbox.finish(claim, State.cancelled, clock.instant(), claim.ticketId());
            return;
        }
        if (!claim.canAttempt()) {
            outbox.finish(claim, State.failed, clock.instant(), claim.ticketId());
            return;
        }
        var result = claim.ticketId() == null ? expo.send(target.get()) : expo.receipt(claim.ticketId());
        Instant now = clock.instant();
        switch (result.status()) {
            case ACCEPTED -> outbox.finish(claim, State.accepted, now.plus(FIRST_RECEIPT_DELAY), result.ticketId());
            case HANDED_OFF -> outbox.finish(claim, State.handed_off, now, claim.ticketId());
            case UNREGISTERED -> outbox.invalidateDevice(claim, now);
            case REJECTED -> outbox.finish(claim, State.failed, now, claim.ticketId());
            case RETRY -> retry(claim, now, claim.ticketId());
            case RESEND -> retry(claim, now, null);
        }
    }

    private void retry(Claim claim, Instant now, String ticketId) {
        boolean sending = ticketId == null;
        int attempts = sending ? claim.sendAttempts() : claim.receiptAttempts();
        int limit = sending ? PushOutbox.MAX_SEND_ATTEMPTS : PushOutbox.MAX_RECEIPT_ATTEMPTS;
        if (attempts >= limit) {
            outbox.finish(claim, State.failed, now, claim.ticketId());
            return;
        }
        long initialDelaySeconds = sending ? 15 : 300;
        Instant next = now.plusSeconds(initialDelaySeconds * (1L << (attempts - 1)));
        outbox.finish(claim, sending ? State.pending : State.accepted, next, ticketId);
    }
}
