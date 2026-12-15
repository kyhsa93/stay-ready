"""Check pull request metadata without interpolating user input into shell commands."""
import json
import os
import re
import subprocess
import sys

HEADER = re.compile(
    r"(?:build|chore|ci|docs|feat|fix|perf|refactor|revert|style|test)"
    r"(?:\([^()\s]+\))?!?: \S[^\r\n]*"
)
CLOSING = re.compile(
    r"\b(?:close[sd]?|fix(?:es|ed)?|resolve[sd]?):?\s+"
    r"(?:[\w.-]+/[\w.-]+)?#([0-9]+)\b", re.I
)


def valid(title):
    return bool(HEADER.fullmatch(title))


def issue_id(body):
    text = (body or "").replace("\r\n", "\n")
    match = re.search(r"^Closes #([1-9][0-9]{0,17})$", text, re.M)
    if match and len(CLOSING.findall(text)) == 1:
        return int(match[1])


def check(pr, commits, others):
    errors = []
    if not valid(pr["title"]):
        errors.append("PR 제목 형식 오류. 예시: feat(api): 예약 조회 추가")
    if not commits or len(commits) != pr["commits"]:
        errors.append("전체 커밋을 확인하지 못했습니다. PR 범위를 확인하세요.")
    for index, item in enumerate(commits, 1):
        if len(item["parents"]) >= 2:
            continue
        message = item["commit"]["message"]
        if not valid(message.partition("\n")[0]):
            errors.append(f"{index}번째 커밋 제목 형식 오류. 예시: fix: 중복 발송 방지")
    number = issue_id(pr["body"])
    if not number:
        errors.append("PR 본문에 Closes #번호 한 줄로 이슈 하나만 연결하세요.")
    else:
        for other in others:
            if other["number"] != pr["number"] and issue_id(other["body"]) == number:
                errors.append(f"이슈 #{number}에 이미 PR #{other['number']}이 있습니다.")
    return errors


def api(path, many=False):
    cmd = ["gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/{path}"]
    if many:
        pages = json.loads(subprocess.check_output(cmd + ["--paginate", "--slurp"]))
        return [item for page in pages for item in page]
    return json.loads(subprocess.check_output(cmd))


def main():
    with open(os.environ["GITHUB_EVENT_PATH"]) as event:
        number = int(json.load(event)["number"])
    path = f"pulls/{number}"
    pr = api(path)
    commits = api(path + "/commits?per_page=100", many=True)
    others = api("pulls?state=all&per_page=100", many=True)
    errors = check(pr, commits, others)
    target = issue_id(pr["body"])
    if target:
        issue = api(f"issues/{target}")
        if "pull_request" in issue or issue["state"] != "open":
            errors.append("현재 저장소의 열린 이슈를 연결하세요.")
    for error in errors:
        print(f"::error::{error}")
    if errors:
        sys.exit(1)
    merges = sum(len(item["parents"]) >= 2 for item in commits)
    print(f"PR #{number}, 이슈 #{target} 검사 통과 (전체 {len(commits)}개, 병합 커밋 {merges}개 제목 제외)")


if __name__ == "__main__":
    main()
