// Fails the build if anything that looks like a service-role key or private credential
// is referenced by application code or public environment variables.
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const bad = [/service_role/i, /SERVICE_ROLE/, /SUPABASE_SERVICE/, /sb_secret_/, /eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}/];
const skip = new Set(['node_modules', '.next', 'scripts']);
const hits = [];
(function walk(dir) {
  for (const name of readdirSync(dir)) {
    if (skip.has(name)) continue;
    const p = join(dir, name);
    if (statSync(p).isDirectory()) { walk(p); continue; }
    if (!/\.(ts|tsx|js|mjs|json|env.*|md)$/.test(name) && !name.startsWith('.env')) continue;
    if (name === '.env.example') continue;
    const text = readFileSync(p, 'utf8');
    for (const re of bad) if (re.test(text)) hits.push(`${p.replace(root, '')}  matches ${re}`);
  }
})(root);
if (hits.length) { console.error('Possible secret in client-reachable code:\n' + hits.join('\n')); process.exit(1); }
console.log('check-no-secrets: OK');
