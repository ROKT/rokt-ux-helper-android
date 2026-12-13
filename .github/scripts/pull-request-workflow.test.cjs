const assert = require("node:assert/strict");
const { existsSync, readFileSync } = require("node:fs");
const { join } = require("node:path");
const { test } = require("node:test");

const workflowPath = join(__dirname, "../workflows/pull-request.yml");
const sizeReportWorkflowPath = join(
    __dirname,
    "../workflows/ci-size-report.yml",
);
const workflowText = readFileSync(workflowPath, "utf8");
const KEY_VALUE_RE = /^([A-Za-z_][\w-]*):(.*)$/;

function indentOf(line) {
    return line.length - line.trimStart().length;
}

function stripComment(line) {
    let inSingle = false;
    let inDouble = false;
    for (let i = 0; i < line.length; i += 1) {
        const ch = line[i];
        if (inSingle) {
            if (ch === "'" && line[i + 1] === "'") {
                i += 1;
            } else if (ch === "'") {
                inSingle = false;
            }
        } else if (inDouble) {
            if (ch === "\\" && i + 1 < line.length) {
                i += 1;
            } else if (ch === '"') {
                inDouble = false;
            }
        } else if (ch === "'") {
            inSingle = true;
        } else if (ch === '"') {
            inDouble = true;
        } else if (ch === "#" && (i === 0 || /\s/.test(line[i - 1]))) {
            return line.slice(0, i).trimEnd();
        }
    }
    return line.trimEnd();
}

