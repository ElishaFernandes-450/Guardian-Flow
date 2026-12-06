# Guardian Flow — file-by-file guide: GitHub, Supabase, Cloudflare

Written from the actual project tree (commit `8fbecf0` plus the uncommitted 0007 work). Nothing in this guide has been pushed, applied or deployed. Each step below needs its own approval before it is done.

## 1. The three places and what each one does

| Place | What it holds | How files get there |
|---|---|---|
| **GitHub** (`ElishaFernandes-450/Guardian-Flow`) | The whole source project: code, migrations, tests, docs. It is the single source of truth. | A push. Nothing is uploaded until a push is approved and done. |
| **Supabase** | Only the database: the SQL migrations are run inside Supabase. Supabase never needs the website code or the docs. | **Not automatic.** Connecting Supabase to GitHub does not upload files and does not apply migrations. You run the SQL yourself in the SQL Editor (or a CLI command), each time. |
| **Cloudflare** (Worker `guardianflow`) | The website (`apps/web`) built into a Worker. It needs the source from GitHub and three public settings. | A Cloudflare build from the GitHub repo, or a manual deploy. Connecting the repo to Cloudflare builds the site on each push, but it never touches Supabase. |

## 2. Every file and folder, with its purpose and destination

Legend: **G** = goes to GitHub · **S** = used by Supabase · **C** = used by the Cloudflare build · **Ref** = documentation only.

### Root
| Path | Purpose | G | S | C |
|---|---|---|---|---|
| `README.md` | Project status and start-here links | yes | no | no |
| `.gitignore` | Stops secrets, `node_modules`, build output, `.env*`, keys, APKs and ZIP files from being committed | yes | no | no |
| `docs/` | See below (Ref) | yes | no | no |

### `supabase/` — the database
| Path | Purpose | G | S |
|---|---|---|---|
| `supabase/migrations/0001_schema.sql` … `0006_device_connection.sql` | The six original migrations, in order. Tables, security rules, server functions, plans, device connection | yes | **run in order** |
| `supabase/migrations/0007_restriction_fixes.sql` | New: command expiry, usage guards, new-app approval, protected apps, first app-list handshake, version fixes | yes | **run after 0006** |
| `supabase/apply_all.sql` | Generated: migrations 0001–0007 joined into one paste for a **brand-new** project. Rebuild with `supabase/build-apply-all.sh`. Never edit by hand | yes | **fresh project only** |
| `supabase/build-apply-all.sh` | Script that regenerates `apply_all.sql` | yes | no (a helper, not run in Supabase) |
| `supabase/verify.sql` | Read-only safety check, 16 rows, all must be `ok = true` | yes | **run after the migrations** |
| `supabase/rollback/0007_rollback.sql` | Undo script for 0007 only. Not a migration, not included in `apply_all.sql`. Loses data that only 0007 stored. Back up first | yes | only if you ever need to undo 0007 |
| `supabase/tests/00_supabase_stub.sql` | Test helper that **imitates** Supabase on a local test database. It creates roles and schemas. **Never run it on your real Supabase project.** | yes | **NO — never** |
| `supabase/tests/01_security_tests.sql`, `02_device_connection_tests.sql`, `03_web_write_paths.sql`, `04_restriction_tests.sql` | The four test suites (474 checks; the two-session race test adds 10 more). They run on a local PostgreSQL copy, not on Supabase | yes | **NO — never** |
| `supabase/tests/run.sh`, `supabase/tests/05_concurrency_race.sh` | Builds a scratch database, runs the four suites, then a two-session race test (3 more checks) | yes | no |

Supabase configuration: there is **no `supabase/config.toml`** in the project, so the Supabase CLI and Supabase's GitHub integration are not set up. The SQL Editor is the supported path.

### `apps/web/` — the dashboard (Cloudflare builds this)
| Path | Purpose | G | C |
|---|---|---|---|
| `apps/web/package.json`, `package-lock.json` | Dependencies and scripts (`dev`, `build`, `typecheck`, `lint:secrets`, `lint:use-server`) | yes | yes |
| `apps/web/next.config.ts`, `tsconfig.json`, `postcss.config.mjs`, `tailwind.config.ts` | Next.js, TypeScript and styling settings. `next.config.ts` also sets security headers and lets the app import `packages/shared` | yes | yes |
| `apps/web/src/` | All pages, actions, components and libraries | yes | yes |
| `apps/web/scripts/check-no-secrets.mjs`, `check-use-server.mjs` | Safety checks run with `npm run lint:secrets` and `lint:use-server` | yes | optional |
| `apps/web/.env.example` | Template listing the 3 public variable names, with placeholders only | yes | reference |
| `apps/web/.gitignore` | Ignores `.env`, `.next`, `node_modules` for this folder | yes | no |
| `apps/web/.env.local` (you create it locally; **never** exists in Git) | Your real values for local runs | **never** | no |
| `apps/web/node_modules/`, `.next/`, `next-env.d.ts`, `tsconfig.tsbuildinfo` | Generated on a computer or by the build | **never** (ignored) | built by Cloudflare |

