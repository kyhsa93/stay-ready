import unittest
from pathlib import Path

from check import comments, language_for


class CommentTests(unittest.TestCase):
    def test_comments(self):
        for name, code in {
            "a.kt": "val x = 1 // bad",
            "a.kts": "/** doc */",
            "a.java": "/* bad */",
            "a.ts": "const x = 1; // bad",
            "a.tsx": "<p>{/* bad */}</p>",
            "a.cjs": "/* bad */",
            "a.py": "x = 1 # bad",
            "a.sh": "echo ok # bad",
            "compose.env": "MYSQL_PORT=3306 # bad",
            "a.css": "/* bad */",
            "a.yml": "key: value # bad",
            "a.toml": "# bad",
            "a.properties": "! bad",
            "Dockerfile": "# bad",
            "a.sql": "/* bad */",
            "a.html": "<!-- bad -->",
            "a.json": "{} // bad",
        }.items():
            with self.subTest(name=name):
                self.assertEqual(list(comments(language_for(Path(name)), code.encode())), [1])

    def test_literals(self):
        for language, code in {
            "python": '#!/usr/bin/env python3\nx = "#"',
            "bash": '#!/bin/bash\necho "${#x}"',
            "typescript": 'const url = "https://example.test"; const re = /[/][/]/;',
            "kotlin": 'val s = """/* text */"""',
            "css": "p { color: #fff; }",
        }.items():
            with self.subTest(language=language):
                self.assertEqual(list(comments(language, code.encode())), [])

    def test_workflow(self):
        source = b"steps:\n  - run: |\n      echo '# ok'\n      echo x # bad\n"
        self.assertEqual(list(comments("yaml", source, True)), [4])

    def test_quoted_commands(self):
        for command in [b'"echo ok # bad"', b"'echo ok # bad'"]:
            source = b"steps:\n  - run: " + command
            self.assertEqual(list(comments("yaml", source, True)), [2])
        source = b"""steps:
  - run: "echo '# ok'"
"""
        self.assertEqual(list(comments("yaml", source, True)), [])
