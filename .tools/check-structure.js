#!/usr/bin/env node
/**
 * Structural checker for the Kotlin/Compose sources.
 *
 * This is NOT a compiler. It exists because this project cannot be compiled on
 * the authoring machine (no JDK/Android SDK, and the link is ~13 KB/s), so the
 * risk of a hand-written patch leaving an unbalanced delimiter or a broken
 * string literal needs to be caught another way.
 *
 * Design: one left-to-right pass emits the order of significant delimiters
 * `( ) [ ] { }`, skipping comments and the *contents* of string/char literals.
 * Inside `${...}` interpolations the expression is real code, so its delimiters
 * are emitted too; the body of the string after the interpolation resumes
 * string scanning. The emitted delimiter sequence is then balance-checked by a
 * simple stack walk.
 *
 * Deliberately avoided: recursion over interpolations and any attempt to
 * interpret Kotlin semantics. Both produced misleading results in earlier
 * iterations of this file.
 *
 * Handled: line/block comments, char literals, stray apostrophes in prose,
 * regular strings with escapes and $name/${...} templates, triple-quoted raw
 * strings, guarded so a blank line inside one is not mistaken for an empty
 * string (blank-line edge case below), and CRLF/LF line endings.
 *
 * Run:  node .tools/check-structure.js
 */

'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const SRC = path.join(ROOT, 'app', 'src');

const MATCH = { ')': '(', ']': '[', '}': '{' };
const isDelim = (c) => c === '(' || c === ')' || c === '[' || c === ']' || c === '{' || c === '}';
const isIdChar = (c) => /[A-Za-z0-9_]/.test(c);

/**
 * Scans a string literal body starting just after the opening quote.
 * Emits delimiters found inside `${...}` interpolations (which nest strings of
 * their own) and returns the index just past the closing quote.
 */
function scanStringBody(text, i, delims, lineRef) {
  const n = text.length;
  while (i < n) {
    const c = text[i];
    if (c === '\n') { lineRef.line++; i++; continue; }
    if (c === '\\') { i += 2; continue; }
    if (c === '"') return i + 1;
    if (c === '$' && text[i + 1] === '{') {
      // Interpolation body is code: consume it with brace-depth tracking.
      i += 2;
      let depth = 1;
      while (i < n && depth > 0) {
        const b = text[i];
        if (b === '\n') { lineRef.line++; i++; continue; }
        if (b === '"') { i = scanStringBody(text, i + 1, delims, lineRef); continue; }
        if (b === "'") {
          const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
          if (m) { i += m[0].length; continue; }
          i++;
          continue;
        }
        if (b === '/' && text[i + 1] === '/') {
          while (i < n && text[i] !== '\n') i++;
          continue;
        }
        if (b === '/' && text[i + 1] === '*') {
          i += 2;
          while (i < n && !(text[i] === '*' && text[i + 1] === '/')) {
            if (text[i] === '\n') lineRef.line++;
            i++;
          }
          i += 2;
          continue;
        }
        if (b === '{') { depth++; delims.push({ ch: '{', line: lineRef.line }); i++; continue; }
        if (b === '}') {
          depth--;
          if (depth > 0) delims.push({ ch: '}', line: lineRef.line });
          i++;
          continue;
        }
        if (b === '(' || b === '[') { delims.push({ ch: b, line: lineRef.line }); i++; continue; }
        if (b === ')' || b === ']') { delims.push({ ch: b, line: lineRef.line }); i++; continue; }
        i++;
      }
      continue;
    }
    if (c === '$' && isIdChar(text[i + 1] || '')) {
      i += 1;
      while (i < n && isIdChar(text[i])) i++;
      continue;
    }
    i++;
  }
  return i;
}

/** Scans a triple-quoted raw string starting just after the opening quotes. */
function scanRawBody(text, i, delims, lineRef) {
  const n = text.length;
  while (i < n) {
    const c = text[i];
    if (c === '\n') { lineRef.line++; i++; continue; }
    if (c === '"' && text[i + 1] === '"' && text[i + 2] === '"') return i + 3;
    if (c === '$' && text[i + 1] === '{') {
      i += 2;
      let depth = 1;
      while (i < n && depth > 0) {
        const b = text[i];
        if (b === '\n') { lineRef.line++; i++; continue; }
        if (b === '"' && text[i + 1] === '"' && text[i + 2] === '"') {
          i = scanRawBody(text, i + 3, delims, lineRef);
          continue;
        }
        if (b === '"') { i = scanStringBody(text, i + 1, delims, lineRef); continue; }
        if (b === '{') { depth++; delims.push({ ch: '{', line: lineRef.line }); i++; continue; }
        if (b === '}') {
          depth--;
          if (depth > 0) delims.push({ ch: '}', line: lineRef.line });
          i++;
          continue;
        }
        if (b === '(' || b === '[') { delims.push({ ch: b, line: lineRef.line }); i++; continue; }
        if (b === ')' || b === ']') { delims.push({ ch: b, line: lineRef.line }); i++; continue; }
        i++;
      }
      continue;
    }
    if (c === '$' && isIdChar(text[i + 1] || '')) {
      i += 1;
      while (i < n && isIdChar(text[i])) i++;
      continue;
    }
    i++;
  }
  return i;
}

