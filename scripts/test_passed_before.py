#!/usr/bin/env python3
"""Tests of passed-before.py, run by build.yml."""
import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("passed_before", pathlib.Path(__file__).with_name("passed-before.py"))
passed_before = importlib.util.module_from_spec(spec)
spec.loader.exec_module(passed_before)


class PassedBefore(unittest.TestCase):
    trees = {"a": "one", "b": "two", "c": "one"}

    def passed(self, *runs):
        return passed_before.passed("one", [dict(id=i, head_sha=sha, event=event, conclusion=end) for i, (sha, event, end) in enumerate(runs, 1)], self.trees.get)

    def test_the_same_files_under_another_commit(self):
        self.assertEqual(2, self.passed(("b", "push", "success"), ("c", "push", "success")))

    def test_only_a_whole_run_that_passed_counts(self):
        self.assertIsNone(self.passed(("a", "push", "failure"), ("a", "push", "cancelled"), ("a", "workflow_dispatch", "success")))

    def test_a_commit_github_no_longer_has(self):
        self.assertIsNone(passed_before.passed("one", [dict(id=1, head_sha="gone", event="push", conclusion="success")], self.trees.get))


if __name__ == "__main__":
    unittest.main()
