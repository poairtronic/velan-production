-- Part L.1: Backfill main_product_name into sc_products for DRAFT_INTAKE Size Cards with no pieces
INSERT INTO products (id, name, active, created_at, updated_at)
SELECT gen_random_uuid(), btrim(sc.main_product_name), TRUE, now(), now()
FROM size_cards sc
WHERE sc.status = 'DRAFT_INTAKE'
  AND sc.main_product_name IS NOT NULL
  AND btrim(sc.main_product_name) <> ''
  AND NOT EXISTS (SELECT 1 FROM pieces pc WHERE pc.sc_id = sc.id)
  AND NOT EXISTS (
    SELECT 1 FROM products p
    WHERE lower(btrim(p.name)) = lower(btrim(sc.main_product_name))
  )
ON CONFLICT DO NOTHING;

INSERT INTO sc_products (id, sc_id, product_id, quantity, version, created_at, updated_at)
SELECT gen_random_uuid(), sc.id, p.id, GREATEST(1, COALESCE(sc.target_qty, 1)), 0, now(), now()
FROM size_cards sc
JOIN products p ON lower(btrim(p.name)) = lower(btrim(sc.main_product_name))
WHERE sc.status = 'DRAFT_INTAKE'
  AND sc.main_product_name IS NOT NULL
  AND btrim(sc.main_product_name) <> ''
  AND NOT EXISTS (SELECT 1 FROM pieces pc WHERE pc.sc_id = sc.id)
  AND NOT EXISTS (
    SELECT 1
    FROM sc_products sp
    JOIN products ep ON ep.id = sp.product_id
    WHERE sp.sc_id = sc.id
      AND lower(btrim(ep.name)) = lower(btrim(sc.main_product_name))
  );