function collectDelimiters(text) {
  const delims = [];
  const lineRef = { line: 1 };
  const n = text.length;
  let i = 0;

  while (i < n) {
    const c = text[i];
    if (c === '\n') { lineRef.line++; i++; continue; }

    if (c === '/' && text[i + 1] === '/') {
      while (i < n && text[i] !== '\n') i++;
      continue;
    }
    if (c === '/' && text[i + 1] === '*') {
      i += 2;
      while (i < n && !(text[i] === '*' && text[i + 1] === '/')) {
        if (text[i] === '\n') lineRef.line++;
        i++;
      }
      i += 2;
      continue;
    }

    if (c === '"' && text[i + 1] === '"' && text[i + 2] === '"') {
      i = scanRawBody(text, i + 3, delims, lineRef);
      continue;
    }
    if (c === '"') {
      i = scanStringBody(text, i + 1, delims, lineRef);
      continue;
    }
    if (c === "'") {
      const m = /^'(?:\\[\s\S]|[^'\\\n])'/.exec(text.slice(i));
      if (m) { i += m[0].length; continue; }
      i++;
      continue;
    }

    if (isDelim(c)) {
      delims.push({ ch: c, line: lineRef.line });
    }
    i++;
  }

  return delims;
}

function checkFile(file) {
  const raw = fs.readFileSync(file);
  const issues = [];

  // A UTF-8 BOM compiles but is undesirable in source; flag it so it cannot
  // creep back in through an editor that adds one.
  if (raw.length > 2 && raw[0] === 0xef && raw[1] === 0xbb && raw[2] === 0xbf) {
    issues.push('file starts with a UTF-8 BOM');
  }

  const text = raw.toString('utf8');

  // Mojibake from UTF-8 bytes decoded as GBK: a small set of characters that do
  // not occur in normal Chinese technical prose. This caught a real corruption
  // where an em dash survived as U+9225.
  const lines = text.split('\n');
  lines.forEach((l, idx) => {
    if (/[\u9225\u951b\u9246\u9384]/.test(l)) {
      issues.push(`line ${idx + 1}: possible mojibake (UTF-8 read as GBK): ${l.trim().slice(0, 80)}`);
    }
  });

  const delimiters = collectDelimiters(text);
  const stack = [];

  for (const d of delimiters) {
    if (d.ch === '(' || d.ch === '[' || d.ch === '{') {
      stack.push(d);
      continue;
    }
    const want = MATCH[d.ch];
    if (stack.length === 0) {
      issues.push(`line ${d.line}: unmatched '${d.ch}'`);
      continue;
    }
    const top = stack[stack.length - 1];
    if (top.ch !== want) {
      issues.push(`line ${d.line}: '${d.ch}' closes '${top.ch}' opened at line ${top.line}`);
      stack.pop();
      continue;
    }
    stack.pop();
  }

  for (const s of stack) {
    issues.push(`line ${s.line}: unclosed '${s.ch}'`);
  }

  return issues.concat(checkCommentNesting(text)).concat(checkBlockCommentsInParens(text));
}

/**
 * Block comments are NOT accepted inside a parenthesised list.
 *
 *   data class Auth(
 *       val a: String = "",
 *       /** doc *\/            <-- "Expecting comma or ')'"
 *       val b: String = "",
 *   )
 *
 * That one parse error is very noisy: the declaration never finishes, so the
 * type is never created and every use site reports "Cannot find a parameter
 * with this name" / "Unresolved reference". A single occurrence in this project
 * produced roughly 270 reported errors. `//` line comments ARE accepted there.
 */