function unquote(value) {
    const trimmed = value.trim();
    if (
        trimmed.length >= 2 &&
        trimmed.startsWith("'") &&
        trimmed.endsWith("'")
    ) {
        return trimmed.slice(1, -1).replace(/''/g, "'");
    }
    if (
        trimmed.length >= 2 &&
        trimmed.startsWith('"') &&
        trimmed.endsWith('"')
    ) {
        const inner = trimmed.slice(1, -1);
        return inner.replace(/\\"/g, '"').replace(/\\\\/g, "\\");
    }
    return trimmed;
}

function parseFlowList(raw) {
    const inner = raw.trim().slice(1, -1).trim();
    if (!inner) return [];
    return inner.split(",").map((item) => unquote(item));
}

function collectBlockScalar(lines, startIndex, parentIndent, fold) {
    const blockLines = [];
    let i = startIndex;
    while (i < lines.length) {
        const line = lines[i];
        if (!line.trim()) {
            blockLines.push("");
            i += 1;
            continue;
        }
        if (indentOf(line) <= parentIndent) break;
        blockLines.push(line.trim());
        i += 1;
    }
    const text = fold
        ? blockLines.filter(Boolean).join(" ")
        : blockLines.join("\n");
    return { text, nextIndex: i };
}

function collectYamlList(lines, startIndex, keyIndent) {
    const items = [];
    let i = startIndex;
    while (i < lines.length) {
        const cleaned = stripComment(lines[i]);
        if (!cleaned.trim()) {
            i += 1;
            continue;
        }
        const ind = indentOf(cleaned);
        const trimmed = cleaned.trim();
        if (ind < keyIndent) break;
        if (trimmed.startsWith("- ")) {
            items.push(unquote(trimmed.slice(2)));
            i += 1;
            continue;
        }
        break;
    }
    return { items, nextIndex: i };
}

function parseTriggers(text) {
    const lines = text.split(/\r?\n/);
    let onIndex = -1;
    let onRaw = "";
    for (let i = 0; i < lines.length; i += 1) {
        const cleaned = stripComment(lines[i]);
        const match = cleaned.match(/^(?:on|'on'|"on"):(.*)$/);
        if (match) {
            onIndex = i;
            onRaw = match[1].trim();
            break;
        }
    }
    assert.notEqual(onIndex, -1, "Expected top-level 'on:' trigger block");
    if (onRaw) {
        const names = onRaw.startsWith("[")
            ? parseFlowList(onRaw)
            : [unquote(onRaw)];
        const triggers = {};
        for (const name of names) {
            triggers[name] = {
                raw: "",
                branches: [],
                types: [],
                otherSubkeys: [],
            };
        }
        return triggers;
    }

    const triggers = {};
    let eventIndent = null;
    let i = onIndex + 1;
    while (i < lines.length) {
        const cleaned = stripComment(lines[i]);
        if (!cleaned.trim()) {
            i += 1;
            continue;
        }
        const ind = indentOf(cleaned);
        if (ind === 0) break;
        if (eventIndent === null) eventIndent = ind;
        assert.equal(ind, eventIndent, `Unexpected indent in on: ${lines[i]}`);
        const match = cleaned.trim().match(KEY_VALUE_RE);
        assert.ok(match, `Unexpected trigger line: ${lines[i]}`);
        const eventName = match[1];
        const raw = match[2].trim();
        const entry = { raw, branches: [], types: [], otherSubkeys: [] };
        triggers[eventName] = entry;
        i += 1;

        while (i < lines.length) {
            const subCleaned = stripComment(lines[i]);
            if (!subCleaned.trim()) {
                i += 1;
                continue;
            }
            const subInd = indentOf(subCleaned);
            if (subInd <= eventIndent) break;
            const subMatch = subCleaned.trim().match(KEY_VALUE_RE);
            assert.ok(subMatch, `Unexpected trigger subkey: ${lines[i]}`);
            const subKey = subMatch[1];
            const subRaw = subMatch[2].trim();
            i += 1;
            if (subKey === "branches" || subKey === "types") {
                if (subRaw.startsWith("[")) {
                    entry[subKey] = parseFlowList(subRaw);
                } else if (subRaw) {
                    entry[subKey] = [unquote(subRaw)];
                } else {
                    const list = collectYamlList(lines, i, subInd);
                    entry[subKey] = list.items;
                    i = list.nextIndex;
                }
            } else {
                entry.otherSubkeys.push(subKey);
                while (i < lines.length) {
                    const nested = stripComment(lines[i]);
                    if (!nested.trim()) {
                        i += 1;
                        continue;
                    }
                    if (indentOf(nested) <= subInd) break;
                    i += 1;
                }
            }
        }
    }
    return triggers;
}

function parseJobs(text) {
    const lines = text.split(/\r?\n/);
    let jobsIndex = -1;
    for (let i = 0; i < lines.length; i += 1) {
        if (/^jobs:\s*(?:#.*)?$/.test(lines[i])) {
            jobsIndex = i;
            break;
        }
    }
    assert.notEqual(jobsIndex, -1, "Expected top-level 'jobs:' section");

    const jobs = {};
    let jobIndent = null;
    let i = jobsIndex + 1;
    while (i < lines.length) {
        const cleaned = stripComment(lines[i]);
        if (!cleaned.trim()) {
            i += 1;
            continue;
        }
        const ind = indentOf(cleaned);
        if (ind === 0) break;
        if (jobIndent === null) jobIndent = ind;
        assert.equal(ind, jobIndent, `Unexpected indent in jobs: ${lines[i]}`);
        const jobMatch = cleaned.trim().match(/^([A-Za-z_][\w-]*):\s*$/);
        assert.ok(jobMatch, `Unexpected job header: ${lines[i]}`);
        const jobName = jobMatch[1];
        const job = { if: null, needs: [], outputs: {}, steps: [] };
        jobs[jobName] = job;
        i += 1;

        let propIndent = null;
        while (i < lines.length) {
            const propCleaned = stripComment(lines[i]);
            if (!propCleaned.trim()) {
                i += 1;
                continue;
            }
            const pInd = indentOf(propCleaned);
            if (pInd <= jobIndent) break;
            if (propIndent === null) propIndent = pInd;
            if (pInd > propIndent) {
                i += 1;
                continue;
            }
            const propMatch = propCleaned.trim().match(KEY_VALUE_RE);
            if (!propMatch) {
                i += 1;
                continue;
            }
            const key = propMatch[1];
            const val = propMatch[2].trim();
            i += 1;

            if (key === "if") {
                if (/^[>|][+-]?$/.test(val)) {
                    const fold = val.startsWith(">");
                    const res = collectBlockScalar(lines, i, pInd, fold);
                    job.if = res.text;
                    i = res.nextIndex;
                } else {
                    job.if = unquote(val);
                }
            } else if (key === "needs") {
                if (val.startsWith("[")) {
                    job.needs = parseFlowList(val);
                } else if (val) {
                    job.needs = [unquote(val)];
                } else {
                    const list = collectYamlList(lines, i, pInd);
                    job.needs = list.items;
                    i = list.nextIndex;
                }
            } else if (key === "outputs") {
                while (i < lines.length) {
                    const outCleaned = stripComment(lines[i]);
                    if (!outCleaned.trim()) {
                        i += 1;
                        continue;
                    }
                    if (indentOf(outCleaned) <= pInd) break;
                    const outMatch = outCleaned.trim().match(KEY_VALUE_RE);
                    if (outMatch) {
                        job.outputs[outMatch[1]] = unquote(outMatch[2]);
                    }
                    i += 1;
                }
            } else if (key === "steps") {
                let currentStep = null;
                let stepItemIndent = null;
                while (i < lines.length) {
                    const stepCleaned = stripComment(lines[i]);
                    if (!stepCleaned.trim()) {
                        i += 1;
                        continue;
                    }
                    const sInd = indentOf(stepCleaned);
                    const sTrim = stepCleaned.trim();
                    if (sInd < pInd) break;
                    if (sInd === pInd && !sTrim.startsWith("- ")) break;
                    if (sTrim.startsWith("- ")) {
                        if (stepItemIndent === null) stepItemIndent = sInd;
                        if (sInd === stepItemIndent) {
                            currentStep = {};
                            job.steps.push(currentStep);
                            const rest = sTrim.slice(2).trim();
                            const firstMatch = rest.match(KEY_VALUE_RE);
                            if (firstMatch) {
                                const [, k, v] = firstMatch;
                                currentStep[k] = unquote(v);
                            }
                            i += 1;
                            continue;
                        }
                    }
                    if (
                        currentStep &&
                        stepItemIndent !== null &&
                        sInd === stepItemIndent + 2
                    ) {
                        const fieldMatch = sTrim.match(KEY_VALUE_RE);
                        if (fieldMatch) {
                            const fKey = fieldMatch[1];
                            const fVal = fieldMatch[2].trim();
                            if (/^[>|][+-]?$/.test(fVal)) {
                                const fold = fVal.startsWith(">");
                                const res = collectBlockScalar(
                                    lines,
                                    i + 1,
                                    sInd,
                                    fold,
                                );
                                currentStep[fKey] = res.text;
                                i = res.nextIndex;
                                continue;
                            }
                            currentStep[fKey] = unquote(fVal);
                        }
                    }
                    i += 1;
                }
            }
        }
    }
    return jobs;
}

function tokenizeExpression(expr) {
    let trimmed = expr.trim();
    if (trimmed.startsWith("${{") && trimmed.endsWith("}}")) {
        trimmed = trimmed.slice(3, -2).trim();
    }
    const tokens = [];
    let i = 0;
    while (i < trimmed.length) {
        const ch = trimmed[i];
        if (/\s/.test(ch)) {
            i += 1;
            continue;
        }
        const two = trimmed.slice(i, i + 2);
        if (two === "||" || two === "&&" || two === "==" || two === "!=") {
            tokens.push({ type: "op", value: two });
            i += 2;
            continue;
        }
        if (ch === "!" || ch === "(" || ch === ")" || ch === ",") {
            tokens.push({ type: "punct", value: ch });
            i += 1;
            continue;
        }
        if (ch === "'") {
            let str = "";
            let closed = false;
            i += 1;
            while (i < trimmed.length) {
                if (trimmed[i] === "'" && trimmed[i + 1] === "'") {
                    str += "'";
                    i += 2;
                } else if (trimmed[i] === "'") {
                    i += 1;
                    closed = true;
                    break;
                } else {
                    str += trimmed[i];
                    i += 1;
                }
            }
            if (!closed) {
                throw new Error("Unterminated string literal in expression");
            }
            tokens.push({ type: "string", value: str });
            continue;
        }
        const identMatch = trimmed.slice(i).match(/^[A-Za-z_][A-Za-z0-9_.-]*/);
        if (identMatch) {
            tokens.push({ type: "ident", value: identMatch[0] });
            i += identMatch[0].length;
            continue;
        }
        throw new Error(
            `Unsupported token in GitHub Actions expression: ${trimmed.slice(i)}`,
        );
    }
    return tokens;
}

function evaluateGhaCondition(expr, context) {
    const tokens = tokenizeExpression(expr);
    let pos = 0;

    function peek() {
        return tokens[pos] || null;
    }

    function consume(expectedValue) {
        const tok = tokens[pos];
        if (!tok || (expectedValue && tok.value !== expectedValue)) {
            throw new Error(
                `Expected ${expectedValue || "token"}, got ${tok ? tok.value : "EOF"}`,
            );
        }
        pos += 1;
        return tok;
    }

    function equalsGha(left, right) {
        if (typeof left === "string" && typeof right === "string") {
            return left.toLowerCase() === right.toLowerCase();
        }
        return left === right;
    }

    function parseOr() {
        let left = parseAnd();
        while (peek()?.type === "op" && peek().value === "||") {
            consume("||");
            const right = parseAnd();
            left = Boolean(left) || Boolean(right);
        }
        return left;
    }

    function parseAnd() {
        let left = parseEquality();
        while (peek()?.type === "op" && peek().value === "&&") {
            consume("&&");
            const right = parseEquality();
            left = Boolean(left) && Boolean(right);
        }
        return left;
    }

    function parseEquality() {
        let left = parseUnary();
        while (
            peek()?.type === "op" &&
            (peek().value === "==" || peek().value === "!=")
        ) {
            const op = consume().value;
            const right = parseUnary();
            const eq = equalsGha(left, right);
            left = op === "==" ? eq : !eq;
        }
        return left;
    }

    function parseUnary() {
        if (peek()?.type === "punct" && peek().value === "!") {
            consume("!");
            return !parseUnary();
        }
        return parsePrimary();
    }

    function parsePrimary() {
        const tok = peek();
        assert.ok(tok, "Unexpected end of expression");
        if (tok.type === "punct" && tok.value === "(") {
            consume("(");
            const value = parseOr();
            consume(")");
            return value;
        }
        if (tok.type === "string") {
            consume();
            return tok.value;
        }
        if (tok.type === "ident") {
            consume();
            if (peek()?.type === "punct" && peek().value === "(") {
                consume("(");
                const args = [];
                if (!(peek()?.type === "punct" && peek().value === ")")) {
                    args.push(parseOr());
                    while (peek()?.type === "punct" && peek().value === ",") {
                        consume(",");
                        args.push(parseOr());
                    }
                }
                consume(")");
                const fn = tok.value.toLowerCase();
                if (fn === "startswith") {
                    assert.equal(args.length, 2);
                    const haystack = String(args[0]).toLowerCase();
                    const needle = String(args[1]).toLowerCase();
                    return haystack.startsWith(needle);
                }
                if (fn === "contains") {
                    assert.equal(args.length, 2);
                    const haystack = String(args[0]).toLowerCase();
                    const needle = String(args[1]).toLowerCase();
                    return haystack.includes(needle);
                }
                throw new Error(`Unsupported function: ${tok.value}`);
            }
            if (tok.value === "true") return true;
            if (tok.value === "false") return false;
            if (!Object.prototype.hasOwnProperty.call(context, tok.value)) {
                throw new Error(`Unknown context key: ${tok.value}`);
            }
            return context[tok.value];
        }
        throw new Error(`Unexpected token: ${tok.value}`);
    }

    const result = Boolean(parseOr());
    assert.equal(
        pos,
        tokens.length,
        `Unexpected trailing token: ${tokens[pos]?.value}`,
    );
    return result;
}

test("push triggers are limited to maintenance branches and pull_request covers retargeting", () => {
    const triggers = parseTriggers(workflowText);
    assert.ok(triggers.push, "Expected push trigger");
    assert.equal(triggers.push.raw, "");
    assert.deepEqual(triggers.push.branches, ["maintenance/*"]);
    assert.deepEqual(triggers.push.otherSubkeys, []);

    assert.ok(triggers.pull_request, "Expected pull_request trigger");
    assert.equal(triggers.pull_request.raw, "");
    assert.deepEqual(triggers.pull_request.branches, []);
    assert.deepEqual(triggers.pull_request.otherSubkeys, []);
    assert.deepEqual([...triggers.pull_request.types].sort(), [
        "edited",
        "opened",
        "reopened",
        "synchronize",
    ]);

    assert.equal(triggers.workflow_dispatch, undefined);
});

test("trunk-check runs unconditionally on all pull requests and maintenance pushes", () => {
    const jobs = parseJobs(workflowText);
    assert.ok(jobs["trunk-check"], "Expected trunk-check job");
    assert.equal(jobs["trunk-check"].if, null);
    assert.deepEqual(jobs["trunk-check"].needs, []);

    const hasTrunkAction = jobs["trunk-check"].steps.some((step) =>
        String(step.uses || "").startsWith("trunk-io/trunk-action@"),
    );
    assert.ok(hasTrunkAction, "Expected trunk-check to run trunk-action");

    const hasWorkflowTests = jobs["trunk-check"].steps.some((step) => {
        const run = String(step.run || "");
        const hasUpgrade = run.includes(
            ".github/scripts/maintenance-trunk-upgrade.test.cjs",
        );
        const hasPr = run.includes(
            ".github/scripts/pull-request-workflow.test.cjs",
        );
        return run.includes("node --test") && hasUpgrade && hasPr;
    });
    assert.ok(
        hasWorkflowTests,
        "Expected trunk-check to run both workflow test files",
    );
});

test("detect-source-changes maintenance gate runs on maintenance events and skips main", () => {
    const jobs = parseJobs(workflowText);
    const gate = jobs["detect-source-changes"];
    assert.ok(gate, "Expected detect-source-changes job");
    assert.ok(
        gate.if,
        "Expected maintenance-branch condition on detect-source-changes",
    );
    assert.equal(
        gate.outputs.relevant,
        "${{ steps.changes.outputs.any_changed }}",
    );

    const changesStep = gate.steps.find((step) => step.id === "changes");
    assert.ok(changesStep, "Expected step with id 'changes'");
    assert.ok(
        String(changesStep.uses || "").startsWith("tj-actions/changed-files@"),
        "Expected 'changes' step to use tj-actions/changed-files",
    );

    const cases = [
        [
            "maintenance push",
            {
                "github.event_name": "push",
                "github.base_ref": "",
                "github.ref": "refs/heads/maintenance/1.x",
            },
            true,
        ],
        [
            "PR targeting maintenance",
            {
                "github.event_name": "pull_request",
                "github.base_ref": "maintenance/1.x",
                "github.ref": "refs/pull/42/merge",
            },
            true,
        ],
        [
            "PR retargeted to maintenance",
            {
                "github.event_name": "pull_request",
                "github.base_ref": "maintenance/2.x",
                "github.ref": "refs/pull/99/merge",
            },
            true,
        ],
        [
            "PR targeting main",
            {
                "github.event_name": "pull_request",
                "github.base_ref": "main",
                "github.ref": "refs/pull/42/merge",
            },
            false,
        ],
        [
            "main push",
            {
                "github.event_name": "push",
                "github.base_ref": "",
                "github.ref": "refs/heads/main",
            },
            false,
        ],
        [
            "PR from branch containing maintenance/ targeting main",
            {
                "github.event_name": "pull_request",
                "github.base_ref": "main",
                "github.ref": "refs/heads/feat/maintenance/1.x",
            },
            false,
        ],
        [
            "push to branch containing maintenance/",
            {
                "github.event_name": "push",
                "github.base_ref": "",
                "github.ref": "refs/heads/feat/maintenance/1.x",
            },
            false,
        ],
        [
            "maintenance prefix without slash on push",
            {
                "github.event_name": "push",
                "github.base_ref": "",
                "github.ref": "refs/heads/maintenance-1.x",
            },
            false,
        ],
        [
            "maintenance prefix without slash on PR",
            {
                "github.event_name": "pull_request",
                "github.base_ref": "maintenance-1.x",
                "github.ref": "refs/pull/42/merge",
            },
            false,
        ],
    ];

    for (const [label, context, expected] of cases) {
        assert.equal(
            evaluateGhaCondition(gate.if, context),
            expected,
            `Unexpected maintenance gate result for: ${label}`,
        );
    }
});

test("all four Android Gradle jobs depend on detect-source-changes and size-report is retired", () => {
    const jobs = parseJobs(workflowText);
    for (const jobName of [
        "lint",
        "unit-test",
        "assemble-debug",
        "snapshot-test",
    ]) {
        const job = jobs[jobName];
        assert.ok(job, `Expected job ${jobName}`);
        assert.deepEqual(job.needs, ["detect-source-changes"]);
        assert.ok(job.if, `Expected condition on ${jobName}`);
        assert.equal(
            evaluateGhaCondition(job.if, {
                "needs.detect-source-changes.outputs.relevant": "true",
            }),
            true,
            `${jobName} should run when relevant == 'true'`,
        );
        assert.equal(
            evaluateGhaCondition(job.if, {
                "needs.detect-source-changes.outputs.relevant": "false",
            }),
            false,
            `${jobName} should skip when relevant == 'false'`,
        );
        assert.equal(
            evaluateGhaCondition(job.if, {
                "needs.detect-source-changes.outputs.relevant": "",
            }),
            false,
            `${jobName} should skip when relevant is empty`,
        );
    }

    assert.equal(jobs["size-report"], undefined);
    assert.equal(existsSync(sizeReportWorkflowPath), false);
});
