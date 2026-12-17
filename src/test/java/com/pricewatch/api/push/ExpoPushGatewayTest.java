package com.pricewatch.api.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.push.ExpoPushGateway.Status;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ExpoPushGatewayTest {
    private final ExpoPushGateway expo = new ExpoPushGateway(null, JsonMapper.builder().build(), "");

    @Test
    void readsTicketAndReceiptSeparately() {
        var ticket = expo.parse(200, """
                {"data":{"status":"ok","id":"ticket-ficticio"}}
                """, null);
        assertThat(ticket.status()).isEqualTo(Status.ACCEPTED);
        assertThat(ticket.ticketId()).isEqualTo("ticket-ficticio");
        assertThat(expo.parse(200, """
                {"data":{"ticket-ficticio":{"status":"ok"}}}
                """, ticket.ticketId()).status()).isEqualTo(Status.HANDED_OFF);
        assertThat(expo.parse(200, """
                {"data":{"ticket-ficticio":{"status":"error","details":{"error":"DeviceNotRegistered"}}}}
                """, ticket.ticketId()).status()).isEqualTo(Status.UNREGISTERED);
        assertThat(expo.parse(200, """
                {"data":[{"status":"error","details":{"error":"DeviceNotRegistered"}}]}
                """, null).status()).isEqualTo(Status.UNREGISTERED);
    }

    @Test
    void classifiesTransientFailuresAndMissingReceipts() {
        assertThat(expo.parse(429, "", null).status()).isEqualTo(Status.RETRY);
        assertThat(expo.parse(503, "", null).status()).isEqualTo(Status.RETRY);
        assertThat(expo.parse(200, "{\"data\":{}}", "ticket-ficticio").status()).isEqualTo(Status.RETRY);
        assertThat(expo.parse(200, """
                {"data":{"ticket-ficticio":{"status":"error","details":{"error":"MessageRateExceeded"}}}}
                """, "ticket-ficticio").status()).isEqualTo(Status.RESEND);
        assertThat(expo.parse(400, "", null).status()).isEqualTo(Status.REJECTED);
    }
}
