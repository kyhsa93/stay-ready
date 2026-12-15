import unittest
from policy import valid, issue_id, check


def commit(message, parents=1):
    return {"commit": {"message": message}, "parents": [{} for _ in range(parents)]}


class PolicyTests(unittest.TestCase):
    def test_headers(self):
        for title in ["feat: 예약 확인", "fix(api)!: 응답 변경", "ci!: update checks"]:
            self.assertTrue(valid(title))
        for title in ["update", "Feat: add", "feat(): add", "feat:no", "fix:  ", "bad: x", "fix: a\nb"]:
            self.assertFalse(valid(title))

    def test_links(self):
        self.assertEqual(issue_id("Closes #12\r\n\r\nRelated #4"), 12)
        for body in ["", "Closes #0", "Closes #2, #3", "Closes #2\nFixes #3",
                     "Closes #2\nresolves org/project#5", "Closes #2\nCloses #2"]:
            self.assertIsNone(issue_id(body))

    def test_pr(self):
        pr = dict(number=3, title="ci: 검사", body="Closes #2", commits=2)
        commits = [commit("ci: 검사\n\n본문"), commit("test(ci): 검증")]
        self.assertFalse(check(pr, commits, [pr]))
        self.assertTrue(check(pr, commits, [dict(pr, number=5)]))
        self.assertTrue(check(pr, commits[:1], []))
        self.assertTrue(check(pr, [commits[0], commit("oops")], []))
        self.assertTrue(check(dict(pr, title="oops"), commits, []))

    def test_merge_only_skips_message_check(self):
        pr = dict(number=5, title="feat: 리뷰", body="Closes #4", commits=2)
        message = "Merge branch 'main' into issue-4-pr-review"
        for parents in (2, 3):
            commits = [commit("feat: 리뷰"), commit(message, parents)]
            self.assertEqual(check(pr, commits, []), [])
            self.assertTrue(check(pr, commits[:1], []))
            self.assertTrue(check(dict(pr, title=message), commits, []))
        for parents in (0, 1):
            errors = check(pr, [commit(message, 2), commit(message, parents)], [])
            self.assertEqual(len(errors), 1)
            self.assertIn("2번째", errors[0])
