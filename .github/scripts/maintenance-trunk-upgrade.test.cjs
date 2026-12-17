const assert = require("node:assert/strict");
const { createHash } = require("node:crypto");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const { test } = require("node:test");
const { runInNewContext } = require("node:vm");

const workflowPath = join(
    __dirname,
    "../workflows/maintenance-trunk-upgrade.yml",
);
const workflow = readFileSync(workflowPath, "utf8");

test("the scheduled upgrade does not update pinned plugin sources", () => {
    const upgrade = workflow.match(
        /^ {8}id: upgrade-trunk\r?\n {8}run: \|\r?\n((?:^(?: {10}[^\r\n]*|[ \t]*)\r?\n)+)/m,
    )?.[1];
    assert.ok(upgrade, "Expected the Trunk upgrade step's run block");
    const commands = upgrade
        .split(/\r?\n/)
        .map((line) => line.trim())
        .filter((line) => line && !line.startsWith("#"));
    assert.deepEqual(commands, [
        '"${TRUNK_PATH:-trunk}" upgrade --no-progress -n cli check tools runtimes',
        '"${TRUNK_PATH:-trunk}" daemon shutdown || true',
    ]);
});

// Extract the literal block from the GitHub Script step, not a copy of its logic.
const writerSteps = workflow
    .split(/^ {6}- /m)
    .filter((step) => /^ {8}uses: actions\/github-script@/m.test(step));
assert.equal(
    writerSteps.length,
    1,
    "Expected one maintenance GitHub Script step",
);
const script = writerSteps[0].match(
    /^ {10}script: \|\r?\n((?:^(?: {12}.*|)\r?\n)+)/m,
)?.[1];
assert.ok(script, "Expected an inline script in the maintenance writer step");

const repo = { owner: "ROKT", repo: "rokt-ux-helper-android" };
const repoName = `${repo.owner}/${repo.repo}`;
const branch = "trunk-io/update-trunk";
const path = ".trunk/trunk.yaml";
const baseSha = "a".repeat(40);
const oldHead = "b".repeat(40);
const newHead = "c".repeat(40);
const movedHead = "d".repeat(40);
const oldBlob = "e".repeat(40);
const config = Buffer.from("version: 2\n");
const contents = config.toString("base64");
const configBlob = createHash("sha1")
    .update(`blob ${config.length}\0`)
    .update(config)
    .digest("hex");
const existingPR = {
    base: { ref: "main" },
    head: { sha: oldHead, repo: { full_name: repoName } },
};
const mergedPR = {
    ...existingPR,
    merged_at: "2026-11-01T00:00:00Z",
};
const repoId = "R_kgDOExample";

