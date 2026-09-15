#!/usr/bin/env node
/**
 * Repairs Kotlin comments whose TEXT contains `/*`, which mis-pairs them.
 *
 * Root cause
 * ----------
 * Block comments NEST in Kotlin. A KDoc such as
 *
 *     /** Sent as `x-custom-auth` on every request except `/open_api/*`. *\/
 *
 * contains `/open_api/*`, whose `/*` opens a nested comment. Scanning from the
 * start of the file, the first `*\/` encountered then closes that NESTED level,
 * so the comment's real terminator leaves the comment open. Everything after is
 * read as comment text — which is why the compiler reports "Unclosed comment"
 * at the END of the file and reports every declared symbol as
 * "Unresolved reference" (~80 errors from one stray `*`).
 *
 * Repair strategy
 * ---------------
 * Walk the file in code state. For each block comment, take the FIRST `*\/` as
 * its terminator (the sequential reading, which is what the compiler effectively
 * does once the structure is broken). If that comment's text contains `/*`,
 * rewrite the comment so the delimiter becomes inert.
 *
 * The rewrite escapes BOTH delimiters of the offending pair inside the text:
 * `/*` -> `/\*` and the `*\/` that pairs with it -> `*\//`. Escaping only the
 * opener would leave its partner live, which merely moves the mismatch and
 * produces a syntax error instead.
 *
 * Each file is re-lexed after a repair, and the loop repeats until the comment
 * depth at EOF is zero or no further progress is possible. A file that cannot be
 * repaired is reported and left untouched.
 *
 * Usage:  node .tools/fix-comment-nesting.js [--dry-run] [--verbose] [path...]
 */

'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'app', 'src');
const dryRun = process.argv.includes('--dry-run');
const verbose = process.argv.includes('--verbose');
const explicit = process.argv.filter((a) => a.endsWith('.kt'));

function collectKt(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) collectKt(p, acc);
    else if (e.name.endsWith('.kt')) acc.push(p);
  }
  return acc;
}

/** Comment nesting depth at EOF, and whether a comment is still open. */
function depthAtEof(text) {
  let i = 0;
  let depth = 0;
  let state = 'code';
  while (i < text.length) {
    const c = text[i];
    const n1 = text[i + 1] || '';
    const n2 = text[i + 2] || '';
    if (state === 'code') {
      if (c === '/' && n1 === '/') { while (i < text.length && text[i] !== '\n') i++; continue; }
      if (c === '/' && n1 === '*') { state = 'comment'; depth = 1; i += 2; continue; }
      if (c === '"' && n1 === '"' && n2 === '"') {
        i += 3;
        while (i < text.length && !(text[i] === '"' && text[i + 1] === '"' && text[i + 2] === '"')) i++;
        i += 3;
        continue;
      }
      if (c === '"') {
        i++;
        while (i < text.length) {
          if (text[i] === '\\') { i += 2; continue; }
          if (text[i] === '"') { i++; break; }
          i++;
        }
        continue;
      }
      if (c === "'") {
        const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
        if (m) { i += m[0].length; continue; }
      }
      i++;
      continue;
    }
    if (c === '/' && n1 === '*') { depth++; i += 2; continue; }
    if (c === '*' && n1 === '/') {
      depth--; i += 2;
      if (depth === 0) state = 'code';
      continue;
    }
    i++;
  }
  return { depth, unterminated: depth > 0 };
}

/**
 * Finds the first block comment (sequential reading) whose text contains `/*`,
 * returns its span plus the interior pair to neutralise.
 */
function findFirstHazard(text) {
  let i = 0;
  let state = 'code';
  while (i < text.length) {
    const c = text[i];
    const n1 = text[i + 1] || '';
    const n2 = text[i + 2] || '';

    if (state === 'code') {
      if (c === '/' && n1 === '/') { while (i < text.length && text[i] !== '\n') i++; continue; }
      if (c === '/' && n1 === '*') {
        const start = i;
        // Sequential terminator: the first `*/` after the opener.
        const term = text.indexOf('*/', start + 2);
        if (term < 0) return null;
        const inner = text.slice(start + 2, term);
        const op = inner.indexOf('/*');
        if (op >= 0) {
          return {
            commentStart: start,
            commentEnd: term + 2,
            innerOpen: start + 2 + op,
            innerClose: term,
            innerText: inner,
          };
        }
        i = term + 2;
        continue;
      }
      if (c === '"' && n1 === '"' && n2 === '"') {
        i += 3;
        while (i < text.length && !(text[i] === '"' && text[i + 1] === '"' && text[i + 2] === '"')) i++;
        i += 3;
        continue;
      }
      if (c === '"') {
        i++;
        while (i < text.length) {
          if (text[i] === '\\') { i += 2; continue; }
          if (text[i] === '"') { i++; break; }
          i++;
        }
        continue;
      }
      if (c === "'") {
        const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
        if (m) { i += m[0].length; continue; }
      }
      i++;
      continue;
    }
    i++;
  }
  return null;
}

let filesFixed = 0;
let totalRepairs = 0;
let failures = 0;

const files = explicit.length ? explicit.map((p) => path.resolve(ROOT, p)) : collectKt(SRC).sort();

for (const file of files) {
  const rel = path.relative(ROOT, file).replace(/\\/g, '/');
  const original = fs.readFileSync(file, 'utf8');

  // Only touch files that are actually broken.
  if (!depthAtEof(original).unterminated) continue;

  let text = original;
  let repairs = 0;

  for (let pass = 0; pass < 40; pass++) {
    const { unterminated } = depthAtEof(text);
    if (!unterminated) break;

    const hazard = findFirstHazard(text);
    if (!hazard) break;

    // Neutralise the interior pair: opener and the terminator it consumed.
    // Apply the later edit first so offsets stay valid.
    const before = text;
    text =
      text.slice(0, hazard.innerClose) + '*\\/' + text.slice(hazard.innerClose + 2);
    text =
      text.slice(0, hazard.innerOpen) + '/\\*' + text.slice(hazard.innerOpen + 2);
    if (text === before) break;
    repairs++;
  }

  const { depth } = depthAtEof(text);
  if (depth !== 0) {
    console.log(`PROBLEM ${rel}: depth ${depth} after ${repairs} repair(s) — left unchanged`);
    failures++;
    continue;
  }

  filesFixed++;
  totalRepairs += repairs;
  console.log(
    `${dryRun ? 'would repair' : 'repaired'} ${rel}: ${repairs} delimiter pair(s)`,
  );
  if (verbose) console.log(`    (was unterminated, now depth 0)`);
  if (!dryRun) fs.writeFileSync(file, text, 'utf8');
}

console.log(
  `\n${dryRun ? 'DRY RUN: ' : ''}files ${dryRun ? 'to repair' : 'repaired'}: ${filesFixed}, ` +
    `pairs: ${totalRepairs}, unrepaired: ${failures}`,
);
process.exit(failures === 0 ? 0 : 1);
