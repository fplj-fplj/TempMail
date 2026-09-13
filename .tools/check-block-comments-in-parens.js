#!/usr/bin/env node
/**
 * Finds block comments placed where Kotlin's parser does not accept them.
 *
 * `/** ... *\/` and `/* ... *\/` are accepted almost everywhere, but NOT inside a
 * parenthesised list such as a constructor parameter list:
 *
 *   data class Auth(
 *       val sitePassword: String = "",
 *       /** doc *\/                       <-- "Expecting comma or ')'"
 *       val adminPassword: String = "",
 *   )
 *
 * That single parse error is extremely noisy: because the declaration never
 * finishes parsing, the class is never created, and every use site reports
 * "Cannot find a parameter with this name" / "No value passed for parameter" /
 * "Unresolved reference" — one real mistake produced ~270 reported errors.
 *
 * Move such documentation above the declaration, or use `//` inside the list,
 * since line comments ARE accepted between parameters.
 *
 * Usage:  node .tools/check-block-comments-in-parens.js
 */

'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'app', 'src');

function collectKt(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) collectKt(p, acc);
    else if (e.name.endsWith('.kt')) acc.push(p);
  }
  return acc;
}

/** Blanks out string and char literals plus line comments so they cannot confuse depth tracking. */
function sanitizeLine(text) {
  const out = [];
  let i = 0;
  let state = 'code';
  while (i < text.length) {
    const c = text[i];
    if (state === 'code') {
      if (c === '/' && text[i + 1] === '/') break; // rest is a line comment
      if (c === '"') { state = 'string'; out.push(' '); i++; continue; }
      if (c === "'") {
        const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
        if (m) { out.push(' ', ' '.repeat(m[0].length - 1)); i += m[0].length; continue; }
        out.push(' '); i++; continue;
      }
      out.push(c); i++; continue;
    }
    if (state === 'string') {
      if (c === '\\') { out.push(' ', ' '); i += 2; continue; }
      if (c === '"') { state = 'code'; out.push(' '); i++; continue; }
      out.push(' '); i++; continue;
    }
    i++;
  }
  return out.join('');
}

let problems = 0;
for (const file of collectKt(SRC).sort()) {
  const lines = fs.readFileSync(file, 'utf8').split('\n');
  let parenDepth = 0;
  let inBlock = false;

  lines.forEach((raw, idx) => {
    const line = sanitizeLine(raw);
    for (let i = 0; i < line.length; i++) {
      const c = line[i];
      const n = line[i + 1];
      if (inBlock) {
        if (c === '*' && n === '/') { inBlock = false; i++; }
        continue;
      }
      if (c === '/' && n === '*') {
        if (parenDepth > 0) {
          problems++;
          console.log(
            `${path.relative(ROOT, file).replace(/\\/g, '/')}:${idx + 1}  ` +
              `block comment inside parentheses (depth ${parenDepth}) — ` +
              `Kotlin rejects this: ${raw.trim().slice(0, 90)}`,
          );
        }
        inBlock = true;
        i++;
        continue;
      }
      if (c === '(') parenDepth++;
      else if (c === ')') parenDepth--;
    }
  });
}

console.log(`\nblock comments inside parentheses: ${problems}`);
process.exit(problems === 0 ? 0 : 1);
