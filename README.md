# Guardian Flow

Parental-control platform. Current status (see `docs/AUDIT_REPORT.md` for the verified detail):

| Part | Status |
|---|---|
| Supabase backend (`supabase/migrations`, 7 files; undo script in `supabase/rollback`) | Written; 484 database checks pass on a local PostgreSQL 16 (PostgreSQL 17 is not yet verified; not yet applied to a live project) |
| Parent web dashboard (`apps/web`, Next.js) | Written; builds; not yet connected to a live Supabase project |
| Shared TypeScript logic (`packages/shared`) | Written; unit-tested |
| Parent mobile app, child mobile app | **Not started** |

## Start here
- Which file goes where (GitHub, Supabase, Cloudflare): `docs/FILE_AND_DEPLOYMENT_GUIDE.md`.
- Set up Supabase: `docs/SETUP_SUPABASE.md` (apply `supabase/apply_all.sql`, then run `supabase/verify.sql`).
- Run the dashboard locally: `cd apps/web && cp .env.example .env.local` (fill in your Supabase URL and anon key), then `npm install && npm run dev`.
- Checks: `npm run typecheck`, `npm run lint:secrets`, `npm run lint:use-server`; database tests: `supabase/tests/run.sh`.

**Never commit secrets.** The app needs only public values (Supabase URL, anon/publishable key, site URL). There is intentionally no service-role key anywhere.
