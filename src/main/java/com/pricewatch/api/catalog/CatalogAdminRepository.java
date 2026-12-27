package com.pricewatch.api.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Escrita e leitura administrativas de categorias, variantes, lojas e anúncios. */
@Repository
class CatalogAdminRepository {
    private static final TypeReference<Map<String, String>> TEXT_MAP = new TypeReference<>() {};
    private static final String PRODUCT = """
            SELECT p.*, b.name AS brand_name FROM products p LEFT JOIN brands b ON b.id = p.brand_id
            """;
    private static final String PRODUCT_FILTER = """
             WHERE (CAST(:status AS text) IS NULL OR p.status = :status)
               AND (CAST(:gtin AS text) IS NULL OR p.gtin = :gtin)
            """;
    private static final String SELLER = """
            SELECT seller.*, source.code AS source_code
            FROM sellers seller JOIN sources source ON source.id = seller.source_id
            """;
    private static final String SELLER_FILTER = " WHERE (CAST(:source AS text) IS NULL OR source.code = :source)";
    private static final String OFFER = """
            SELECT o.*, source.code AS source_code, seller.name AS seller_name
            FROM offers o JOIN sources source ON source.id = o.source_id JOIN sellers seller ON seller.id = o.seller_id
            """;
    private static final String OFFER_FILTER = " WHERE (CAST(:status AS text) IS NULL OR o.mapping_status = :status)";

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    CatalogAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record CategoryRow(UUID id, String name, List<String> requiredAttributes) {}

    record ProductRow(UUID id, UUID categoryId, String name, String brand, String model, String gtin,
                      Map<String, String> variantAttributes, String imageUrl, String status,
                      Instant createdAt, Instant updatedAt) {
        /** Verdadeiro quando algo informado pela fonte difere da identidade cadastrada. */
        boolean contradicts(ListingEvidence evidence) {
            return evidence.contradicts(Optional.ofNullable(gtin).map(Gtin::new), Optional.ofNullable(model),
                    VariantAttributes.of(variantAttributes));
        }
    }

    record SellerRow(UUID id, UUID sourceId, String sourceCode, String externalId, String name) {}

    record OfferRow(UUID id, UUID sourceId, String sourceCode, String listingExternalId, String sellerExternalId,
                    UUID sellerId, String sellerName, UUID productId, String mappingStatus, UUID reviewedBy,
                    Instant reviewedAt, ListingEvidence evidence) {}

    Optional<CategoryRow> category(UUID id) {
        return jdbc.sql("SELECT id, name, required_attributes FROM categories WHERE id = :id")
                .param("id", id).query((row, index) -> category(row)).optional();
    }

    long countCategories() {
        return jdbc.sql("SELECT count(*) FROM categories").query(Long.class).single();
    }

    List<CategoryRow> categories(int limit, long offset) {
        return jdbc.sql("""
                SELECT id, name, required_attributes FROM categories ORDER BY name, id LIMIT :limit OFFSET :offset
                """).param("limit", limit).param("offset", offset).query((row, index) -> category(row)).list();
    }

    Optional<CategoryRow> insertCategory(String name, List<String> required, Instant now) {
        return jdbc.sql("""
                INSERT INTO categories (name, required_attributes, created_at, updated_at)
                VALUES (:name, :required, :now, :now) ON CONFLICT DO NOTHING
                RETURNING id, name, required_attributes
                """).param("name", name).param("required", required.toArray(String[]::new)).param("now", utc(now))
                .query((row, index) -> category(row)).optional();
    }

    void requireAttributes(UUID id, List<String> required, Instant now) {
        jdbc.sql("UPDATE categories SET required_attributes = :required, updated_at = :now WHERE id = :id")
                .param("required", required.toArray(String[]::new)).param("now", utc(now)).param("id", id).update();
    }

