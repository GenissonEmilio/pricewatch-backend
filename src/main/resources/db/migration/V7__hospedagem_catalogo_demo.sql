UPDATE sources
SET allowed_hosts = CASE
        WHEN 'genissonemilio.github.io' = ANY (allowed_hosts)
            THEN array_remove(allowed_hosts, 'pricewatch-catalogo-demo.officegenisson.chatgpt.site')
        ELSE array_replace(allowed_hosts, 'pricewatch-catalogo-demo.officegenisson.chatgpt.site',
                           'genissonemilio.github.io')
    END,
    updated_at = now()
WHERE code = 'catalogo-demo'
  AND 'pricewatch-catalogo-demo.officegenisson.chatgpt.site' = ANY (allowed_hosts);
