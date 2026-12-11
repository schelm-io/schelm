"""Verify the live GitHub target and native stack for a Sonar PR analysis."""

import json
import os
import re
import subprocess
import sys
from itertools import dropwhile
from pathlib import Path

REPOSITORY = "schelm-io/schelm"


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def branch(pr, side, repository_id):
    ref = pr[side]
    require(ref["repo"]["id"] == repository_id, "branch belongs to a different repository")
    require(re.fullmatch(r"[0-9a-f]{40}", ref["sha"]), "branch has no exact revision")
    return ref["ref"], ref["sha"]


def stack_context(event, live, get_stack):
    """Return repository-owned context for the target PR and its predecessors."""
    for pr in (event, live):
        require(pr["state"] == "open" and pr["user"]["login"] != "dependabot[bot]",
                "PR is closed or was authored by Dependabot")
    require(all(event[side]["repo"]["full_name"] == REPOSITORY for side in ("base", "head")),
            "event does not refer to a same-repository PR")
    repository_id = event["base"]["repo"]["id"]

    def base(pr):
        return branch(pr, "base", repository_id)

    def source(pr):
        return branch(pr, "head", repository_id)

    target = base(event)
    head = source(event)
    require(event["number"] == live["number"] and target == base(live)
            and head == source(live), "live PR target or head changed")
    if target[0] == "main":
        return {"root": target[1], "predecessors": [], "number": None}

    native = event["stack"]
    current = live["stack"]
    require(all(native[key] == current[key] for key in ("number", "position"))
            and native["base"]["ref"] == current["base"]["ref"] == "main"
            and native["base"]["sha"] == current["base"]["sha"],
            "native PR stack is missing, changed, or targets another branch")
    stack = get_stack(native["number"])
    require(stack["open"] and stack["number"] == native["number"]
            and stack["base"]["ref"] == "main" and stack["id"] == current["id"],
            "the live stack is unavailable or changed")
    entries = stack["pull_requests"]
    position = native["position"]
    numbers = [pr["number"] for pr in entries]
    require(1 < position <= len(entries) == current["size"] and len(set(numbers)) == len(numbers)
            and numbers[position - 1] == event["number"], "native stack order or membership changed")
    previous = ("main", native["base"]["sha"])
    predecessors = []
    active = dropwhile(lambda pr: pr["state"] == "closed" and pr.get("merged_at"), entries[:position])
    for pr in active:
        require(pr["state"] == "open" and base(pr) == previous,
                "live predecessors do not form the expected open chain")
        previous = source(pr)
        if pr["number"] != event["number"]:
            predecessors.append([pr["number"], *previous])
    require(base(entries[position - 1]) == target and previous == head,
            "stack target or head differs from the event")
    return {"root": native["base"]["sha"], "predecessors": predecessors, "number": native["number"]}


def github(resource):
    return json.loads(subprocess.check_output(
        ["gh", "api", f"repos/{REPOSITORY}/{resource}"], text=True, timeout=15
    ))


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def verify_checkout(qualified, head, context):
    def tree(revision):
        return git("rev-parse", f"{revision}^{{tree}}")

    root = context["root"]
    predecessors = [entry[2] for entry in context["predecessors"]]
    require(git("rev-parse", "refs/remotes/origin/main") == root, "fetched main differs from the event")
    if predecessors:
        for ref, revision in (entry[1:] for entry in context["predecessors"]):
            require(git("rev-parse", f"refs/remotes/origin/{ref}") == revision,
                    "fetched predecessor differs from the live stack")
        for lower, upper in zip([root, *predecessors], [*predecessors, head]):
            subprocess.run(["git", "merge-base", "--is-ancestor", lower, upper], check=True)

    # GitHub can use the prior raw head or a synthetic merge of the predecessor.
    # In either case the synthetic parent must identify the corresponding prefix.
    current, tip = qualified, head
    for target in reversed([root, *predecessors]):
        parents = git("show", "-s", "--format=%P", current).split()
        require(len(parents) == 2 and parents[1] == tip and tree(current) == tree(tip),
                "qualified merge does not match the PR head or its expected predecessor")
        if parents[0] == target:
            return
        current, tip = parents[0], target
    raise ValueError("qualified merge has no verified target parent")


def prepare_scan(pr, context, evidence, output):
    expected = json.loads(os.environ["SONAR_EXPECTED_CONTEXT"])
    require(context == expected, "native stack context changed during qualification")
    qualified = (evidence / "source-revisions.txt").read_text().splitlines()[0]
    require(qualified == os.environ["GITHUB_SHA"] == git("rev-parse", "HEAD"),
            "qualification checkout differs from the GitHub event")
    head = pr["head"]["sha"]
    verify_checkout(qualified, head, context)
    git("checkout", "--detach", head)
    git("diff", "--exit-code", "HEAD")
    (evidence / "sonar-source-revisions.txt").write_text(
        f"qualified={qualified}\nanalyzed={head}\n"
        f"qualified_tree={git('rev-parse', 'HEAD^{tree}')}\n"
        f"run={os.environ['GITHUB_RUN_ID']}\nattempt={os.environ['GITHUB_RUN_ATTEMPT']}\n"
        f"pr_number={pr['number']}\npr_branch={pr['head']['ref']}\n"
        f"pr_base={pr['base']['sha']}\npr_base_ref={pr['base']['ref']}\n"
        f"stack={json.dumps(context, separators=(',', ':'))}\n"
    )
    print(f"revision={head}", file=output)


def main():
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    pr = event["pull_request"]
    require("dependabot[bot]" not in (os.environ["GITHUB_ACTOR"], os.environ["GITHUB_TRIGGERING_ACTOR"],
                                    event["sender"]["login"]), "Dependabot initiated this run")
    live = github(f'pulls/{pr["number"]}')
    context = stack_context(pr, live, lambda number: github(f"stacks/{number}"))
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        if len(sys.argv) == 2:
            prepare_scan(pr, context, Path(sys.argv[1]), output)
        else:
            print("stack=" + json.dumps(context, separators=(",", ":")), file=output)
            print("eligible=true", file=output)


if __name__ == "__main__":
    try:
        main()
    except (IndexError, KeyError, TypeError, ValueError, subprocess.SubprocessError) as error:
        sys.exit(f"Sonar PR verification unavailable: {error}")
