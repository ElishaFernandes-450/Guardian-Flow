// Fails if a "use server" file exports anything but async functions or types.
// `next build` does NOT catch this; the server rejects the whole file at request time.
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
const bad = [];
(function walk(dir) {
  for (const f of readdirSync(dir)) {
    const p = join(dir, f);
    if (statSync(p).isDirectory()) { walk(p); continue; }
    if (!/\.(ts|tsx)$/.test(f)) continue;
    const src = readFileSync(p, 'utf8');
    if (!/^\s*['"]use server['"]/.test(src)) continue;
    src.split('\n').forEach((line, i) => {
      if (/^export\s+(const|let|var|class|enum|default|\*|\{)/.test(line)) bad.push(`${p}:${i + 1}: ${line.trim().slice(0, 80)}`);
      if (/^export\s+function\s/.test(line)) bad.push(`${p}:${i + 1}: non-async function export`);
    });
  }
})('src');
if (bad.length) { console.error('check-use-server: FAILED\n' + bad.join('\n')); process.exit(1); }
console.log('check-use-server: OK');
