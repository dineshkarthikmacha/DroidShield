// Reads node:test JUnit output and fails unless tests actually executed and all passed.
import { readFileSync, appendFileSync } from "node:fs";
const xml = readFileSync(new URL("./results.xml", import.meta.url), "utf8");
const cases = xml.split(/<testcase\b/).slice(1).map((c) => c.split(/<\/testcase>/)[0]);
const tests = cases.length;
const failed = cases.filter((c) => /<failure|<error|\sfailure="/.test(c)).length;
const skipped = cases.filter((c) => /<skipped/.test(c)).length;
const passed = tests - failed - skipped;
const line = `Firestore rules tests: ${tests} executed, ${passed} passed, ${failed} failed, ${skipped} skipped`;
console.log(line);
if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `### ${line}\n`);
if (tests === 0 || failed > 0 || skipped > 0) {
  console.error("FAIL: no tests executed, or some failed/skipped.");
  process.exit(1);
}