function fixture({
    input = contents,
    baseTips = [baseSha],
    head = null,
    open = [],
    closed = [],
    files = [{ filename: path, status: "modified" }],
    mergeBase = baseSha,
    mergeBaseBlob = oldBlob,
    baseBlob = oldBlob,
    headMode = 0o100644,
    moveBeforeReset = false,
    failReset = false,
    moveBeforeCommit = false,
    moveAfterCommit = false,
} = {}) {
    const reads = [];
    const writes = [];
    const tips = [...baseTips];
    const github = {
        rest: {
            git: {
                async getRef({ ref }) {
                    reads.push(ref);
                    if (ref === "heads/main") {
                        const sha = tips.length > 1 ? tips.shift() : tips[0];
                        return { data: { object: { sha } } };
                    }
                    assert.equal(ref, `heads/${branch}`);
                    if (!head) {
                        throw Object.assign(new Error("Ref not found"), {
                            status: 404,
                        });
                    }
                    return { data: { object: { sha: head } } };
                },
                async createRef(args) {
                    writes.push(["createRef", args]);
                    head = args.sha;
                },
            },
            pulls: {
                async list({ state }) {
                    return { data: state === "closed" ? closed : open };
                },
                async create({ owner, repo, head, base }) {
                    writes.push(["createPR", { owner, repo, head, base }]);
                },
            },
            repos: {
                async compareCommitsWithBasehead() {
                    return {
                        data: { files, merge_base_commit: { sha: mergeBase } },
                    };
                },
            },
        },
        async graphql(query, { input: mutationInput, oid }) {
            if (query.includes("createCommitOnBranch(")) {
                writes.push(["commit", mutationInput]);
                if (moveBeforeCommit) head = movedHead;
                if (mutationInput.expectedHeadOid !== head) {
                    throw new Error("Mock API error: example request details");
                }
                head = moveAfterCommit ? movedHead : newHead;
                return { createCommitOnBranch: { commit: { oid: newHead } } };
            }
            if (query.includes("updateRefs(")) {
                writes.push(["updateRefs", mutationInput]);
                if (failReset) {
                    throw new Error("Mock API error: updateRefs failed");
                }
                if (moveBeforeReset) head = movedHead;
                const [update] = mutationInput.refUpdates;
                if (update.beforeOid !== head) {
                    throw new Error("Ref moved before updateRefs");
                }
                head = update.afterOid;
                return { updateRefs: { clientMutationId: null } };
            }
            assert.ok(query.includes("object(oid:"));
            assert.ok(
                oid === baseSha || oid === oldHead || oid === mergeBase,
                "Unexpected commit read",
            );
            const oidBlob =
                oid === baseSha
                    ? baseBlob
                    : oid === mergeBase
                      ? mergeBaseBlob
                      : oldBlob;
            const file = {
                type: "blob",
                mode: oid === oldHead ? headMode : 0o100644,
                oid: oidBlob,
            };
            return { repository: { id: repoId, object: { file } } };
        },
    };
    const execute = () => {
        const writer = runInNewContext(
            `(async (github, context, require) => {\n${script}\n})`,
            {
                Buffer,
                TextDecoder,
                process: { env: { TRUNK_CONFIG_BASE64: input } },
            },
            { filename: workflowPath },
        );
        return writer(
            github,
            { repo, ref: "refs/heads/main", sha: baseSha },
            (name) => {
                assert.equal(name, "node:crypto");
                return { createHash };
            },
        );
    };
    return { execute, reads, writes };
}

function expectedCommit(expectedHeadOid) {
    return [
        "commit",
        {
            branch: { repositoryNameWithOwner: repoName, branchName: branch },
            expectedHeadOid,
            message: { headline: "chore: update trunk configuration" },
            fileChanges: { additions: [{ path, contents }] },
        },
    ];
}

// Compare JSON values because API arguments come from the script's separate VM realm.
const calls = (writes) => JSON.parse(JSON.stringify(writes));

test("creates the branch at the checked base, commits only the config, and opens a PR", async () => {
    const { execute, writes } = fixture();
    await execute();
    assert.deepEqual(calls(writes), [
        ["createRef", { ...repo, ref: `refs/heads/${branch}`, sha: baseSha }],
        expectedCommit(baseSha),
        ["createPR", { ...repo, head: branch, base: "main" }],
    ]);
});

test("updates an existing PR branch with its observed head and does not create another PR", async () => {
    const { execute, writes } = fixture({ head: oldHead, open: [existingPR] });
    await execute();
    assert.deepEqual(calls(writes), [expectedCommit(oldHead)]);
});

test("does not write when the config already matches the base blob", async () => {
    const { execute, writes } = fixture({ baseBlob: configBlob });
    await execute();
    assert.deepEqual(writes, []);
});

test("rejects noncanonical base64 before any ref reads or writes", async () => {
    const { execute, reads, writes } = fixture({ input: `${contents}\n` });
    await assert.rejects(execute, /Invalid Trunk configuration output/);
    assert.deepEqual(reads, []);
    assert.deepEqual(writes, []);
});

test("rejects a stale base both at startup and at the pre-write recheck", async () => {
    for (const baseTips of [[movedHead], [baseSha, movedHead]]) {
        const { execute, writes } = fixture({ baseTips });
        await assert.rejects(execute, /Base advanced/);
        assert.deepEqual(writes, []);
    }
});

test("rejects an existing PR targeting a different base without writing", async () => {
    const { execute, writes } = fixture({
        head: oldHead,
        open: [{ ...existingPR, base: { ref: "other" } }],
    });
    await assert.rejects(execute, /already has a different open pull request/);
    assert.deepEqual(writes, []);
});

test("rejects unexpected changes on the automation branch without writing", async () => {
    const { execute, writes } = fixture({
        head: oldHead,
        files: [{ filename: "README.md", status: "modified" }],
    });
    await assert.rejects(
        execute,
        /automation branch is no longer safe to update/,
    );
    assert.deepEqual(writes, []);
});

