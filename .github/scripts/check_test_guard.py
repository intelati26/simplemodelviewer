#!/usr/bin/env python3
"""Checks test_guard.py on small repositories made for the purpose: python3 .github/scripts/check_test_guard.py"""
import os
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import test_guard

TEST = "shared/src/commonTest/kotlin/RainTest.kt"
BODY = "import a.B\n\nclass RainTest {\n    @Test\n    fun rain() {\n        assertEquals(3, rain())\n        assertEquals(4, more())\n    }\n}\n"


class Guard(unittest.TestCase):
    def setUp(self):
        self.before = os.getcwd()
        self.dir = tempfile.TemporaryDirectory()
        os.chdir(self.dir.name)
        self.git("init", "-q")
        self.commit("start", {TEST: BODY, "fixtures/a.bin": b"\0\1\2", "shared/src/commonMain/kotlin/Rain.kt": "fun rain() = 3\n"})
        self.base = self.git("rev-parse", "HEAD").strip()

    def tearDown(self):
        os.chdir(self.before)
        self.dir.cleanup()

    def git(self, *args):
        who = ["-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *who, *args], check=True, capture_output=True, text=True).stdout

    def commit(self, message, files):
        for path, text in files.items():
            if text is None:
                os.remove(path)
                continue
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                f.write(text if isinstance(text, bytes) else text.encode())
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", message)

    def found(self):
        return [(path, change) for _, path, change in test_guard.unexplained(self.base, "HEAD")]

    def test_what_is_allowed(self):
        added = BODY.replace("    }\n}\n", "    }\n\n    @Test\n    fun dry() {\n        assertEquals(0, dry())\n    }\n}\n")
        for name, files in {
            "code": {"shared/src/commonMain/kotlin/Rain.kt": "fun rain() = 4\n"},
            "a new test file": {"shared/src/commonTest/kotlin/SnowTest.kt": BODY},
            "a test added to a file": {TEST: added},
            "white space and imports": {TEST: added.replace("import a.B", "import a.C").replace("        assert", "            assert")},
        }.items():
            self.commit(name, files)
            self.assertEqual([], self.found(), name)

    def test_what_is_caught(self):
        for name, files, says in (
            ("a changed check", {TEST: BODY.replace("(3,", "(2,")}, "assertEquals(3, rain())"),
            ("a removed check", {TEST: BODY.replace("        assertEquals(4, more())\n", "")}, "assertEquals(4, more())"),
            ("a deleted file", {TEST: None}, "deleted"),
            ("a file moved away", {TEST: None, "old/RainTest.kt": BODY}, "moved out"),
            ("a test switched off", {TEST: BODY.replace("    @Test", "    @Ignore\n    @Test")}, "switched off"),
            ("test data", {"fixtures/a.bin": b"\0\1\3"}, "data replaced"),
        ):
            with self.subTest(name):
                self.git("reset", "-q", "--hard", self.base)
                self.commit(name, files)
                found = self.found()
                self.assertEqual(1, len(found), found)
                self.assertIn(says, found[0][1])

    def test_a_reason_must_name_the_file_and_say_something(self):
        changed = {TEST: BODY.replace("(3,", "(2,")}
        for message, count in (
            ("Rain\n\nTest-change: RainTest.kt: the gauge now reports in inches", 0),
            ("Rain\n\nTest-change: SnowTest.kt: the gauge now reports in inches", 1),
            ("Rain\n\nTest-change: RainTest.kt: fixed", 1),
            ("Rain\n\nTest-change: RainTest.kt:", 1),
        ):
            with self.subTest(message):
                self.git("reset", "-q", "--hard", self.base)
                self.commit(message, changed)
                self.assertEqual(count, len(self.found()))

    def test_a_reason_covers_earlier_commits_and_not_later_ones(self):
        self.commit("changed", {TEST: BODY.replace("(3,", "(2,")})
        self.commit("more code", {"shared/src/commonMain/kotlin/Rain.kt": "fun rain() = 2\n"})
        self.assertEqual(1, len(self.found()), "a later commit does not hide it")
        self.commit("why\n\nTest-change: RainTest.kt: the gauge now reports in inches", {})
        self.assertEqual([], self.found())
        self.commit("again", {TEST: BODY.replace("(3,", "(1,")})
        self.assertEqual(1, len(self.found()))


if __name__ == "__main__":
    unittest.main()
