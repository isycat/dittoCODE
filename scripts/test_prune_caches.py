#!/usr/bin/env python3
"""What prune-caches.py deletes."""
import datetime
import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("prune", pathlib.Path(__file__).with_name("prune-caches.py"))
prune = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prune)

STARTED = prune.time("2026-01-02T12:00:00Z")
HASH = "a" * 64


def cache(key, created, used=None, ref=prune.REF):
    return {"key": key, "ref": ref, "created_at": f"2026-01-02T{created}:00Z", "last_accessed_at": f"2026-01-02T{used or created}:00Z"}


def gone(caches, whole=True):
    return [c["key"] for c in prune.replaced(caches, STARTED, whole)]


class Replaced(unittest.TestCase):
    def test_an_older_entry_of_a_job_goes_and_another_jobs_stays(self):
        old = "gradle-home-v1|Linux-X64|build-linux-jvm[0f]-1111"
        new = "gradle-home-v1|Linux-X64|build-linux-jvm[0f]-2222"
        other = "gradle-home-v1|Linux-X64|build-linux-native[0f]-1111"
        self.assertEqual([old], gone([cache(old, "09:00"), cache(new, "12:10"), cache(other, "09:00")]))

    def test_the_only_one_of_its_kind_stays_however_old(self):
        self.assertEqual([], gone([cache("gradle-home-v1|macOS-ARM64|build-macos-jvm[0f]-1111", "01:00")]))

    def test_libraries(self):
        keys = [f"ditto-ide-native-windows-latest-0.43.1-{HASH}", f"ditto-ide-native-cargo-windows-latest-{HASH}",
                f"konan-macOS-ARM64-{HASH}", "analysis-linux-abc123", "analysis-windows-abc123", "analysis-profile-2.4.21-abc"]
        newer = [key.replace("0.43.1", "0.44.0").replace(HASH, "b" * 64).replace("abc", "def") for key in keys]
        caches = [cache(k, "09:00") for k in keys] + [cache(k, "10:00") for k in newer]
        self.assertEqual(sorted(keys), sorted(gone(caches)))

    def test_other_refs_and_unknown_keys_stay(self):
        caches = [cache("gradle-home-v1|Linux-X64|publish[0f]-1", "09:00", ref="refs/heads/main"),
                  cache("gradle-home-v1|Linux-X64|publish[0f]-2", "10:00"), cache("something-else-1", "01:00")]
        self.assertEqual([], gone(caches))

    def test_content_goes_when_a_whole_run_did_not_read_it(self):
        unread, read = "gradle-dependencies-v1-1", "gradle-dependencies-v1-2"
        caches = [cache(unread, "08:00", "10:00"), cache(read, "08:00", "12:01")]
        self.assertEqual([unread], gone(caches))
        self.assertEqual([], gone(caches, whole=False))


if __name__ == "__main__":
    unittest.main()
