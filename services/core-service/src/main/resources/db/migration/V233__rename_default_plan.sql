-- Align the seeded default plan display name with Vietnamese product copy ("gói Thường")
-- without overwriting a custom name already configured by a Super Admin.
UPDATE service_plans
SET name = 'Thường'
WHERE id = '00000000-0000-0000-0000-000000000001'
  AND code = 'DEFAULT'
  AND is_default = TRUE
  AND name = 'Default plan';