function checkBlockCommentsInParens(text) {
  const issues = [];
  const lines = text.split('\n');
  let parenDepth = 0;
  let inBlock = false;

  lines.forEach((raw, idx) => {
    const line = maskStringsAndLineComment(raw);
    for (let i = 0; i < line.length; i++) {
      const c = line[i];
      const n = line[i + 1];
      if (inBlock) {
        if (c === '*' && n === '/') { inBlock = false; i++; }
        continue;
      }
      if (c === '/' && n === '*') {
        if (parenDepth > 0) {
          issues.push(
            `line ${idx + 1}: block comment inside parentheses — Kotlin rejects this ` +
              `(use '//'): ${raw.trim().slice(0, 80)}`,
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

  return issues;
}

/** Replaces string literals and trailing line comments with spaces. */
function maskStringsAndLineComment(text) {
  const out = [];
  let i = 0;
  let state = 'code';
  while (i < text.length) {
    const c = text[i];
    if (state === 'code') {
      if (c === '/' && text[i + 1] === '/') break;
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

/**
 * Kotlin block comments NEST.
 *
 * A KDoc line such as `` * 401 on `/admin/*` means ... `` therefore opens a
 * nested comment that nothing closes, and the compiler rejects the whole file
 * with "Unclosed comment". Because that file then defines nothing, every symbol
 * it declared becomes an "Unresolved reference" at its use sites — a cascade
 * that looks like dozens of unrelated failures.
 *
 * This check exists because it was missed once and cost a CI run: the delimiter
 * walk above deliberately ignores comments, so it cannot see this class of bug.
 */
function checkCommentNesting(text) {
  const issues = [];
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
        // Inside a comment. `/*` here nests, which is legal in Kotlin PROVIDED
        // it is later closed — so this is only reported when the nesting is
        // unbalanced, checked below via the final depth. Occurrences on a line
        // that merely opens or closes a comment are part of the nesting
        // machinery, not text.
        if (c === '/' && n1 === '*') { depth++; i += 2; continue; }
        if (c === '*' && n1 === '/') { depth--; i += 2; continue; }
        i++;
        continue;
      }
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

  if (depth > 0) {
    // The decisive invariant: a file must end with every block comment closed.
    // A depth above zero means a comment consumed its own terminator, which is
    // what a `/*` inside comment text does.
    issues.push(
      `file ends with block-comment depth ${depth}: a comment is never closed`,
    );
    for (const l of text.split('\n')) {
      const t = l.trimStart();
      if ((t.startsWith('*') || t.startsWith('//')) && /\/\*/.test(l) && !/\/\\\*/.test(l)) {
        issues.push(`likely cause — comment text contains '/*': ${l.trim().slice(0, 80)}`);
      }
    }
  }
  return issues;
}

function walk(dir, filter, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, filter, acc);
    else if (filter(e.name)) acc.push(p);
  }
  return acc;
}

const rel = (p) => path.relative(ROOT, p).replace(/\\/g, '/');

let problems = 0;

console.log('=== Kotlin delimiter balance ===');
const kt = walk(SRC, (n) => n.endsWith('.kt')).sort();
for (const f of kt) {
  const issues = checkFile(f);
  if (issues.length) {
    problems++;
    console.log(`PROBLEM ${rel(f)}`);
    for (const s of issues.slice(0, 8)) console.log(`    ${s}`);
  }
}
console.log(`kotlin files checked: ${kt.length}, with problems: ${problems}`);

console.log('\n=== XML well-formedness (basic) ===');
let badXml = 0;
const xml = walk(SRC, (n) => n.endsWith('.xml')).sort();
for (const f of xml) {
  const stripped = fs.readFileSync(f, 'utf8')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '')
    .replace(/<\?[\s\S]*?\?>/g, '');
  const stack = [];
  const re = /<(\/?)([A-Za-z_][\w.:-]*)((?:"[^"]*"|'[^']*'|[^>])*?)(\/?)>/g;
  let m;
  let ok = true;
  while ((m = re.exec(stripped)) !== null) {
    if (m[4] === '/') continue;
    if (m[1] === '/') {
      const last = stack.pop();
      if (last !== m[2]) { console.log(`PROBLEM ${rel(f)}: </${m[2]}> vs <${last}>`); ok = false; break; }
    } else stack.push(m[2]);
  }
  if (ok && stack.length) { console.log(`PROBLEM ${rel(f)}: unclosed ${stack.join(', ')}`); ok = false; }
  if (!ok) badXml++;
}
console.log(`xml files checked: ${xml.length}, with problems: ${badXml}`);

console.log('\n=== Workflow sanity ===');
const wf = path.join(ROOT, '.github', 'workflows', 'android.yml');
if (fs.existsSync(wf)) {
  const y = fs.readFileSync(wf, 'utf8');
  const checks = [
    ['trigger block present', /^on:/m.test(y)],
    ['JDK 17', /java-version:\s*'17'/.test(y)],
    ['runs unit tests', /\bgradle(w)? test/.test(y)],
    ['reads all signing inputs from GitHub Secrets',
      ['RELEASE_KEYSTORE_BASE64', 'RELEASE_KEYSTORE_PASSWORD', 'RELEASE_KEY_ALIAS', 'RELEASE_KEY_PASSWORD']
        .every(name => new RegExp(`secrets\\.${name}`).test(y))],
    ['keeps the build token read-only', /permissions:\s+contents: read/.test(y) && /persist-credentials:\s+false/.test(y)],
    ['limits write access to the tag-only release job',
      /release:\s+name: Publish GitHub Release\s+if: github\.ref_type == 'tag'[\s\S]*?permissions:\s+actions: read\s+contents: write/.test(y)],
    ['decodes and validates the keystore', /base64 --decode/.test(y) && /keytool -list/.test(y)],
    ['builds release + debug', /assembleRelease assembleDebug/.test(y)],
    ['verifies signature', /apksigner|APKSIGNER/.test(y)],
    ['uploads artifacts', /actions\/upload-artifact/.test(y)],
  ];
  for (const [label, ok] of checks) {
    console.log(`${ok ? 'OK  ' : 'MISS'} ${label}`);
    if (!ok) problems++;
  }
} else {
  console.log('MISS .github/workflows/android.yml');
  problems++;
}

console.log(`\n${problems === 0 ? 'PASS' : `FAIL: ${problems} problem area(s)`}`);
process.exit(problems === 0 ? 0 : 1);
