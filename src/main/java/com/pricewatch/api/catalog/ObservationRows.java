package com.pricewatch.api.catalog;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Converte as colunas de uma captura (price_snapshots) no record de domínio {@link Observation}, que revalida
 * URL, moeda, frete e datas. Usado pela oferta atual e pelo histórico.
 */
public final class ObservationRows {
    private ObservationRows() {
    }

    public static Observation observation(ResultSet row) throws SQLException {
        int price = row.getInt("price_cents");
        OptionalInt priceCents = row.wasNull() ? OptionalInt.empty() : OptionalInt.of(price);
        Observation.Shipping shipping = "quoted".equals(row.getString("shipping_status"))
                ? new Observation.Shipping.Quoted(row.getInt("shipping_amount_cents"),
                        row.getString("shipping_delivery_scope"))
                : new Observation.Shipping.Unknown();
        return new Observation(priceCents, Optional.ofNullable(row.getString("currency")), shipping,
                Observation.Availability.valueOf(row.getString("availability").toUpperCase(Locale.ROOT)),
                URI.create(row.getString("source_url")), instant(row, "observed_at"),
                Observation.TimeBasis.valueOf(row.getString("observed_at_basis").toUpperCase(Locale.ROOT)),
                instant(row, "fetched_at"));
    }

    public static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
