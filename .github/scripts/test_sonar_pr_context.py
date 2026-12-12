import copy
import importlib.util
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("sonar_pr_context", Path(__file__).with_name("sonar-pr-context.py"))
sonar = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sonar)


def commit_sha(letter):
    return letter * 40


def pr(number, target, head):
    repo = {"id": 1, "full_name": sonar.REPOSITORY}
    return {
        "number": number,
        "state": "open",
        "user": {"login": "contributor"},
        "base": {"ref": target[0], "sha": target[1], "repo": dict(repo)},
        "head": {"ref": head[0], "sha": head[1], "repo": dict(repo)},
    }


class StackContextTest(unittest.TestCase):
    def setUp(self):
        self.root = ("main", commit_sha("a"))
        self.first = ("first", commit_sha("b"))
        self.second = ("second", commit_sha("c"))
        self.tip = ("tip", commit_sha("d"))
        self.event = pr(3, self.second, self.tip)
        self.event["stack"] = {
            "number": 7, "position": 3, "size": 3,
            "base": {"ref": self.root[0], "sha": self.root[1]},
        }
        self.live = copy.deepcopy(self.event)
        self.live["stack"]["id"] = 5
        self.stack = {
            "id": 5, "number": 7, "open": True, "base": {"ref": "main"},
            "pull_requests": [pr(1, self.root, self.first), pr(2, self.first, self.second),
                              pr(3, self.second, self.tip)],
        }
        for entry in self.stack["pull_requests"]:
            for side in ("base", "head"):
                del entry[side]["repo"]["full_name"]  # Absent on the Stacks API.

    def context(self):
        return sonar.stack_context(self.event, self.live, lambda _: self.stack)

    def test_direct_main_uses_no_stack(self):
        event = pr(1, self.root, self.first)
        self.assertEqual(sonar.stack_context(event, event, None)["predecessors"], [])

    def test_registered_upper_has_exact_parent_chain(self):
        self.assertEqual(self.context(), {
            "root": self.root[1], "predecessors": [[1, *self.first], [2, *self.second]], "number": 7,
        })

    def test_adding_a_successor_preserves_the_reviewed_prefix(self):
        before = self.context()
        self.live["stack"]["size"] = 4
        self.stack["pull_requests"].append(pr(4, self.tip, ("next", commit_sha("e"))))
        self.assertEqual(self.context(), before)

    def test_native_stack_retains_merged_history(self):
        first, second, _ = self.stack["pull_requests"]
        first.update(state="closed", merged_at="2026-12-11T00:00:00Z")
        second["base"] = self.live["stack"]["base"] | {"repo": {"id": 1}}
        self.assertEqual(self.context()["predecessors"], [[2, *self.second]])
        first["merged_at"] = None
        with self.assertRaisesRegex(ValueError, "open chain"):
            self.context()

    def test_standalone_non_main_is_ineligible(self):
        del self.event["stack"]
        with self.assertRaises(KeyError):
            self.context()

    def test_fork_and_dependabot_are_ineligible(self):
        self.event["user"]["login"] = "dependabot[bot]"
        with self.assertRaisesRegex(ValueError, "Dependabot"):
            self.context()
        self.event["user"]["login"] = "contributor"
        self.event["head"]["repo"]["full_name"] = "fork/schelm"
        with self.assertRaisesRegex(ValueError, "same-repository"):
            self.context()

    def test_moved_target_or_head_is_ineligible(self):
        for side in ("base", "head"):
            with self.subTest(side=side):
                self.live = copy.deepcopy(self.event)
                self.live[side]["sha"] = commit_sha("e")
                with self.assertRaisesRegex(ValueError, "live PR target or head changed"):
                    self.context()

    def test_stale_or_reordered_stack_is_ineligible(self):
        self.live["stack"]["position"] = 2
        with self.assertRaisesRegex(ValueError, "missing, changed"):
            self.context()
        self.live["stack"]["position"] = 3
        entries = self.stack["pull_requests"]
        entries[0], entries[1] = entries[1], entries[0]
        with self.assertRaisesRegex(ValueError, "open chain"):
            self.context()


class CheckoutTest(unittest.TestCase):
    def setUp(self):
        original_directory = os.getcwd()
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.addCleanup(os.chdir, original_directory)
        os.chdir(directory.name)
        self.git("init", "-q")
        self.git("config", "user.name", "CI fixture")
        self.git("config", "user.email", "ci@example.invalid")
        self.root = self.commit("main")
        self.first = self.commit("first", self.root)
        self.second = self.commit("second", self.first)
        self.head = self.commit("tip", self.second)
        for ref, revision in (("main", self.root), ("first", self.first), ("second", self.second)):
            self.git("update-ref", f"refs/remotes/origin/{ref}", revision)
        self.context = {"root": self.root, "predecessors": [[1, "first", self.first], [2, "second", self.second]]}

    def git(self, *args):
        return subprocess.check_output(["git", *args], text=True).strip()

    def commit(self, label, *parents, tree=None):
        if tree is None:
            Path("source").write_text(label)
            self.git("add", "source")
            tree = self.git("write-tree")
        flags = [argument for parent in parents for argument in ("-p", parent)]
        return self.git("commit-tree", tree, "-m", label, *flags)

    def merge(self, base, head):
        return self.commit("merge", base, head, tree=self.git("rev-parse", f"{head}^{{tree}}"))

    def test_direct_main_and_upper_parents(self):
        sonar.verify_checkout(self.merge(self.root, self.first), self.first,
                              {"root": self.root, "predecessors": []})
        sonar.verify_checkout(self.merge(self.second, self.head), self.head, self.context)
        lower_merge = self.merge(self.merge(self.root, self.first), self.second)
        sonar.verify_checkout(self.merge(lower_merge, self.head), self.head, self.context)

    def test_target_or_tree_mismatch(self):
        with self.assertRaisesRegex(ValueError, "expected predecessor"):
            sonar.verify_checkout(self.merge(self.first, self.head), self.head, self.context)
        mismatched_tree = self.commit("qualifying different source", self.second, self.head)
        with self.assertRaisesRegex(ValueError, "qualified merge"):
            sonar.verify_checkout(mismatched_tree, self.head, self.context)

    def test_fetched_target_moved(self):
        self.git("update-ref", "refs/remotes/origin/second", self.head)
        with self.assertRaisesRegex(ValueError, "predecessor differs"):
            sonar.verify_checkout(self.merge(self.second, self.head), self.head, self.context)


if __name__ == "__main__":
    unittest.main()