    /** Reaproveita a marca pelo nome normalizado; o nome exibido é o do primeiro cadastro. */
    UUID brand(String name, Instant now) {
        return jdbc.sql("""
                INSERT INTO brands (name, normalized_name, created_at) VALUES (:name, :normalized, :now)
                ON CONFLICT (normalized_name) DO UPDATE SET name = brands.name RETURNING id
                """).param("name", name).param("normalized", Canonical.fold(name)).param("now", utc(now))
                .query(UUID.class).single();
    }

    boolean insertProduct(UUID id, VariantIdentity identity, UUID brandId, String name, Optional<Gtin> gtin,
                          String imageUrl, String status, Instant now) {
        return jdbc.sql("""
                INSERT INTO products (id, category_id, brand_id, name, model, variant_attributes, equivalence_key,
                                      gtin, image_url, status, created_at, updated_at)
                VALUES (:id, :category, :brand, :name, :model, CAST(:attributes AS jsonb), :key, :gtin, :image,
                        :status, :now, :now)
                ON CONFLICT DO NOTHING
                """).param("id", id).param("category", identity.categoryId()).param("brand", brandId, Types.OTHER)
                .param("name", name).param("model", identity.model().orElse(null), Types.VARCHAR)
                .param("attributes", json.writeValueAsString(identity.attributes().asMap()))
                .param("key", identity.equivalenceKey()).param("gtin", gtin.map(Gtin::value).orElse(null), Types.VARCHAR)
                .param("image", imageUrl, Types.VARCHAR).param("status", status).param("now", utc(now)).update() == 1;
    }

    Optional<ProductRow> product(UUID id) {
        return jdbc.sql(PRODUCT + " WHERE p.id = :id").param("id", id)
                .query((row, index) -> product(row)).optional();
    }

    Optional<ProductRow> productByGtin(Gtin gtin) {
        return jdbc.sql(PRODUCT + " WHERE p.gtin = :gtin AND p.status <> 'retired'").param("gtin", gtin.value())
                .query((row, index) -> product(row)).optional();
    }

    long countProducts(String status, String gtin) {
        return jdbc.sql("SELECT count(*) FROM products p" + PRODUCT_FILTER).param("status", status, Types.VARCHAR)
                .param("gtin", gtin, Types.VARCHAR).query(Long.class).single();
    }

    List<ProductRow> products(String status, String gtin, int limit, long offset) {
        return jdbc.sql(PRODUCT + PRODUCT_FILTER + " ORDER BY p.name, p.id LIMIT :limit OFFSET :offset")
                .param("status", status, Types.VARCHAR).param("gtin", gtin, Types.VARCHAR)
                .param("limit", limit).param("offset", offset).query((row, index) -> product(row)).list();
    }

    /** Só apresentação e publicação mudam. A identidade da variante é fixa para o histórico não trocar de dono. */
    boolean updateProduct(UUID id, String name, String imageUrl, String status, Instant now) {
        return jdbc.sql("""
                UPDATE products SET name = coalesce(:name, name), image_url = coalesce(:image, image_url),
                    status = coalesce(:status, status), updated_at = :now
                WHERE id = :id
                """).param("name", name, Types.VARCHAR).param("image", imageUrl, Types.VARCHAR)
                .param("status", status, Types.VARCHAR).param("now", utc(now)).param("id", id).update() == 1;
    }

    Optional<UUID> source(String code) {
        return jdbc.sql("SELECT id FROM sources WHERE code = :code").param("code", code).query(UUID.class).optional();
    }

    Optional<UUID> insertSeller(UUID sourceId, String externalId, String name, Instant now) {
        return jdbc.sql("""
                INSERT INTO sellers (source_id, external_id, name, created_at, updated_at)
                VALUES (:source, :external, :name, :now, :now)
                ON CONFLICT (source_id, external_id) WHERE external_id IS NOT NULL DO NOTHING RETURNING id
                """).param("source", sourceId).param("external", externalId, Types.VARCHAR).param("name", name)
                .param("now", utc(now)).query(UUID.class).optional();
    }

    Optional<SellerRow> seller(UUID id) {
        return jdbc.sql(SELLER + " WHERE seller.id = :id").param("id", id)
                .query((row, index) -> seller(row)).optional();
    }

