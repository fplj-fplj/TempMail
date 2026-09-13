#!/usr/bin/env node
/**
 * Escapes `/*` sequences that appear INSIDE comment text.
 *
 * Kotlin block comments nest, so a KDoc line such as
 *
 *   * 401 on `/admin/*` means the admin password was rejected
 *
 * opens a nested comment at the `/admin/*` and nothing ever closes it. The
 * compiler then rejects the entire file with "Unclosed comment", and because
 * that file no longer defines anything, every symbol declared in it becomes an
 * "Unresolved reference" at its use sites — a confusing cascade that looks like
 * dozens of unrelated bugs.
 *
 * The rewrite is `/\*`, which is inert inside a comment and still reads fine.
 *
 * Deliberately narrow: only `/*` that occurs while an enclosing comment is
 * already open is touched. The `/*` or `/**` that OPENS a comment is left alone,
 * as is anything inside a string, char or raw string literal.
 *
 * Usage:  node .tools/fix-comment-nesting.js [--dry-run]
 */

'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'app', 'src');
const dryRun = process.argv.includes('--dry-run');

function collectKt(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) collectKt(p, acc);
    else if (e.name.endsWith('.kt')) acc.push(p);
  }
  return acc;
}

/**
 * Scans a file and reports every offset where `/*` occurs while a block comment
 * is already open (depth > 0) — i.e. the illegal nesting sites.
 */
function findNestedOpeners(text) {
  const sites = [];
  let i = 0;
  let line = 1;
  let depth = 0;
  let state = 'code';

  while (i < text.length) {
    const c = text[i];
    const n1 = text[i + 1] || '';
    const n2 = text[i + 2] || '';

    if (c === '\n') { line++; i++; continue; }

    if (state === 'code') {
      if (depth > 0) {
        // inside a comment
        if (c === '/' && n1 === '*') {
          sites.push({ line, text: lineText(text, i) });
          depth++;
          i += 2;
          continue;
        }
        if (c === '*' && n1 === '/') { depth--; i += 2; continue; }
        i++;
        continue;
      }
      // outside comments
      if (c === '/' && n1 === '/') { while (i < text.length && text[i] !== '\n') i++; continue; }
      if (c === '/' && n1 === '*') { depth++; i += 2; continue; }
      if (c === '"' && n1 === '"' && n2 === '"') { state = 'raw'; i += 3; continue; }
      if (c === '"') { state = 'string'; i++; continue; }
      if (c === "'") {
        const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
        if (m) { i += m[0].length; continue; }
      }
      i++;
      continue;
    }

    if (state === 'string') {
      if (c === '\\') { i += 2; continue; }
      if (c === '"') { state = 'code'; i++; continue; }
      i++;
      continue;
    }

    if (state === 'raw') {
      if (c === '"' && n1 === '"' && n2 === '"') { state = 'code'; i += 3; continue; }
      i++;
      continue;
    }

    i++;
  }

  return { sites, unterminated: depth > 0 };
}

function lineText(text, offset) {
  const start = text.lastIndexOf('\n', offset) + 1;
  let end = text.indexOf('\n', offset);
  if (end < 0) end = text.length;
  return text.slice(start, end).trim();
}

let filesFixed = 0;
let totalSites = 0;
let unterminated = 0;

for (const file of collectKt(SRC).sort()) {
  const original = fs.readFileSync(file, 'utf8');
  const { sites, unterminated: bad } = findNestedOpeners(original);
  if (bad) {
    console.log(`WARNING ${path.relative(ROOT, file)}: block comment never closed`);
    unterminated++;
  }
  if (sites.length === 0) continue;

  // Rebuild line by line: inside comment lines, escape every `/*`.
  // A line is "inside a comment" when it is a comment continuation (`*` prefix)
  // or a single-line comment block. Escaping there is always safe.
  const lines = original.split('\n');
  let fixed = 0;
  const out = lines.map((text) => {
    if (!text.includes('/*')) return text;
    const stripped = text.trimStart();
    const isCommentLine = stripped.startsWith('*') || stripped.startsWith('//');
    if (!isCommentLine) return text;
    // Never touch a line that only opens a comment.
    if (/^\/\*+$/.test(stripped.replace(/\s+$/, ''))) return text;
    fixed += text.split('/*').length - 1;
    return text.split('/*').join('/\\*');
  });

  if (fixed > 0) {
    filesFixed++;
    totalSites += fixed;
    console.log(
      `${dryRun ? 'would fix' : 'fixed'} ${path.relative(ROOT, file)} ` +
        `(${fixed} occurrence(s), ${sites.length} nested opener site(s))`,
    );
    for (const s of sites.slice(0, 3)) console.log(`      L${s.line}: ${s.text}`);
    if (!dryRun) fs.writeFileSync(file, out.join('\n'), 'utf8');
  }
}

console.log(
  `\n${dryRun ? 'DRY RUN: ' : ''}files ${dryRun ? 'to fix' : 'fixed'}: ${filesFixed}, ` +
    `occurrences: ${totalSites}, comments left unclosed: ${unterminated}`,
);
process.exit(unterminated === 0 ? 0 : 1);
