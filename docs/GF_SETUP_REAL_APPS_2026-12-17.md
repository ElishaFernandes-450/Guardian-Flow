# Guardian Flow: set up the real apps (phone-friendly steps)

Both apps are now real. They need a free Supabase project to talk to. Do these steps once.

## Step 1. Make the free Supabase project
1. Open https://supabase.com and sign in (free plan).
2. Tap New project. Pick any name (for example guardian-flow). Save the database password in your password manager. Do not paste it in chat.
3. Wait until the project says it is ready.

## Step 2. Switch on two sign-in options
In the project: Authentication, then Sign In / Providers.
- Email: ON. Keep "Confirm email" ON (parents must confirm their email).
- Anonymous sign-ins: ON (the child's phone needs this).

## Step 3. Add the database tables
In the project: SQL Editor. Run the files from the repo folder supabase/migrations in order: 0001 to 0007, then 0010. Do NOT run 0009 (blocked). 0008 and 0009 are not in the repo.
This changes a live database, so do it only when you are ready.

## Step 4. Give the two public values to GitHub
In the project: Project Settings, API. Copy the Project URL and the anon public key. The anon key is meant to be public. Never copy the service_role key anywhere.
In the repo on GitHub: Settings, Secrets and variables, Actions, tab Variables, New repository variable. Add:
- SUPABASE_URL = the Project URL
- SUPABASE_ANON_KEY = the anon public key

## Step 5. Build again
GitHub, Actions, "Guardian Flow Android apps", Run workflow. When it is green, download the artifacts gf-kids-apk and gf-parent-apk.
Uninstall the old apps first (debug builds are signed differently each time).

## Step 6. Try it
1. Parent phone: Create account, confirm the email, make your family, add a child. A QR code and a 10-character code appear.
2. Child phone: open Guardian Flow Kids, scan the QR (or type the code). A 6-digit number appears.
3. Parent phone: type that 6-digit number. Then on the child phone tap "Yes, link this phone".
4. Child phone: switch on the permissions it asks for. After about 15 minutes (or tap "Report now") the parent sees usage.