    Optional<UUID> sellerByExternalId(UUID sourceId, String externalId) {
        return jdbc.sql("SELECT id FROM sellers WHERE source_id = :source AND external_id = :external")
                .param("source", sourceId).param("external", externalId).query(UUID.class).optional();
    }

    long countSellers(String source) {
        return jdbc.sql("SELECT count(*) FROM sellers seller JOIN sources source ON source.id = seller.source_id"
                + SELLER_FILTER).param("source", source, Types.VARCHAR).query(Long.class).single();
    }

    List<SellerRow> sellers(String source, int limit, long offset) {
        return jdbc.sql(SELLER + SELLER_FILTER + " ORDER BY seller.name, seller.id LIMIT :limit OFFSET :offset")
                .param("source", source, Types.VARCHAR).param("limit", limit).param("offset", offset)
                .query((row, index) -> seller(row)).list();
    }

    boolean renameSeller(UUID id, String name, Instant now) {
        return jdbc.sql("UPDATE sellers SET name = :name, updated_at = :now WHERE id = :id")
                .param("name", name).param("now", utc(now)).param("id", id).update() == 1;
    }

    /** Loja sem identificador na fonte pertence a um único anúncio. O bloqueio evita dois cadastros simultâneos. */
    boolean sellerAlreadyHasListing(UUID sellerId) {
        jdbc.sql("SELECT id FROM sellers WHERE id = :id FOR UPDATE").param("id", sellerId).query(UUID.class).optional();
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM offers WHERE seller_id = :id)")
                .param("id", sellerId).query(Boolean.class).single();
    }

    boolean offerExists(UUID sourceId, String listing, String sellerExternalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM offers WHERE source_id = :source AND listing_external_id = :listing
                    AND seller_external_id = :seller)
                """).param("source", sourceId).param("listing", listing).param("seller", sellerExternalId)
                .query(Boolean.class).single();
    }

    Optional<UUID> insertPendingOffer(UUID sourceId, String listing, String sellerExternalId, UUID sellerId,
                                      ListingEvidence evidence, Instant now) {
        return jdbc.sql("""
                INSERT INTO offers (source_id, listing_external_id, seller_external_id, seller_id, mapping_status,
                                    listing_gtin, listing_model, listing_attributes, created_at, updated_at)
                VALUES (:source, :listing, :sellerExternal, :seller, 'pending_review', :gtin, :model,
                        CAST(:attributes AS jsonb), :now, :now)
                ON CONFLICT (source_id, listing_external_id, seller_external_id) DO NOTHING RETURNING id
                """).param("source", sourceId).param("listing", listing).param("sellerExternal", sellerExternalId)
                .param("seller", sellerId).param("gtin", evidence.gtin().map(Gtin::value).orElse(null), Types.VARCHAR)
                .param("model", evidence.model().orElse(null), Types.VARCHAR)
                .param("attributes", json.writeValueAsString(evidence.attributes().asMap())).param("now", utc(now))
                .query(UUID.class).optional();
    }

    Optional<OfferRow> offer(UUID id) {
        return jdbc.sql(OFFER + " WHERE o.id = :id").param("id", id).query((row, index) -> offer(row)).optional();
    }

    long countOffers(String status) {
        return jdbc.sql("SELECT count(*) FROM offers o" + OFFER_FILTER).param("status", status, Types.VARCHAR)
                .query(Long.class).single();
    }

    List<OfferRow> offers(String status, int limit, long offset) {
        return jdbc.sql(OFFER + OFFER_FILTER + " ORDER BY o.created_at, o.id LIMIT :limit OFFSET :offset")
                .param("status", status, Types.VARCHAR).param("limit", limit).param("offset", offset)
                .query((row, index) -> offer(row)).list();
    }

    /** Mesma ordem da captura (variante antes da oferta); com duas variantes, por ID, para não haver impasse. */
    void lockProducts(List<UUID> ids) {
        jdbc.sql("SELECT id FROM products WHERE id IN (:ids) ORDER BY id FOR UPDATE").param("ids", ids)
                .query(UUID.class).list();
    }

    /** Bloqueia todas as linhas do mesmo anúncio, com e sem vendedor identificado. */
    void lockListing(UUID sourceId, String listing) {
        jdbc.sql("""
                SELECT id FROM offers WHERE source_id = :source AND listing_external_id = :listing ORDER BY id FOR UPDATE
                """).param("source", sourceId).param("listing", listing).query(UUID.class).list();
    }

    /** O mesmo anúncio com e sem vendedor identificado não pode valer como duas ofertas. */
    boolean approvedUnderOtherSellerIdentity(OfferRow offer) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM offers WHERE source_id = :source AND listing_external_id = :listing
                    AND id <> :id AND mapping_status = 'approved' AND (seller_external_id = '') <> :anonymous)
                """).param("source", offer.sourceId()).param("listing", offer.listingExternalId())
                .param("id", offer.id()).param("anonymous", offer.sellerExternalId().isEmpty())
                .query(Boolean.class).single();
    }

    void updateMapping(UUID offerId, String status, UUID productId, UUID adminId, Instant now) {
        jdbc.sql("""
                UPDATE offers SET mapping_status = :status, product_id = :product, mapping_reviewed_by = :admin,
                    mapping_reviewed_at = :now, updated_at = :now
                WHERE id = :id
                """).param("status", status).param("product", productId, Types.OTHER).param("admin", adminId)
                .param("now", utc(now)).param("id", offerId).update();
    }

    void recordEvent(UUID offerId, String from, String to, UUID fromProduct, UUID toProduct, UUID actor, String reason,
                     Instant now) {
        jdbc.sql("""
                INSERT INTO offer_mapping_events (offer_id, from_status, to_status, from_product_id, to_product_id,
                                                  actor_user_id, reason, created_at)
                VALUES (:offer, :from, :to, :fromProduct, :toProduct, :actor, :reason, :now)
                """).param("offer", offerId).param("from", from, Types.VARCHAR).param("to", to)
                .param("fromProduct", fromProduct, Types.OTHER).param("toProduct", toProduct, Types.OTHER)
                .param("actor", actor, Types.OTHER).param("reason", reason).param("now", utc(now)).update();
    }

    private static CategoryRow category(ResultSet row) throws SQLException {
        return new CategoryRow(row.getObject("id", UUID.class), row.getString("name"),
                List.of((String[]) row.getArray("required_attributes").getArray()));
    }

    private ProductRow product(ResultSet row) throws SQLException {
        return new ProductRow(row.getObject("id", UUID.class), row.getObject("category_id", UUID.class),
                row.getString("name"), row.getString("brand_name"), row.getString("model"), row.getString("gtin"),
                json.readValue(row.getString("variant_attributes"), TEXT_MAP), row.getString("image_url"),
                row.getString("status"), ObservationRows.instant(row, "created_at"),
                ObservationRows.instant(row, "updated_at"));
    }

    private static SellerRow seller(ResultSet row) throws SQLException {
        return new SellerRow(row.getObject("id", UUID.class), row.getObject("source_id", UUID.class),
                row.getString("source_code"), row.getString("external_id"), row.getString("name"));
    }

    private OfferRow offer(ResultSet row) throws SQLException {
        var evidence = ListingEvidence.lenient(row.getString("listing_gtin"), row.getString("listing_model"),
                json.readValue(row.getString("listing_attributes"), TEXT_MAP));
        return new OfferRow(row.getObject("id", UUID.class), row.getObject("source_id", UUID.class),
                row.getString("source_code"), row.getString("listing_external_id"), row.getString("seller_external_id"),
                row.getObject("seller_id", UUID.class), row.getString("seller_name"),
                row.getObject("product_id", UUID.class), row.getString("mapping_status"),
                row.getObject("mapping_reviewed_by", UUID.class), row.getObject("mapping_reviewed_at") == null
                        ? null : ObservationRows.instant(row, "mapping_reviewed_at"), evidence);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
