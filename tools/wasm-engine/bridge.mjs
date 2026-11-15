// Runs the real engine, built to WebAssembly by build.ps1, for the JVM tests in WasmEngine.kt.
// One request per line on stdin, one answer per line on stdout. Positions are unsigned hex bitboards.
//
//   search <player> <opponent> <level> <timeMs> <hashBits> [nodes]             -> square, or -1
//   rank <player> <opponent> <level> <timeMs> <hashBits> <maxLoss> [nodes]     -> count square score ..., or -1
//   review <player> <opponent> <level> <timeMs> <hashBits> <square> [nodes]    -> best bestScore playedScore, or -1
// A node budget above 0 stops the search on nodes searched instead of the clock.
//   report                                                             -> the 73 report values, or none
//   release                                                            -> ok
import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const evalPath = process.argv[2];
const REPORT_VALUES = 73;
const OUT_VALUES = 120;

let memory;
const cString = (p) => {
  const bytes = new Uint8Array(memory.buffer);
  let end = p;
  while (bytes[end]) end++;
  return Buffer.from(bytes.slice(p, end)).toString();
};
const known = {
  js_pow: Math.pow,
  js_log: Math.log,
  js_exp: Math.exp,
  exp2: (a) => 2 ** a,
  sysconf: () => 1,
  js_now_ms: () => performance.now(),
  js_exit: (code) => { throw new Error(`engine called exit(${code})`); },
  js_print: (p) => process.stderr.write(`[engine] ${cString(p).trim()}\n`),
};
// Anything else the engine imports is a stub that does nothing, as in the regression harness.
const env = new Proxy(known, { get: (t, k) => (k in t ? t[k] : () => 0), has: () => true });
const { instance } = await WebAssembly.instantiate(fs.readFileSync(path.join(here, 'engine.wasm')), { env });
const x = instance.exports;
memory = x.memory;
const weights = fs.readFileSync(evalPath);
new Uint8Array(memory.buffer).set(weights, x.file_alloc(weights.length));
if (x.engine_init() !== 1) throw new Error('eval weights did not load');
x.engine_set_out_length(OUT_VALUES);

const board = (hex) => BigInt.asIntN(64, BigInt(`0x${hex}`));
// The browser build of the engine has no threads, so every search runs on one.
const THREADS = 1;

const handle = (op, a) => {
  switch (op) {
    case 'search':
      return String(x.engine_search(board(a[0]), board(a[1]), +a[2], BigInt(a[3]), BigInt(a[5] ?? 0), THREADS, +a[4]));
    case 'rank': {
      const count = x.engine_rank(board(a[0]), board(a[1]), +a[2], BigInt(a[3]), BigInt(a[6] ?? 0), THREADS, +a[4], +a[5]);
      if (count < 1) return '-1';
      return [count, ...Array.from({ length: 2 * count }, (_, i) => x.engine_out(i))].join(' ');
    }
    case 'review': {
      const count = x.engine_review(board(a[0]), board(a[1]), +a[2], BigInt(a[3]), BigInt(a[6] ?? 0), THREADS, +a[4], +a[5]);
      return count === 3 ? [0, 1, 2].map((i) => x.engine_out(i)).join(' ') : '-1';
    }
    case 'report':
      if (x.engine_report_read() !== 1) return 'none';
      return Array.from({ length: REPORT_VALUES }, (_, i) => x.engine_report(i)).join(' ');
    case 'release':
      x.engine_release();
      if (x.engine_init() !== 1) throw new Error('eval weights did not reload');
      return 'ok';
    default:
      throw new Error(`unknown request ${op}`);
  }
};

const lines = readline.createInterface({ input: process.stdin });
lines.on('line', (line) => {
  if (!line.trim()) return;
  const [op, ...args] = line.trim().split(/\s+/);
  process.stdout.write(`${handle(op, args)}\n`);
});
