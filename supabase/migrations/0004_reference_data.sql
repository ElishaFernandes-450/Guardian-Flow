-- =============================================================================
-- Guardian Flow — 0004 reference data: subscription plans
-- These are product configuration, not statistics. The limits are enforced by
-- the database (children, devices, adults). PRICES ARE PLACEHOLDERS — edit the
-- rows (or add a migration) before launch. Paid plans are not purchasable until
-- a payment provider is wired up (see docs/ARCHITECTURE.md §9).
-- =============================================================================
insert into public.subscription_plans (id, name, description, price_monthly, currency, max_children, max_devices, max_adults, features, sort_order) values
  ('free',    'Free',    'Get started with one child.',               0,   'INR', 1,  2,  2, array['1 child profile','2 linked devices','Screen-time analytics','App & website rules','Schedules'], 1),
  ('family',  'Family',  'For households with several children.',     199, 'INR', 4,  8,  4, array['Up to 4 children','8 linked devices','Up to 4 guardians','Everything in Free'], 2),
  ('premium', 'Premium', 'Larger families and extended households.',  399, 'INR', 10, 20, 6, array['Up to 10 children','20 linked devices','Up to 6 guardians','Everything in Family'], 3)
on conflict (id) do nothing;
