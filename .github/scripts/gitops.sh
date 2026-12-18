set -euo pipefail

component=$1
sha=$2
[[ "$component" == frontend || "$component" == backend || "$component" == chart ]]
[[ "$sha" =~ ^[0-9a-f]{40}$ ]]
git cat-file -e "$sha^{commit}"
file="$component.yaml"
if [[ "$component" == chart ]]; then file=chart-revision.json; fi
blob=$(printf '{"%s":{"image":{"tag":"%s"}}}\n' "$component" "$sha" | git hash-object -w --stdin)
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
export GIT_INDEX_FILE="$temp/index"

for attempt in 1 2 3 4 5; do
  set --
  ref=$(git ls-remote --heads origin refs/heads/gitops)
  if [[ -n "$ref" ]]; then
    git fetch --quiet --no-tags origin refs/heads/gitops
    head=$(git rev-parse FETCH_HEAD)
    set -- -p "$head"
    git read-tree "$head"
    if git cat-file -e "$head:$file" 2>/dev/null; then
      previous=$(git show "$head:$file" | jq -er --arg c "$component" '.[$c].image.tag')
      [[ "$previous" =~ ^[0-9a-f]{40}$ ]]
      if [[ "$previous" == "$sha" ]]; then exit 0; fi
      if ! git cat-file -e "$previous^{commit}" 2>/dev/null; then git fetch --quiet --no-tags origin refs/heads/main; fi
      if git merge-base --is-ancestor "$sha" "$previous"; then
        echo "Skipping older $component revision $sha"
        exit 0
      fi
      git merge-base --is-ancestor "$previous" "$sha"
    fi
  else
    git read-tree --empty
  fi
  if [[ "$component" == chart ]]; then
    git ls-files -z -- chart/ | git update-index --force-remove -z --stdin
    git read-tree --prefix=chart/ "$sha:deploy/stay-ready"
  fi
  git update-index --add --cacheinfo "100644,$blob,$file"
  commit=$(git commit-tree "$(git write-tree)" "$@" -m "chore(gitops): $component 리비전을 $sha 로 갱신")
  if git push origin "$commit:refs/heads/gitops"; then exit 0; fi
  sleep "$attempt"
done
exit 1
