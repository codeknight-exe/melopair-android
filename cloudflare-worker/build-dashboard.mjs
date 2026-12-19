// Generates auth-email.dashboard.js: the same module with ES module syntax stripped
// and everything wrapped in one IIFE, ready to paste into the Cloudflare dashboard's
// single-file editor.
//
// The wrapper matters: the dashboard file is usually an esbuild bundle of src/index.ts
// with hundreds of top-level names. Pasting ~400 lines of top-level `const`/`function`
// declarations next to it can throw a duplicate-declaration SyntaxError at parse time
// and break the whole Worker. A single uniquely-named global avoids that entirely.
//
// Run after editing auth-email.js:  node build-dashboard.mjs

import { readFile, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));

const source = await readFile(join(here, 'auth-email.js'), 'utf8');

const banner = `// ============================================================================
// MeloPair email auth - PASTE-READY BUILD
//
// Generated from auth-email.js by build-dashboard.mjs. Do not edit by hand.
// Wrapped in one IIFE so it cannot collide with the existing bundle's top-level
// names. It exposes exactly one global: __melopairEmailAuth
//
// HOW TO USE (Cloudflare dashboard editor):
//   1. Ctrl+Home, add ONE blank line at the very top of index.js, paste this file.
//   2. Ctrl+F "async fetch(" and make these the first two lines of that body:
//        const emailAuth = await __melopairEmailAuth(request, env);
//        if (emailAuth) return emailAuth;
//   3. Deploy.
//
// NOTE: index.js there is an esbuild bundle of src/index.ts. This edit exists only
// in the dashboard and is replaced the next time you deploy from source, so mirror
// it into src/index.ts too.
// ============================================================================

`;

const body = source
  // Drop the module's own doc block; the banner above replaces it.
  .replace(/^\/\*\*[\s\S]*?\*\/\s*/, '')
  // Strip ES module syntax that the single-file editor cannot use.
  .replace(/^export const EMAIL_AUTH_PATHS/m, 'const EMAIL_AUTH_PATHS')
  .replace(/^export async function handleEmailAuth/m, 'async function handleEmailAuth')
  .replace(/^export default \{ handleEmailAuth \};\s*$/m, '');

if (/^export\s/m.test(body)) {
  throw new Error('Unstripped ES module export remains - update build-dashboard.mjs');
}
if (!body.includes('async function handleEmailAuth')) {
  throw new Error('handleEmailAuth not found - unexpected source shape');
}

const indented = body
  .split('\n')
  .map((line) => (line.trim() ? `  ${line}` : line))
  .join('\n')
  .replace(/\s+$/, '');

const wrapped = `var __melopairEmailAuth = (function () {\n${indented}\n\n  return handleEmailAuth;\n})();\n`;

await writeFile(join(here, 'auth-email.dashboard.js'), banner + wrapped, 'utf8');
console.log('Wrote auth-email.dashboard.js');