test("does not retry, expose the API error, or open a PR on an expected-head conflict", async () => {
    const { execute, writes } = fixture({
        head: oldHead,
        moveBeforeCommit: true,
    });
    await assert.rejects(execute, {
        message:
            "Could not commit the Trunk update. Check the automation branch and rerun from the current base.",
    });
    assert.deepEqual(calls(writes), [expectedCommit(oldHead)]);
});

test("does not open a PR if the base advances after the commit", async () => {
    const { execute, writes } = fixture({
        head: oldHead,
        baseTips: [baseSha, baseSha, movedHead],
    });
    await assert.rejects(execute, /Base advanced/);
    assert.deepEqual(calls(writes), [expectedCommit(oldHead)]);
});

test("does not open a PR if the branch advances after the commit", async () => {
    const { execute, writes } = fixture({
        head: oldHead,
        moveAfterCommit: true,
    });
    await assert.rejects(execute, /Automation branch advanced/);
    assert.deepEqual(calls(writes), [expectedCommit(oldHead)]);
});

test("resets a stale automation branch left behind after a squash merge when no PR is open", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [],
        closed: [mergedPR],
        mergeBase: staleMergeBase,
        mergeBaseBlob: "1".repeat(40),
        baseBlob: oldBlob,
    });
    await execute();
    assert.deepEqual(calls(writes), [
        [
            "updateRefs",
            {
                repositoryId: repoId,
                refUpdates: [
                    {
                        name: `refs/heads/${branch}`,
                        beforeOid: oldHead,
                        afterOid: baseSha,
                        force: true,
                    },
                ],
            },
        ],
        expectedCommit(baseSha),
        ["createPR", { ...repo, head: branch, base: "main" }],
    ]);
});

test("keeps updating a diverged branch without reset when base config blob still matches merge base", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [],
        closed: [{ ...existingPR, merged_at: null }],
        mergeBase: staleMergeBase,
        mergeBaseBlob: oldBlob,
        baseBlob: oldBlob,
    });
    await execute();
    assert.deepEqual(calls(writes), [
        expectedCommit(oldHead),
        ["createPR", { ...repo, head: branch, base: "main" }],
    ]);
});

test("rejects a diverged branch whose closed PR was not merged", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [],
        closed: [{ ...existingPR, merged_at: null }],
        mergeBase: staleMergeBase,
        mergeBaseBlob: "1".repeat(40),
        baseBlob: oldBlob,
    });
    await assert.rejects(
        execute,
        /automation branch is no longer safe to update/,
    );
    assert.deepEqual(writes, []);
});

test("rejects a diverged branch when an open PR exists and base config changed", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [existingPR],
        mergeBase: staleMergeBase,
        mergeBaseBlob: "1".repeat(40),
        baseBlob: oldBlob,
    });
    await assert.rejects(
        execute,
        /automation branch is no longer safe to update/,
    );
    assert.deepEqual(writes, []);
});

test("does not reset a stale branch if it advances before updateRefs", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [],
        closed: [mergedPR],
        mergeBase: staleMergeBase,
        mergeBaseBlob: "1".repeat(40),
        moveBeforeReset: true,
    });
    await assert.rejects(execute, /Automation branch advanced/);
    assert.deepEqual(calls(writes), [
        [
            "updateRefs",
            {
                repositoryId: repoId,
                refUpdates: [
                    {
                        name: `refs/heads/${branch}`,
                        beforeOid: oldHead,
                        afterOid: baseSha,
                        force: true,
                    },
                ],
            },
        ],
    ]);
});

test("reports non-race updateRefs failures separately from branch advances", async () => {
    const staleMergeBase = "f".repeat(40);
    const { execute, writes } = fixture({
        head: oldHead,
        open: [],
        closed: [mergedPR],
        mergeBase: staleMergeBase,
        mergeBaseBlob: "1".repeat(40),
        failReset: true,
    });
    await assert.rejects(
        execute,
        /Could not reset the stale automation branch/,
    );
    assert.deepEqual(calls(writes), [
        [
            "updateRefs",
            {
                repositoryId: repoId,
                refUpdates: [
                    {
                        name: `refs/heads/${branch}`,
                        beforeOid: oldHead,
                        afterOid: baseSha,
                        force: true,
                    },
                ],
            },
        ],
    ]);
});
