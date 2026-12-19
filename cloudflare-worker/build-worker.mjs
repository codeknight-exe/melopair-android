// Regenerates index.js = email-auth module + the Worker bundle in index.base.js.
import { readFileSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';

execFileSync(process.execPath, ['build-dashboard.mjs'], { stdio: 'inherit' });
const mod = readFileSync('auth-email.dashboard.js', 'utf8').replace(/\s*$/, '\n');
const base = readFileSync('index.base.js', 'utf8');
writeFileSync('index.js', `${mod}\n${base}`);
console.log('Wrote index.js');
