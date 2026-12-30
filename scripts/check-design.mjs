import fs from "node:fs";
import assert from "node:assert/strict";
import path from "node:path";

const read = (file) => fs.readFileSync(file, "utf8");
const srs = read("docs/REQUIREMENTS.md");
const db = read("docs/DATABASE_DESIGN.md");
const arch = read("docs/ARCHITECTURE.md");
const decisions = read("docs/DECISIONS.md");
const operations = Object.values(
  JSON.parse(read("contracts/rest/openapi.json")).paths,
).flatMap(Object.values);
const ids = (text, pattern) => [...text.matchAll(pattern)].map((m) => m[1]);
const expected = ids(srs, /^\| (FR-\d+-\d+) /gm);
assert.equal(new Set(expected).size, 68);
assert.deepEqual(
  new Set(operations.map((op) => op["x-requirement"])),
  new Set(expected),
);
assert.equal(
  new Set(operations.map((op) => op.operationId)).size,
  operations.length,
);
for (const id of expected) assert(db.includes(id), id);
for (const [key, n] of Object.entries({
  BR: 17,
  UC: 14,
  NFR: 14,
  DD: 12,
  AD: 13,
  MOD: 12,
})) {
  const text =
    key === "MOD" ? arch : ["DD", "AD"].includes(key) ? decisions : srs;
  assert.equal(
    new Set(ids(text, new RegExp("^[|] (" + key + "-[0-9]+)", "gm"))).size,
    n,
    key,
  );
}
assert.equal((db.match(/^erDiagram$/gm) || []).length, 9);
for (const section of db.split(/^## .*?-service · /m).slice(1)) {
  for (const [, parent] of section.matchAll(/→ (\w+)\.id/g))
    assert(section.includes("| " + parent + " |"), parent);
}
for (const file of [
  "README.md",
  "AGENTS.md",
  ...fs
    .readdirSync("docs")
    .filter((f) => f.endsWith(".md"))
    .map((f) => "docs/" + f),
]) {
  for (const [, link] of read(file).matchAll(/\]\(([^)]+)\)/g)) {
    if (!link.startsWith("https://"))
      assert(fs.existsSync(path.resolve(path.dirname(file), link)), link);
  }
}
console.log(
  "Traceability, local links and FK ownership passed:",
  operations.length,
  "operations",
);