### `packages/shared/` — shared logic
| Path | Purpose | G | C |
|---|---|---|---|
| `packages/shared/src/device-connection.ts` | Shared device-status logic used by the dashboard and later the apps | yes | yes (imported by `apps/web`) |
| `packages/shared/test/device-connection.test.ts`, `package.json` | Its unit tests (6 pass) | yes | no |

Because `apps/web` imports `packages/shared`, a Cloudflare build must check out the **whole repository**, not only `apps/web`.

### `docs/` — reference only (commit to GitHub, never deploy)
| Path | Purpose |
|---|---|
| `docs/ARCHITECTURE.md` | How the system fits together, including the new restriction rules (section 5a) |
| `docs/AUDIT_REPORT.md` | Earlier verified audit of the project |
| `docs/FIREBASE_MIGRATION_PLAN.md` | Plan for moving off Firebase |
| `docs/SETUP_SUPABASE.md` | Step-by-step Supabase setup |
| `docs/FILE_AND_DEPLOYMENT_GUIDE.md` | This file |

## 3. What is NOT in the project and what that means

- **Cloudflare deployment files do not exist yet.** There is no `wrangler.jsonc`, no `open-next.config.ts` and no Cloudflare build script, and `@opennextjs/cloudflare` is not a dependency. The Worker `guardianflow` therefore cannot be built from this repo today. Adding these is the pending Stage 3 step and needs its own approval.
- **No Android or parent-mobile code exists.** No `android/` folder, no APK workflow.
- **No Supabase `config.toml`** (see above).

## 4. The two ZIP files

Inspected by unpacking both into a scratch folder (the originals are untouched).

| | `guardian-flow.zip` (277 KB) | `guardian-flow-repo.zip` (587 KB) |
|---|---|---|
| Contents | The project files only, 114 files | The same files **plus** `README.md`, `.gitignore` and the hidden `.git` history (single commit `8fbecf0`) |
| Source files | Identical to the repo ZIP (a file-by-file comparison found no difference) | Identical to the other ZIP |
| Extras | Also holds two generated files (`next-env.d.ts`, `tsconfig.tsbuildinfo`) that Git ignores | None |

So they are **duplicates of the same snapshot**, not different versions. The repo ZIP is the more complete one because it carries the Git history. **Both ZIPs are now out of date**: they were made before migration 0007, its tests, the rollback script, the web changes and the doc updates. Do not upload either ZIP to GitHub, Supabase or Cloudflare. The current project folder in this workspace is the newer version.

## 5. Secrets check

Scanned every tracked file for service-role keys, secret keys, JWT-shaped tokens, private keys, and password or API-key assignments:

- **No real secret was found.** Matches were only the safety checker's own patterns, documentation warnings, and the test stub's role name `service_role`.
- `apps/web/.env.example` holds placeholders only.
- No `.env`, `.env.local`, key or certificate file is tracked. `.gitignore` blocks them, and now also `*.zip`.
- The app uses only three **public** values: `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` (or the publishable key), `NEXT_PUBLIC_SITE_URL`. There is deliberately no service-role key anywhere.
- Never put these in GitHub, in a chat or in a document: the Supabase **database password**, the **service_role** key, any **secret** key (`sb_secret_…`), a Cloudflare API token, or an Android signing keystore.

## 6. Exact order (each step needs your separate approval)

1. **GitHub.** Restore GitHub access for the account (already described to you), then approve one push of the local commit(s) to `main`. Check on github.com that `supabase/migrations/0007_restriction_fixes.sql` is present and no `.env` files are.
2. **Supabase.** Create the project, save the database password in a password manager, enable `pg_cron`, then run `supabase/apply_all.sql` **once** in the SQL Editor, then `supabase/verify.sql` (16 rows, all true), then the Auth settings in `docs/SETUP_SUPABASE.md`. If 0001–0006 were ever applied, run only `0007_restriction_fixes.sql`.
3. **Cloudflare.** Only after the missing deployment files are added and approved: connect the repo, set the three public variables, build, then add the site address to Supabase's allowed URLs.
4. **Test the live site**, then the Android child app much later.

On a phone: open each file on github.com, tap the **Raw** button, long-press to select all, copy, paste into the Supabase SQL Editor and tap **Run**. Do not run a script twice if it errors; send the exact error text instead.
