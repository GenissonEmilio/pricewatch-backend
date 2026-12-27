-- BE-029: atributos obrigatórios por categoria e evidência do anúncio para a revisão do mapeamento.
ALTER TABLE categories
    ADD COLUMN required_attributes text[] NOT NULL DEFAULT '{}';

-- O que a fonte informou sobre o anúncio. Serve só para a revisão: nunca aprova um vínculo sozinho.
ALTER TABLE offers
    ADD COLUMN listing_gtin char(14) CHECK (listing_gtin ~ '^[0-9]{14}$'),
    ADD COLUMN listing_model varchar(160),
    ADD COLUMN listing_attributes jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(listing_attributes) = 'object');

CREATE INDEX offers_pending_review_idx ON offers (created_at, id) WHERE mapping_status = 'pending_review';
